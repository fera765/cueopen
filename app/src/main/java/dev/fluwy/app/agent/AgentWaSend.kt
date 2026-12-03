package dev.fluwy.app.agent

import dev.fluwy.app.data.ChatItem
import dev.fluwy.app.data.SessionStatus
import dev.fluwy.app.data.WebApi
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File

/**
 * Envio pelo WhatsApp (API Hub) com anexo e lista de destinatários: normaliza `attach`, converte áudio para voz
 * (ogg/opus) quando preciso, pede UMA confirmação para vários destinatários e envia um a um com pausa.
 * Devolve null quando a chamada não é de envio do WhatsApp (segue o caminho normal do webapi_call).
 */
internal suspend fun AgentRunner.waSendTool(sessionId: String, api: WebApi, args0: JsonObject): AgentRunner.ToolResult? {
    if (!api.slug.startsWith("whatsapp_send")) return null
    val norm = WaMediaArgs.normalize(api.slug, args0)
    if (norm.error != null) return AgentRunner.ToolResult("ERRO em ${api.slug}: ${norm.error}", isError = true)
    val list = WaMediaArgs.recipients(norm.args)
    WaMediaArgs.recipientsError(list)?.let { return AgentRunner.ToolResult("ERRO em ${api.slug}: $it", isError = true) }
    val prepared = runCatching { prepareMedia(sessionId, norm.args) }.getOrElse {
        runCatching { dev.fluwy.app.diag.ErrorLog.log("whatsapp", "Falha ao preparar mídia: ${it.javaClass.simpleName}", sessionId, api.slug) }
        return AgentRunner.ToolResult("ERRO em ${api.slug}: ${it.message ?: "falha ao preparar o arquivo"}", isError = true)
    }
    suspend fun one(to: String): String {
        val a = JsonObject(prepared + ("to" to JsonPrimitive(to)))
        val (args, err) = dev.fluwy.app.browser.WebApiSchema.check(api, a)
        return err ?: webApiCallWithFiles(sessionId, api, args)
    }
    if (list.size <= 1) return AgentRunner.ToolResult(one(list.firstOrNull().orEmpty()).take(40_000))
    multiSendGate(sessionId, api.slug, list, prepared)?.let { return it }
    val outs = mutableListOf<String>()
    list.forEachIndexed { i, to ->
        if (i > 0) delay(WaMediaArgs.PAUSE_MS)
        val r = one(to)
        outs += "$to: " + (if (r.contains("\"ok\":true")) "ok" else Regex("\"error\":\"([^\"]*)").find(r)?.groupValues?.get(1) ?: r.take(200))
    }
    val ok = outs.count { it.endsWith(": ok") }
    return AgentRunner.ToolResult("{\"api\":\"${api.slug}\",\"ok\":${ok > 0},\"sent\":$ok,\"total\":${list.size},\"results\":" +
        kotlinx.serialization.json.JsonArray(outs.map { JsonPrimitive(it) }) + "}", isError = ok == 0)
}

/** Envio para o próprio usuário autorizado por [SelfSend] (pedido dele ou gatilho que ele configurou). */
internal fun AgentRunner.selfSendArgs(sessionId: String, slug: String, args: JsonObject): JsonObject? {
    if (!slug.startsWith("whatsapp_send")) return null
    val s = store.session(sessionId) ?: return null
    val lastUser = (s.items.lastOrNull { it is ChatItem.User } as? ChatItem.User)?.text
    val fromUser = SelfSend.fromUser(s.llm.lastOrNull { it.role == "user" }?.content, lastUser)
    val sid = runCatching { dev.fluwy.app.triggers.TriggerRegistry.canonicalSession(ctx, sessionId) }.getOrDefault(sessionId)
    val configured = runCatching {
        dev.fluwy.app.webhooks.WebhookHub.queue(ctx).state().chatTriggers.filter { it.sessionId == sid || it.sessionId == sessionId }.map { it.instruction } +
            dev.fluwy.app.triggers.TriggerStore.load(ctx).filter { it.sessionId == sid || it.sessionId == sessionId }.map { it.instruction }
    }.getOrDefault(emptyList())
    return SelfSend.authorize(slug, args, fromUser, lastUser, configured)
        ?.also { runCatching { dev.fluwy.app.webhooks.WebhookAudit.log("envio para si mesmo autorizado ($slug) sess=${sessionId.take(8)} origem=${if (fromUser) "usuário" else "gatilho do usuário"}") } }
}

