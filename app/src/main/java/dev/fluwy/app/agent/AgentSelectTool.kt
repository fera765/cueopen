package dev.fluwy.app.agent

import dev.fluwy.app.data.ChatItem
import dev.fluwy.app.data.SelectOption
import dev.fluwy.app.data.SessionStatus
import dev.fluwy.app.prompts.Prompts
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/** ask_select: monta a lista dinâmica a partir da fonte (provider) e pausa até o usuário confirmar. */
internal suspend fun AgentRunner.askSelectTool(sessionId: String, a: JsonObject): AgentRunner.ToolResult {
    fun s(k: String) = (a[k] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
    if (autoSectionSession(sessionId)) return AgentRunner.ToolResult(Prompts.render("select.auto"))
    val src = s("source")
    val items: List<SelectOption> = when {
        a["items"] is JsonArray -> SelectModel.parseItems(a["items"] as JsonArray)
        src.isEmpty() -> return AgentRunner.ToolResult("ERRO em ask_select: informe source ou items.", isError = true)
        !SelectModel.validSource(src) -> return AgentRunner.ToolResult("ERRO em ask_select: source inválida \"$src\" (${SelectModel.SOURCES.joinToString("|")}|webapi:<slug>).", isError = true)
        else -> runCatching { selectSource(sessionId, src, a["args"] as? JsonObject) }.getOrElse {
            runCatching { dev.fluwy.app.diag.ErrorLog.log("select", "Fonte $src falhou: ${it.javaClass.simpleName}", sessionId, "ask_select") }
            return AgentRunner.ToolResult("ERRO em ask_select: fonte $src falhou: ${it.message?.take(200)}", isError = true)
        }
    }
    if (items.isEmpty()) return AgentRunner.ToolResult("ERRO em ask_select: a fonte não trouxe itens.", isError = true)
    val multi = (a["multi"] as? JsonPrimitive)?.booleanOrNull ?: true
    store.addItem(sessionId, ChatItem.Select(title = s("title").ifBlank { "Selecione" }.take(80), items = items, multi = multi))
    return AgentRunner.ToolResult(Prompts.render("select.shown", mapOf("n" to items.size)), SessionStatus.WAITING_USER)
}

/** Provedores de itens: WhatsApp (contatos/grupos/conversas), arquivos do workspace, qualquer Web API do Hub. */
internal suspend fun AgentRunner.selectSource(sessionId: String, src: String, args: JsonObject?): List<SelectOption> {
    if (src == "files") {
        val ws = workspace(sessionId).canonicalFile
        return ws.walkTopDown().onEnter { it.name != ".fluwy" }.filter { it.isFile }.take(SelectModel.MAX_ITEMS).map {
            val rel = it.path.removePrefix(ws.path).trimStart('/'); SelectOption(rel, it.name, rel.substringBeforeLast('/', ""))
        }.toList()
    }
    if (src.startsWith("whatsapp_")) {
        val api = dev.fluwy.app.browser.WebApiHub.find(ctx, "whatsapp_chats") ?: error("API whatsapp_chats indisponível")
        val filter = when (src) { "whatsapp_contacts" -> "users"; "whatsapp_groups" -> "groups"; else -> "all" }
        val out = mutableListOf<SelectOption>()
        for (page in 1..25) {
            val r = dev.fluwy.app.browser.WebApiHub.call(ctx, api, JsonObject(mapOf("page" to JsonPrimitive(page), "filter" to JsonPrimitive(filter))))
            if (!r.contains("\"ok\":true") && page == 1) error(Regex("\"error\":\"([^\"]*)").find(r)?.groupValues?.get(1) ?: "WhatsApp não respondeu")
            out += SelectModel.fromResult(r)
            if (!r.contains("\"has_more\":true")) break
        }
        return out.distinctBy { it.id }.map { it.copy(sub = "") }
    }
    val api = dev.fluwy.app.browser.WebApiHub.find(ctx, src.removePrefix("webapi:"))?.takeIf { it.enabled && !it.sensitive } ?: error("Web API inexistente ou que age fora do app")
    return SelectModel.fromResult(webApiCallWithFiles(sessionId, api, args ?: JsonObject(emptyMap())))
}

/** O usuário confirmou a lista: guarda a seleção (chip "Selecionados: N") e devolve só os ids ao modelo. */
fun AgentRunner.answerSelect(sessionId: String, item: ChatItem.Select, selected: Set<String>) {
    val cur = store.session(sessionId)?.items?.firstOrNull { it.id == item.id } as? ChatItem.Select ?: return
    if (cur.state != "pending") return
    val ids = SelectModel.answer(cur.items, selected, cur.multi)
    store.replaceItem(sessionId, cur.copy(selected = ids, state = "answered"))
    if (GuidedSetupRunner.onSelect(this, sessionId, cur.id, ids)) return  // etapa do assistente guiado
    send(sessionId, Prompts.render("select.answered", mapOf("n" to ids.size, "ids" to ids.joinToString(", "))), showUserMessage = false)
}

fun AgentRunner.dismissSelect(sessionId: String, item: ChatItem.Select) {
    val cur = store.session(sessionId)?.items?.firstOrNull { it.id == item.id } as? ChatItem.Select ?: return
    if (cur.state != "pending") return
    store.replaceItem(sessionId, cur.copy(state = "dismissed"))
    if (GuidedSetupRunner.onSelect(this, sessionId, cur.id, emptyList())) return  // dispensar = "qualquer"
    send(sessionId, Prompts.render("select.dismissed"), showUserMessage = false)
}
