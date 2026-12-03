package dev.fluwy.app.agent

import dev.fluwy.app.agent.AgentRunner.ToolResult
import dev.fluwy.app.browser.WebApiHub
import dev.fluwy.app.browser.WebApiInspect
import dev.fluwy.app.browser.WebApiPromotion
import dev.fluwy.app.data.WebApi
import dev.fluwy.app.prompts.Prompts
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/**
 * webapi_inspect: script de leitura na página JÁ carregada da API (sem recarregar se a URL não mudou), saída bruta
 * compacta; não conta como teste. webapi_promote: troca uma API browser pela versão http se trouxer os mesmos dados.
 */
internal suspend fun AgentRunner.webApiExtraTool(sessionId: String, name: String, a: JsonObject): ToolResult {
    fun s(k: String) = a[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    return when (name) {
        "webapi_inspect" -> {
            val code = s("code").ifBlank {
                val cf = s("code_file").takeIf { it.isNotBlank() } ?: return ToolResult("ERRO: informe code (script de leitura que faz return …) ou code_file.")
                val ws = workspace(sessionId).canonicalFile
                val f = File(ws, cf.removePrefix("/root/workspace/").trimStart('/')).canonicalFile
                if (!f.path.startsWith(ws.path) || !f.isFile) return ToolResult("ERRO: code_file não encontrado: $cf")
                f.readText()
            }
            val args = webApiArgs(a["args"]) ?: return ToolResult("ERRO: args precisa ser um objeto JSON.")
            val r = WebApiInspect.run(ctx, s("url_template"), args, code, a["desktop"]?.jsonPrimitive?.booleanOrNull ?: false)
            ToolResult(Prompts.render("webapi.inspect_result", mapOf("url" to r.url, "state" to if (r.reloaded) "carregada agora" else "reaproveitada, sem recarregar",
                "closed" to r.dismissed.joinToString(" · ").ifBlank { "nenhum" }, "output" to SecretVault.redact(sessionId, r.output))))
        }
        "webapi_promote" -> {
            val api = WebApiHub.find(ctx, s("slug")) ?: return ToolResult("ERRO: API \"${s("slug")}\" não existe.")
            if (api.mode == "http") return ToolResult("OK: ${api.slug} já está em mode=http.")
            if (api.sensitive) return ToolResult(Prompts.render("webapi.promote_sensitive"))
            if (s("http").isBlank() && a["http"] !is JsonObject) return webApiGuidedPromote(sessionId, api, a)
            val (spec, errs) = parseHttpSpec(a["http"])
            if (spec == null || errs.isNotEmpty()) return ToolResult(Prompts.render("webapi.http_invalid", mapOf("errors" to errs.joinToString("\n- ", "- "), "lb" to "{{")))
            if (httpSensitive(spec, false)) return ToolResult(Prompts.render("webapi.promote_sensitive"))
            if (webApiPassed[sessionId] != httpSpecHash(spec)) return ToolResult(Prompts.render("webapi.http_save_untested"))
            val args = webApiArgs(a["args"]) ?: return ToolResult("ERRO: args precisa ser um objeto JSON.")
            val secrets = { k: String -> SecretVault.resolve(sessionId, k) }
            val browserOut = WebApiHub.execute(ctx, api, args, workspace(sessionId), secrets = secrets)
            val httpOut = WebApiHub.execute(ctx, WebApi(slug = api.slug, name = api.name, urlTemplate = spec.url, code = "", params = api.params, mode = "http", http = spec),
                args, workspace(sessionId), secrets = secrets)
            val v = WebApiPromotion.compare(browserOut, httpOut)
            if (!v.ok) return ToolResult(Prompts.render("webapi.promote_kept", mapOf("reason" to v.reason)))
            // Contrato da API (args de exemplo + asserts) também precisa passar na versão http antes de promover.
            dev.fluwy.app.browser.WebApiLifecycle.gate(api.contract, httpOut)?.let { return ToolResult(Prompts.render("webapi.promote_kept", mapOf("reason" to "contrato: $it"))) }
            val base = store.state.value.webApis.firstOrNull { it.slug == api.slug } ?: api
            store.upsertWebApi(base.copy(builtin = false, code = api.code, urlTemplate = spec.url, params = api.params, description = api.description, mode = "http", http = spec, source = "ia"))
            ToolResult(Prompts.render("webapi.promote_ok", mapOf("slug" to api.slug, "reason" to v.reason)))
        }
        else -> ToolResult("ERRO: ferramenta desconhecida $name")
    }
}