/** Uma confirmação do usuário para a lista inteira (vale uma vez, 30 min). null = aprovado, pode enviar. */
private fun AgentRunner.multiSendGate(sessionId: String, slug: String, list: List<String>, args: JsonObject): AgentRunner.ToolResult? {
    val sess = store.session(sessionId) ?: return null
    val key = "wa_multi|$slug|" + list.sorted().joinToString(",") + "|" + (args - "to").toString().hashCode()
    val now = System.currentTimeMillis()
    val recent = sess.items.filterIsInstance<ChatItem.Approval>().filter { it.callKey == key && now - it.time < ActionGate.DECISION_TTL_MS }
    recent.lastOrNull { it.state == "approved" }?.let { store.replaceItem(sessionId, it.copy(state = "used")); return null }
    if (recent.any { it.state == "denied" }) return AgentRunner.ToolResult(dev.fluwy.app.prompts.Prompts.render("wa.multi_denied"), isError = true)
    if (recent.none { it.state == "pending" }) {
        val ap = ChatItem.Approval(tool = slug, callKey = key, category = ActionGate.Category.SEND.id, summary = WaMediaArgs.multiSummary(slug, list))
        store.addItem(sessionId, ap)
        dev.fluwy.app.notify.NotificationCenter.post("Aprovação necessária", ap.summary, dev.fluwy.app.notify.NotificationCenter.Priority.HIGH,
            dev.fluwy.app.notify.NotificationCenter.Category.APPROVAL, sessionId, dedupeKey = "approval|$sessionId|$key", focus = ap.id)
    }
    return AgentRunner.ToolResult(dev.fluwy.app.prompts.Prompts.render("wa.multi_wait", mapOf("n" to list.size)), SessionStatus.WAITING_USER)
}

/**
 * Tamanho e áudio: data URL vira arquivo temporário quando precisa converter; voice=true com mp3/m4a/wav vira ogg/opus
 * (ffmpeg do Alpine). Figurinha e limites conferidos aqui, com erro curto.
 */
private suspend fun AgentRunner.prepareMedia(sessionId: String, a: JsonObject): JsonObject {
    val fp = (a["file_path"] as? JsonPrimitive)?.contentOrNull
    val data = (a["file"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.startsWith("data:") }
    if (fp == null && data == null) return a
    val type = (a["type"] as? JsonPrimitive)?.contentOrNull ?: "auto"
    val voice = WaMediaArgs.isTrue(a["voice"])
    val ws = workspace(sessionId).canonicalFile
    val file: File? = fp?.let { File(ws, it.removePrefix("/root/workspace/").removePrefix("workspace/").trimStart('/')).canonicalFile }
    val mime = if (file != null) WaMediaArgs.mimeOf(file.name) else WaMediaArgs.mimeOfDataUrl(data!!)
    val size = file?.takeIf { it.isFile }?.length() ?: (data?.substringAfter(',')?.length?.toLong()?.times(3)?.div(4) ?: 0)
    WaMediaArgs.sizeError(size, type)?.let { throw IllegalArgumentException(it) }
    var out = a
    if (mime.startsWith("audio/") && type in setOf("auto", "audio")) out = JsonObject(out + ("type" to JsonPrimitive("audio")))
    if (WaMediaArgs.audioPlan(mime, voice) != WaMediaArgs.Audio.CONVERT_TO_OPUS) return out
    val tmp = File(ws, ".fluwy/tmp").apply { mkdirs() }
    val src = file ?: File(tmp, "voz_src_${System.nanoTime()}.${mime.substringAfter('/').replace("mpeg", "mp3")}").apply {
        writeBytes(java.util.Base64.getDecoder().decode(data!!.substringAfter(',')))
    }
    if (!src.isFile) return out
    val dst = File(tmp, src.nameWithoutExtension + "_voz.ogg")
    val rel = { f: File -> "/root/workspace/" + f.path.removePrefix(ws.path).trimStart('/') }
    val cmd = "(command -v ffmpeg >/dev/null || apk add --no-cache ffmpeg >/dev/null 2>&1) && ffmpeg -y -loglevel error -i '${rel(src)}' -vn -ac 1 -ar 48000 -c:a libopus -b:a 32k -application voip '${rel(dst)}'"
    val r = sandbox.exec(cmd, timeoutSec = 240, sessionId = sessionId)
    if (r.exitCode != 0 || !dst.isFile || dst.length() == 0L)
        throw IllegalStateException("não consegui converter o áudio para mensagem de voz (ogg/opus). Envie com voice=false ou mande um .ogg.")
    return JsonObject(out - "file" + ("file_path" to JsonPrimitive(dst.path.removePrefix(ws.path).trimStart('/'))) + ("type" to JsonPrimitive("audio")))
}
