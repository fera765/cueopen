package dev.fluwy.app.browser

import dev.fluwy.app.data.WebApi
import dev.fluwy.app.data.WebApiParam
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Pacote de uma Web API do hub (arquivo `.fluwyapi.json`) para baixar e subir em outro aparelho.
 * Leva só a definição: nada de estatísticas, cookies ou dados do usuário.
 */
object WebApiPackage {
    const val FORMAT = "fluwy-webapi"
    const val VERSION = 1
    const val MIME = "application/json"

    @Serializable
    data class Pkg(
        val format: String = FORMAT,
        val version: Int = VERSION,
        val slug: String,
        val name: String,
        val description: String = "",
        val url_template: String,
        val code: String = "",
        val params: List<WebApiParam> = emptyList(),
        val wait_for: String = "",
        val desktop: Boolean = false,
        val inject: List<String> = emptyList(),
        val sensitive: Boolean = false,
        /** "browser" (padrão, pacotes antigos) ou "http". */
        val mode: String = "browser",
        val http: dev.fluwy.app.data.WebApiHttpSpec? = null,
        /** Argumentos usados para validar a API ao instalar. */
        val test_args: JsonObject = JsonObject(emptyMap()),
        /** Teste de contrato (opcional; pacotes antigos não têm) e versão da definição. */
        val contract: WebApiContract? = null,
        val api_version: Int = 1,
    )

    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }

    fun fileName(a: WebApi) = "${a.slug}.fluwyapi.json"

    fun export(a: WebApi): String = json.encodeToString(Pkg.serializer(), Pkg(
        slug = a.slug, name = a.name, description = a.description, url_template = a.urlTemplate, code = a.code,
        params = a.params, wait_for = a.waitFor, desktop = a.desktop, inject = a.inject, sensitive = a.sensitive,
        mode = WebApiModeAdvisor.effectiveMode(a), http = a.http.takeIf { WebApiModeAdvisor.effectiveMode(a) == "http" },
        test_args = a.contract?.args ?: defaultArgs(a.params), contract = a.contract, api_version = a.version,
    ))

    /** Argumentos de teste a partir dos padrões dos parâmetros (o usuário completa os obrigatórios sem padrão). */
    fun defaultArgs(params: List<WebApiParam>) = JsonObject(params.filter { it.default.isNotBlank() || it.required }
        .associate { it.name to JsonPrimitive(it.default) })

    sealed class Parsed {
        data class Ok(val api: WebApi, val testArgs: JsonObject) : Parsed()
        data class Invalid(val reasons: List<String>) : Parsed()
    }

    /** Validação estática: formato, slug, URL, código, parâmetros e bibliotecas. Não executa nada. */
    fun parse(text: String): Parsed {
        val pkg = runCatching { json.decodeFromString(Pkg.serializer(), text) }
            .getOrElse { return Parsed.Invalid(listOf("Arquivo não é um pacote de Web API do Fluwy (JSON inválido ou campos ausentes).")) }
        val r = ArrayList<String>()
        if (pkg.format != FORMAT) r += "Formato desconhecido: \"${pkg.format}\"."
        if (pkg.version > VERSION) r += "Pacote de uma versão mais nova do app (v${pkg.version}); atualize o Fluwy."
        if (!WebApiHub.validSlug(pkg.slug)) r += "slug inválido: use minúsculas, números e _ (3 a 40, começando por letra)."
        if (pkg.name.isBlank()) r += "name vazio."
        if (!Regex("^\\s*https://", RegexOption.IGNORE_CASE).containsMatchIn(pkg.url_template)) r += "url_template precisa começar com https://."
        val http = pkg.mode == "http"
        if (pkg.mode !in setOf("browser", "http")) r += "mode inválido: ${pkg.mode} (browser ou http)."
        if (http) {
            if (pkg.http == null) r += "mode=http sem a especificação http."
            else WebApiHttpGuard.checkSpec(pkg.http).forEach { r += "http: $it" }
            if (pkg.http != null && !pkg.http.url.trim().startsWith("https://", true)) r += "http.url precisa começar com https://."
        }
        if (!http && pkg.code.isBlank()) r += "code vazio."
        if (pkg.code.length > 200_000) r += "code grande demais (máx. 200 KB)."
        pkg.inject.filterNot { it.startsWith("https://") }.takeIf { it.isNotEmpty() }?.let { r += "inject só aceita URLs https: ${it.joinToString()}" }
        val names = pkg.params.map { it.name }
        if (names.any { !Regex("^[a-zA-Z_][a-zA-Z0-9_]{0,39}$").matches(it) }) r += "nome de parâmetro inválido em params."
        if (names.size != names.toSet().size) r += "params com nomes repetidos."
        if (pkg.params.any { it.type !in setOf("string", "number", "integer", "boolean", "array", "object") }) r += "tipo de parâmetro inválido em params."
        if (r.isNotEmpty()) return Parsed.Invalid(r)
        return Parsed.Ok(WebApi(slug = pkg.slug, name = pkg.name, description = pkg.description, urlTemplate = pkg.url_template.trim(),
            code = pkg.code, params = pkg.params, waitFor = pkg.wait_for, desktop = pkg.desktop, inject = pkg.inject,
            sensitive = pkg.sensitive || (http && pkg.http?.method?.uppercase() in WebApiHttpGuard.MUTATING),
            mode = if (http) "http" else "browser", http = pkg.http.takeIf { http }, source = "upload", contract = pkg.contract, state = WebApiLifecycle.DRAFT), pkg.test_args)
    }

    /** Parâmetros obrigatórios sem valor nos argumentos de teste. */
    fun missingTestArgs(api: WebApi, args: JsonObject): List<String> = api.params.filter { p ->
        p.required && (args[p.name] as? JsonPrimitive)?.content.isNullOrBlank() && args[p.name] !is JsonObject && args[p.name] !is kotlinx.serialization.json.JsonArray
    }.map { it.name }

    /** Mesma regra do webapi_test: ok:true e results com pelo menos um item. */
    fun passed(output: String) = output.contains("\"ok\":true") && Regex("\"results\":\\[\\s*\\{").containsMatchIn(output)

    /** Por que um teste não passou, em uma frase acionável. */
    fun failureReason(output: String): String {
        val t = output.trim()
        val o = runCatching { Json.parseToJsonElement(t) as? JsonObject }.getOrNull()
        return when {
            t.startsWith("timeout", true) || t.contains("não terminou em") -> "a função não terminou a tempo (await sem fim, stream que não fecha ou seletor que não aparece)"
            o == null -> "a saída não é um objeto JSON; a função precisa fazer return { ok: true, results: [...] }"
            o["error"] != null -> "a função devolveu erro: " + o["error"].toString().take(200)
            o["ok"]?.toString() != "true" -> "faltou ok: true no objeto devolvido"
            o["results"] == null -> "faltou o campo results (lista de itens)"
            !passed(t) -> "results veio vazio: confira os seletores/dados na página real (webapi_probe ou browser_js)"
            else -> "ok"
        }
    }

    /** Conferência barata de sintaxe: delimitadores balanceados fora de strings e comentários. */
    fun balanced(code: String): Boolean {
        val stack = ArrayDeque<Char>(); var i = 0
        val pairs = mapOf(')' to '(', ']' to '[', '}' to '{')
        while (i < code.length) {
            val c = code[i]
            when {
                code.startsWith("//", i) -> { i = code.indexOf('\n', i).let { if (it < 0) code.length else it }; continue }
                code.startsWith("/*", i) -> { i = code.indexOf("*/", i + 2).let { if (it < 0) code.length else it + 2 }; continue }
                c == '"' || c == '\'' || c == '`' -> {
                    i++
                    while (i < code.length && code[i] != c) { if (code[i] == '\\') i++; i++ }
                }
                c in "([{" -> stack.addLast(c)
                c in ")]}" -> if (stack.removeLastOrNull() != pairs[c]) return false
            }
            i++
        }
        return stack.isEmpty()
    }
}
