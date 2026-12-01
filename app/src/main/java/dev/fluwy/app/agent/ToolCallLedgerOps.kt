package dev.fluwy.app.agent

import dev.fluwy.app.data.BlockedHost
import dev.fluwy.app.data.FailedSignature
import dev.fluwy.app.data.ToolCallRecord
import dev.fluwy.app.data.ToolLedger
import dev.fluwy.app.prompts.Prompts
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Bloqueio por assinatura (genérico para todas as ferramentas): depois que uma chamada falha, a mesma ferramenta com os
 * mesmos argumentos normalizados não é reexecutada enquanto os args não mudarem — o resultado volta como ERRO com o
 * motivo anterior e o que mudar. Também bloqueia hosts que já deram 403/limite e guarda as últimas chamadas OK/falha
 * de cada ferramenta para a compactação. Puro: recebe e devolve [ToolLedger].
 */
object ToolCallLedgerOps {
    sealed class Check {
        object Allow : Check()
        /** Não executar: [message] vira o tool_result; [stop] = repetição insistente, encerrar o turno. */
        data class Block(val message: String, val stop: Boolean) : Check()
    }

    const val STOP_AFTER_HITS = 2
    private const val MAX_FAILED = 60
    private val json = Json { ignoreUnknownKeys = true }
    private val hostTools = setOf("web_fetch", "browser_navigate", "browser_open", "browser_new_tab")
    private val writeTools = setOf("file_write", "file_edit", "file_append", "file_delete", "file_move")
    private val secretKey = Regex("(?i)pass(word)?|senha|token|secret|api_?key|authorization|cookie|otp|2fa|totp|card|cart[aã]o|cvv|pin\\b")
    private val missingField = Regex("(?i)(?:falta(?:m|ou)?|informe|obrigat[oó]ri[oa][^:\\n]{0,20}:?)\\s+(?:o campo\\s+)?`?\"?([a-z_][a-z0-9_]{1,40})")

    /** Args normalizados: chaves ordenadas, nulos e strings vazias ignorados. */
    fun normalize(argsJson: String): String {
        fun canon(e: JsonElement): String? = when (e) {
            is JsonObject -> e.entries.sortedBy { it.key }.mapNotNull { (k, v) -> canon(v)?.let { "\"$k\":$it" } }.joinToString(",", "{", "}")
            is JsonArray -> e.joinToString(",", "[", "]") { canon(it) ?: "null" }
            is JsonNull -> null
            is JsonPrimitive -> if (e.isString && e.content.isBlank()) null else if (e.isString) JsonPrimitive(e.content.trim()).toString() else e.content
        }
        return runCatching { canon(json.parseToJsonElement(argsJson)) ?: "{}" }.getOrElse { argsJson.trim() }
    }

    fun signature(tool: String, argsJson: String): String {
        val n = normalize(argsJson)
        val h = java.security.MessageDigest.getInstance("SHA-256").digest("$tool|$n".toByteArray())
        return h.take(10).joinToString("") { "%02x".format(it) }
    }

    /** Args sem segredos (chaves sensíveis viram [oculto]), cortados. */
    fun safeArgs(argsJson: String, max: Int = 700): String {
        fun scrub(e: JsonElement): JsonElement = when (e) {
            is JsonObject -> JsonObject(e.mapValues { (k, v) -> if (secretKey.containsMatchIn(k)) JsonPrimitive("[oculto]") else scrub(v) })
            is JsonArray -> JsonArray(e.map { scrub(it) })
            else -> e
        }
        val s = runCatching { scrub(json.parseToJsonElement(argsJson)).toString() }.getOrElse { argsJson }
            .replace(Regex("\\{\\{secret:[^\\}]{1,80}\\}\\}"), "[oculto]")
        return if (s.length <= max) s else s.take(max) + "…"
    }

    fun hostOf(tool: String, argsJson: String): String? {
        if (tool !in hostTools) return null
        val url = runCatching { json.parseToJsonElement(argsJson).jsonObject["url"]?.jsonPrimitive?.contentOrNull }.getOrNull() ?: return null
        return runCatching { java.net.URI(url.trim()).host?.lowercase()?.removePrefix("www.") }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    /** 403/429/limite/anti-robô na abertura: o host fica bloqueado na sessão. */
    fun hostBlockReason(raw: String): String? {
        val head = raw.take(600)
        return when {
            Regex("(?i)\\b(HTTP|status)[ :=]*403\\b|\\b403 forbidden").containsMatchIn(head) -> "HTTP 403 (acesso negado)"
            Regex("(?i)\\b(HTTP|status)[ :=]*429\\b|too many requests|limitando os acessos|rate.?limit").containsMatchIn(head) -> "limite de acessos (429)"
            else -> null
        }
    }

    fun hhmmss(at: Long): String = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(at))

