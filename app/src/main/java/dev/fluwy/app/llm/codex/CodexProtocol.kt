package dev.fluwy.app.llm.codex

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * Protocolo do Codex App Server oficial (stdio, JSON-RPC em linhas JSONL, sem campo "jsonrpc").
 * Formas conferidas em openai/codex `codex-rs/app-server-protocol` (v2). Puro (JVM).
 * clientInfo é o NOSSO (Fluwy) — nunca se passa por outro cliente.
 */
object CodexProtocol {
    val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    fun JsonObject.s(k: String): String = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
    fun JsonObject.o(k: String): JsonObject? = this[k] as? JsonObject
    fun JsonObject.l(k: String): Long? = (this[k] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toLong()

    fun request(id: Long, method: String, params: JsonObject = JsonObject(emptyMap())): String =
        buildJsonObject { put("method", method); put("id", id); put("params", params) }.toString()

    fun notification(method: String): String = buildJsonObject { put("method", method) }.toString()

    fun result(id: JsonElement, result: JsonObject): String = buildJsonObject { put("id", id); put("result", result) }.toString()

    fun error(id: JsonElement, code: Int, message: String): String =
        buildJsonObject { put("id", id); put("error", buildJsonObject { put("code", code); put("message", message) }) }.toString()

    fun initializeParams(version: String) = buildJsonObject {
        put("clientInfo", buildJsonObject { put("name", "fluwy"); put("title", "Fluwy"); put("version", version) })
        // dynamicTools (ferramentas do Fluwy) é API experimental do app-server.
        put("capabilities", buildJsonObject { put("experimentalApi", true) })
    }

    val deviceLoginParams = buildJsonObject { put("type", "chatgptDeviceCode") }

    /** thread/start: instruções e ferramentas do Fluwy; ferramentas embutidas do Codex ficam só-leitura e sem aprovação. */
    fun threadStartParams(model: String, cwd: String, instructions: String, tools: JsonArray?) = buildJsonObject {
        if (model.isNotBlank()) put("model", model)
        put("cwd", cwd)
        put("sandbox", "read-only")
        put("approvalPolicy", "untrusted")
        put("ephemeral", true)
        if (instructions.isNotBlank()) put("baseInstructions", instructions)
        if (tools != null && tools.isNotEmpty()) put("dynamicTools", buildJsonArray {
            tools.forEach { t ->
                val f = (t as? JsonObject)?.o("function") ?: return@forEach
                add(buildJsonObject {
                    put("type", "function"); put("name", f.s("name")); put("description", f.s("description"))
                    put("inputSchema", f["parameters"] ?: buildJsonObject { put("type", "object") })
                })
            }
        })
    }

    fun turnStartParams(threadId: String, text: String) = buildJsonObject {
        put("threadId", threadId)
        put("input", buildJsonArray { add(buildJsonObject { put("type", "text"); put("text", text) }) })
    }

    fun toolResponse(output: String, success: Boolean) = buildJsonObject {
        put("contentItems", buildJsonArray { add(buildJsonObject { put("type", "inputText"); put("text", output) }) })
        put("success", success)
    }

    /** Mensagem vinda do servidor. */
    sealed class Incoming {
        data class Response(val id: Long, val result: JsonObject?, val error: String?) : Incoming()
        data class Notification(val method: String, val params: JsonObject) : Incoming()
        data class ServerRequest(val id: JsonElement, val method: String, val params: JsonObject) : Incoming()
        data class Noise(val line: String) : Incoming()
    }

    fun parse(line: String): Incoming {
        val o = runCatching { json.parseToJsonElement(line.trim()) as? JsonObject }.getOrNull() ?: return Incoming.Noise(line)
        val method = o.s("method")
        val id = o["id"]
        val params = o.o("params") ?: JsonObject(emptyMap())
        return when {
            method.isNotEmpty() && id != null && id !is JsonNull -> Incoming.ServerRequest(id, method, params)
            method.isNotEmpty() -> Incoming.Notification(method, params)
            id != null -> Incoming.Response(
                (id as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: -1,
                o.o("result"),
                o.o("error")?.let { it.s("message").ifBlank { it.toString() } },
            )
            else -> Incoming.Noise(line)
        }
    }

    // ---------- login ----------
    data class DeviceCode(val loginId: String, val url: String, val code: String)

    fun deviceCode(result: JsonObject?): DeviceCode? {
        val r = result ?: return null
        if (r.s("type") != "chatgptDeviceCode") return null
        return DeviceCode(r.s("loginId"), r.s("verificationUrl"), r.s("userCode")).takeIf { it.url.isNotBlank() && it.code.isNotBlank() }
    }

    /** account/read → e-mail/plano (null = não logado). */
    data class Account(val email: String?, val plan: String?)

    fun account(result: JsonObject?): Account? {
        val a = result?.o("account") ?: return null
        return Account(a.s("email").ifBlank { null }, a.s("planType").ifBlank { null })
    }

    // ---------- limites ----------
    data class Window(val usedPercent: Int, val windowMins: Long?, val resetsAtMs: Long?)
    data class Limits(val primary: Window?, val secondary: Window?, val reachedType: String?, val ordinaryAllowed: Boolean?) {
        val reached: Boolean get() = reachedType != null || ordinaryAllowed == false ||
            listOfNotNull(primary, secondary).any { it.usedPercent >= 100 }
        /** Quando o limite atingido libera (o maior reset entre as janelas cheias). */
        fun resetAtMs(): Long? = listOfNotNull(primary, secondary).filter { it.usedPercent >= 100 }.mapNotNull { it.resetsAtMs }.maxOrNull()
            ?: listOfNotNull(primary, secondary).mapNotNull { it.resetsAtMs }.minOrNull()
    }

    private fun window(o: JsonObject?): Window? = o?.let {
        // resets_at do Codex é em segundos Unix.
        Window(it.l("usedPercent")?.toInt() ?: 0, it.l("windowDurationMins"), it.l("resetsAt")?.let { s -> if (s < 10_000_000_000L) s * 1000 else s })
    }

    /** account/rateLimits/read (result) ou account/rateLimits/updated (params). */
    fun limits(o: JsonObject?): Limits? {
        val snap = o?.o("rateLimits") ?: return null
        val allowed = (o["ordinaryUsageAllowed"] as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull()
        return Limits(window(snap.o("primary")), window(snap.o("secondary")), snap.s("rateLimitReachedType").ifBlank { null }, allowed)
    }

    // ---------- modelos ----------
    data class Model(val id: String, val name: String)

    fun models(result: JsonObject?): List<Model> = (result?.get("data") as? JsonArray).orEmpty().mapNotNull { e ->
        val m = e as? JsonObject ?: return@mapNotNull null
        if ((m["hidden"] as? JsonPrimitive)?.contentOrNull == "true") return@mapNotNull null
        val id = m.s("model").ifBlank { m.s("id") }.ifBlank { return@mapNotNull null }
        Model(id, m.s("displayName").ifBlank { id })
    }

    // ---------- turno ----------
    /** Código do erro do turno: codexErrorInfo pode ser string ("usageLimitExceeded") ou objeto ({"usageLimitExceeded":{...}}). */
    fun errorInfo(error: JsonObject?): String {
        val e = error?.get("codexErrorInfo") ?: return ""
        return when (e) {
            is JsonPrimitive -> e.contentOrNull.orEmpty()
            is JsonObject -> e.keys.firstOrNull().orEmpty()
            else -> ""
        }
    }

    /** Texto de um item completo do tipo agentMessage (aceita payload achatado ou aninhado). */
    fun agentText(item: JsonObject?): String? {
        val i = item ?: return null
        val p = if (i.s("type").isNotEmpty()) i else i.o("payload") ?: return null
        return if (p.s("type") == "agentMessage") p.s("text") else null
    }

    /** Histórico do Fluwy (sem o system) em texto para o primeiro turno de uma thread nova. */
    fun transcript(messages: List<dev.fluwy.app.data.LlmMessage>): String = messages.filter { it.role != "system" }.joinToString("\n\n") { m ->
        when (m.role) {
            "user" -> "[usuário]\n" + m.content.orEmpty()
            "assistant" -> "[assistente]\n" + m.content.orEmpty() + (m.toolCallsJson?.let { "\n(chamadas: $it)" } ?: "")
            "tool" -> "[resultado de ferramenta ${m.toolCallId.orEmpty()}]\n" + m.content.orEmpty()
            else -> m.content.orEmpty()
        }
    }.trim()
}
