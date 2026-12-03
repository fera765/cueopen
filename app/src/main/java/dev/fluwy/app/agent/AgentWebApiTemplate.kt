package dev.fluwy.app.agent

import dev.fluwy.app.agent.AgentRunner.ToolResult
import dev.fluwy.app.prompts.Prompts
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

internal sealed class UrlTemplateInherit {
    data class Inherited(val url: String, val note: String) : UrlTemplateInherit()
    data class Missing(val error: String) : UrlTemplateInherit()
}

/** Regras puras de herança do url_template (testáveis na JVM). */
internal object WebApiTemplateRules {
    const val EXAMPLE = "https://site.com/busca?q=\${enc(args.query)}&page=\${Number(args.page||1)}"

    /** Só template de verdade é herdado: URL literal de uma execução anterior repetiria a consulta antiga. */
    fun hasPlaceholders(t: String?): Boolean = t != null && (t.contains("\${") || Regex("\\{\\{\\s*[A-Za-z_]").containsMatchIn(t))

    fun resolve(tool: String, lastPassed0: String?, editTarget0: String?, lastUsed: String?, codeFile: String?): UrlTemplateInherit {
        val lastPassed = lastPassed0?.takeIf { hasPlaceholders(it) }; val editTarget = editTarget0 // template salvo da API em edição (não é execução anterior)
        return resolveOk(tool, lastPassed, editTarget, lastUsed, codeFile)
    }

    private fun resolveOk(tool: String, lastPassed: String?, editTarget: String?, lastUsed: String?, codeFile: String?): UrlTemplateInherit = when {
        !lastPassed.isNullOrBlank() -> UrlTemplateInherit.Inherited(lastPassed,
            Prompts.render("webapi.url_template_inherited", mapOf("source" to "url_template do último teste que PASSOU", "url" to lastPassed)))
        !editTarget.isNullOrBlank() -> UrlTemplateInherit.Inherited(editTarget,
            Prompts.render("webapi.url_template_inherited", mapOf("source" to "url_template da API em edição", "url" to editTarget)))
        else -> UrlTemplateInherit.Missing(Prompts.render("webapi.missing_url_template", mapOf(
            "tool" to tool, "example" to (lastUsed?.takeIf { it.isNotBlank() } ?: EXAMPLE),
            "code_file" to (codeFile?.takeIf { it.isNotBlank() } ?: "minha_api.js"), "last" to lastUsed.orEmpty()),
            mapOf("last" to !lastUsed.isNullOrBlank())))
    }
}

/** url_template ausente no modo browser: herda do último teste aprovado ou da API em edição (avisando); senão, erro com exemplo. */
internal fun AgentRunner.inheritUrlTemplate(sessionId: String, tool: String, a: JsonObject): UrlTemplateInherit {
    val target = store.session(sessionId)?.editTarget?.takeIf { it.kind == EditTargetGuard.WEBAPI }
    val targetUrl = target?.let { t -> runCatching { dev.fluwy.app.browser.WebApiHub.find(ctx, t.id)?.urlTemplate }.getOrNull() }
    return WebApiTemplateRules.resolve(tool, webApiPassedTemplate[sessionId], targetUrl, webApiLastTemplate[sessionId],
        a["code_file"]?.jsonPrimitive?.contentOrNull)
}

/** webapi_get: mostra uma API do hub inteira (template, params, código). As APIs ficam no banco do app, não em arquivos. */
internal fun AgentRunner.webApiGet(slug: String): ToolResult {
    val api = dev.fluwy.app.browser.WebApiHub.find(ctx, slug)
        ?: return ToolResult("ERRO: API \"$slug\" não existe no hub. Mude: use um slug desta lista:\n" + dev.fluwy.app.browser.WebApiHub.catalog(ctx), isError = true)
    return ToolResult(buildString {
        append("Web API ").append(api.slug).append(" (").append(api.mode).append(if (api.enabled) ", ligada" else ", desligada").append(")\n")
        if (api.description.isNotBlank()) append("descrição: ").append(api.description).append('\n')
        append("url_template: ").append(api.urlTemplate).append('\n')
        if (api.waitFor.isNotBlank()) append("wait_for: ").append(api.waitFor).append('\n')
        if (api.desktop) append("desktop: true\n")
        if (api.inject.isNotEmpty()) append("inject: ").append(api.inject.joinToString(",")).append('\n')
        append("params: ").append(api.params.joinToString { it.name + if (it.required) "*" else "" }.ifBlank { "(nenhum)" }).append('\n')
        api.http?.let { append("http: ").append(it.toString().take(2_000)).append('\n') }
        append("code:\n").append(api.code.take(30_000))
    })
}
