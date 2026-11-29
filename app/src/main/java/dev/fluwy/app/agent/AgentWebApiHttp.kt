package dev.fluwy.app.agent

import dev.fluwy.app.agent.AgentRunner.ToolResult
import dev.fluwy.app.browser.WebApiHttpGuard
import dev.fluwy.app.browser.WebApiHub
import dev.fluwy.app.data.SessionStatus
import dev.fluwy.app.data.WebApi
import dev.fluwy.app.data.WebApiHttpSpec
import dev.fluwy.app.data.WebApiParam
import dev.fluwy.app.prompts.Prompts
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

private val specJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

/** A chamada pede o modo http? */
internal fun isHttpMode(a: JsonObject) = a["mode"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase() == "http"

/** Especificação http dos argumentos (objeto ou texto JSON) + erros de validação. */
internal fun parseHttpSpec(e: JsonElement?): Pair<WebApiHttpSpec?, List<String>> {
    val o = when (e) {
        is JsonObject -> e
        is JsonPrimitive -> runCatching { Json.parseToJsonElement(e.content) as? JsonObject }.getOrNull()
        else -> null
    } ?: return null to listOf("http precisa ser um objeto JSON com method, url, headers, query, body, results_path, fields…")
    val spec = runCatching { specJson.decodeFromJsonElement(WebApiHttpSpec.serializer(), o) }.getOrElse { return null to listOf("http inválido: ${it.message?.take(160)}") }
    return spec to WebApiHttpGuard.checkSpec(spec)
}

internal fun httpSpecHash(spec: WebApiHttpSpec) = ("http\u0000" + specJson.encodeToString(WebApiHttpSpec.serializer(), spec)).hashCode()

/** Ação que altera estado: método mutável ou marcada como sensível. */
internal fun httpSensitive(spec: WebApiHttpSpec, flagged: Boolean) = flagged || spec.method.uppercase() in WebApiHttpGuard.MUTATING

/** webapi_test / webapi_save no modo http (requisição direta, sem WebView). */
internal suspend fun AgentRunner.webApiHttpTool(sessionId: String, name: String, a: JsonObject): ToolResult {
    val (spec, errs) = parseHttpSpec(a["http"])
    if (spec == null || errs.isNotEmpty()) return ToolResult(Prompts.render("webapi.http_invalid", mapOf("errors" to errs.joinToString("\n- ", "- "), "lb" to "{{")))
    val flagged = a["sensitive"]?.jsonPrimitive?.booleanOrNull == true
    fun s(k: String) = a[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    val params = runCatching { Json { ignoreUnknownKeys = true }.decodeFromString<List<WebApiParam>>(s("params").ifBlank { "[]" }) }
        .getOrElse { return ToolResult("ERRO: params não é uma lista JSON válida: ${it.message?.take(160)}") }
    when (name) {
        "webapi_test" -> {
            val args = webApiArgs(a["args"]) ?: return ToolResult("ERRO: args precisa ser um objeto JSON.")
            val nTests = webApiTests.merge(sessionId, 1, Int::plus) ?: 1
            if (nTests > 12) return ToolResult(Prompts.render("webapi.http_paused"), SessionStatus.WAITING_USER)
            val draft = WebApi(slug = s("slug").ifBlank { "teste" }, name = "teste", urlTemplate = spec.url, code = "", params = params, mode = "http", http = spec)
            val dry = httpSensitive(spec, flagged)
            val out = WebApiHub.dryOk(draft.slug, WebApiHub.execute(ctx, draft, args, workspace(sessionId), secrets = { SecretVault.resolve(sessionId, it) }, dryRun = dry))
                .let { materializeBinary(sessionId, draft.slug, it) }
            val passed = out.contains("\"ok\":true") && Regex("\"results\":\\[\\s*\\{").containsMatchIn(out)
            if (passed) { webApiPassed[sessionId] = httpSpecHash(spec); webApiTests.remove(sessionId) }
            val head = if (passed) "PASSOU (mode=http${if (dry) ", teste seguro sem envio" else ""})"
                else "FALHOU — motivo: " + dev.fluwy.app.browser.WebApiPackage.failureReason(out) + " (falha seguida $nTests/12)"
            return ToolResult(head + (if (!passed) "\n" + Prompts.render("webapi.http_fallback") else "") + ":\n" + out.take(12_000))
        }
        "webapi_save" -> {
            val slug = s("slug").trim()
            if (!WebApiHub.validSlug(slug)) return ToolResult("ERRO: slug inválido (minúsculas, números e _, 3–40, começando por letra).")
            if (webApiPassed[sessionId] != httpSpecHash(spec)) return ToolResult(Prompts.render("webapi.http_save_untested"))
            store.upsertWebApi(WebApi(slug = slug, name = s("name").ifBlank { slug }, description = s("description"), urlTemplate = spec.url, code = "",
                params = params, source = "ia", mode = "http", http = spec,
                sensitive = WebApiHub.find(ctx, slug)?.sensitive == true || httpSensitive(spec, flagged)))
            webApiTests.remove(sessionId)
            return ToolResult("OK: Web API \"$slug\" salva no hub (mode=http, sem browser). Qualquer agente chama com webapi_call(api=\"$slug\", args={…}).")
        }
    }
    return ToolResult("ERRO: ferramenta desconhecida $name")
}
