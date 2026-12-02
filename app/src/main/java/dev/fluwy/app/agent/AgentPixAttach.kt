package dev.fluwy.app.agent

import dev.fluwy.app.data.ChatItem
import dev.fluwy.app.vault.PixAttach
import dev.fluwy.app.vault.PixHandles
import dev.fluwy.app.vault.PixQrImage
import dev.fluwy.app.vault.PixRules
import dev.fluwy.app.vault.PixVault
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/**
 * Envio de cobrança Pix por handle (`attach:"pix:…"`). Resolve o handle no app, roda a ferramenta original com os
 * argumentos reescritos, apaga o arquivo temporário e devolve a saída já mascarada. Retorna null se não há anexo Pix.
 * A confirmação de envio da ferramenta original continua valendo (ela roda pelo mesmo runTool).
 */
internal suspend fun AgentRunner.pixAttachTool(sessionId: String, call: dev.fluwy.app.llm.ToolCall, run: suspend (dev.fluwy.app.llm.ToolCall) -> AgentRunner.ToolResult): AgentRunner.ToolResult? {
    if (!call.argsJson.contains("pix:")) return null
    val a = runCatching { Json.parseToJsonElement(call.argsJson).jsonObject }.getOrNull() ?: return null
    val found = PixAttach.find(a) ?: return null
    val e = PixHandles.get(sessionId, found.handle).getOrElse { return AgentRunner.ToolResult("ERRO: ${it.message}", isError = true) }
    val audit = "handle=${e.handle} valor=${if (e.cents > 0) PixRules.money(e.cents) else "livre"} canal=${call.name} modo=${found.mode}"
    if (call.name == "show_file") {
        store.addItem(sessionId, ChatItem.PixQr(keyId = e.keyId, keyLabel = e.keyLabel, cents = e.cents, description = e.description, txid = e.txid))
        runCatching { dev.fluwy.app.diag.ActivityLog.write("pix", "$audit ok", sessionId) }
        return AgentRunner.ToolResult("Cobrança ${e.handle} mostrada no chat (QR + copiar).")
    }
    val code = runCatching {
        val k = PixVault(ctx).list().first { it.id == e.keyId }
        PixRules.checkedPayload(k.key, k.name, k.city, e.cents, e.txid, e.description)
    }.getOrElse { return AgentRunner.ToolResult("ERRO: a chave Pix desta cobrança não está mais no Cofre.", isError = true) }
    // Toda saída do runTool passa por SecretVault.redact: o código vira ‹secret:pix_…› se reaparecer.
    SecretVault.put(sessionId, mapOf("pix_" + e.handle.removePrefix("pix:") to code))
    val rw = runCatching { PixAttach.rewrite(call.name, a, found, code, { PixQrImage.png(code) }, { PixAttach.writeTemp(ctx.cacheDir, e.handle, it) }) }
        .getOrElse { runCatching { dev.fluwy.app.diag.ErrorLog.log("pix", "Falha ao preparar anexo Pix: ${it.javaClass.simpleName}", sessionId, call.name) }; return AgentRunner.ToolResult("ERRO: falha ao preparar o anexo Pix.", isError = true) }
    return try {
        val r = run(call.copy(argsJson = rw.args.toString()))
        runCatching { dev.fluwy.app.diag.ActivityLog.write("pix", "$audit ${if (r.isError == true) "erro" else "ok"}", sessionId) }
        r.copy(output = PixAttach.mask(r.output, code, e.handle))
    } finally {
        rw.tempFile?.delete()
    }
}