    /** Como corrigir: campo faltante + exemplo quando o erro diz qual; senão a orientação genérica. */
    fun fixFor(error: String): String {
        val field = missingField.find(error)?.groupValues?.get(1)
        if (field != null) {
            val example = Regex("(?i)exemplo:\\s*([^\\n]{1,240})").find(error)?.groupValues?.get(1)?.trim()
            return Prompts.render("tool_fail.missing_field_fix", mapOf("field" to field, "example" to example), mapOf("example" to (example != null)))
        }
        return Prompts.render("tool_fail.generic_fix")
    }

    /** Antes de executar: bloqueia assinatura já falhada (args iguais) e host já bloqueado. */
    fun check(ledger: ToolLedger, tool: String, argsJson: String, userTurn: Int, stateful: Boolean): Pair<Check, ToolLedger> {
        hostOf(tool, argsJson)?.let { host ->
            ledger.hosts.firstOrNull { it.host == host }?.let { b ->
                return Check.Block(Prompts.render("tool_fail.host_blocked", mapOf("host" to host, "reason" to b.reason, "at" to hhmmss(b.at), "tool" to tool)), false) to ledger
            }
        }
        val sig = signature(tool, argsJson)
        val f = ledger.failed.firstOrNull { it.sig == sig } ?: return Check.Allow to ledger
        if (f.stateful && ledger.successSeq > f.successSeqAt) return Check.Allow to ledger.copy(failed = ledger.failed - f)
        val hits = (if (f.hitsTurn == userTurn) f.hits else 0) + 1
        val updated = f.copy(hits = hits, hitsTurn = userTurn)
        val msg = Prompts.render("tool_fail.identical_blocked", mapOf(
            "at" to hhmmss(f.at), "tool" to tool, "error" to ToolFailureClassifier.firstLine(f.error, 500), "fix" to fixFor(f.error)))
        return Check.Block(msg, hits >= STOP_AFTER_HITS) to ledger.copy(failed = ledger.failed.map { if (it.sig == sig) updated else it })
    }

    /** Depois de executar (com o resultado bruto e o isError do classificador). */
    fun record(ledger: ToolLedger, tool: String, argsJson: String, raw: String, isError: Boolean, now: Long, stateful: Boolean, blocked: Boolean = false): ToolLedger {
        if (blocked) return ledger
        val sig = signature(tool, argsJson)
        val safe = safeArgs(argsJson)
        return if (isError) {
            val err = ToolFailureClassifier.firstLine(raw, 600)
            val existing = ledger.failed.firstOrNull { it.sig == sig }
            val f = FailedSignature(tool, sig, safe, now, raw.take(600), stateful, ledger.successSeq, existing?.hits ?: 0, existing?.hitsTurn ?: 0)
            var hosts = ledger.hosts
            val host = hostOf(tool, argsJson)
            val reason = hostBlockReason(raw)
            if (host != null && reason != null && hosts.none { it.host == host }) hosts = (hosts + BlockedHost(host, now, reason)).takeLast(30)
            ledger.copy(failed = (ledger.failed.filter { it.sig != sig } + f).takeLast(MAX_FAILED),
                lastFail = ledger.lastFail + (tool to ToolCallRecord(tool, safe, now, err)), hosts = hosts)
        } else {
            var failed = ledger.failed.filter { it.sig != sig }
            // Arquivo regravado: chamadas que dependiam dele (ex.: webapi_test code_file=x.js) podem dar outro resultado.
            if (tool in writeTools) pathOf(argsJson)?.substringAfterLast('/')?.takeIf { it.isNotBlank() }?.let { name ->
                failed = failed.filter { !it.args.contains(name) }
            }
            ledger.copy(failed = failed, lastOk = ledger.lastOk + (tool to ToolCallRecord(tool, safe, now)), successSeq = ledger.successSeq + 1)
        }
    }

    private fun pathOf(argsJson: String): String? = runCatching {
        val o = json.parseToJsonElement(argsJson).jsonObject
        (o["path"] ?: o["file"] ?: o["to"])?.jsonPrimitive?.contentOrNull
    }.getOrNull()

    /** Bloco para o resumo da compactação: última OK e última falha de cada ferramenta, com args exatos. */
    fun render(ledger: ToolLedger, maxTools: Int = 12): String {
        if (ledger.lastOk.isEmpty() && ledger.lastFail.isEmpty()) return ""
        val tools = (ledger.lastOk.values + ledger.lastFail.values).sortedByDescending { it.at }.map { it.tool }.distinct().take(maxTools)
        val lines = tools.joinToString("\n") { t ->
            val ok = ledger.lastOk[t]
            val bad = ledger.lastFail[t]?.takeIf { ok == null || it.at > ok.at }
            buildString {
                append("- $t")
                if (ok != null) append("\n  OK às ${hhmmss(ok.at)}: ${ok.args}")
                if (bad != null) append("\n  FALHOU às ${hhmmss(bad.at)}: ${bad.args}\n  erro: ${bad.error.take(240)}")
            }
        }
        return Prompts.render("tool_fail.ledger", mapOf("lines" to lines))
    }
}
