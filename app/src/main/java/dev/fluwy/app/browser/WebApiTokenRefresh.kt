package dev.fluwy.app.browser

import dev.fluwy.app.data.WebApiHttpRefresh
import dev.fluwy.app.data.WebApiHttpSpec

/**
 * Tokens da página (csrf, build id, versão de API…) que a requisição http precisa: lidos por uma chamada leve
 * (GET do HTML da própria página, com o cookie store do app) e postos em `{{token:nome}}`. Não falsifica nada:
 * é o mesmo valor que a página entrega a qualquer visitante. Puro (JVM).
 */
object WebApiTokenRefresh {
    private val MARK = Regex("\\{\\{token:([A-Za-z0-9_]+)\\}\\}")

    fun names(spec: WebApiHttpSpec): Set<String> =
        (listOf(spec.url, spec.body) + spec.headers.values + spec.query.values).flatMap { t -> MARK.findAll(t).map { it.groupValues[1] } }.toSet()

    /** Problemas da configuração de refresh (erros acionáveis). */
    fun check(spec: WebApiHttpSpec): List<String> {
        val used = names(spec); val r = spec.refresh
        if (r == null) return if (used.isEmpty()) emptyList() else listOf("{{token:${used.first()}}} sem refresh: adicione refresh={url, extract:{${used.first()}: regex}}")
        val out = ArrayList<String>()
        if (HostVerificationGate.hostKey(r.url) != HostVerificationGate.hostKey(spec.url)) out += "refresh.url precisa ser do mesmo site da url"
        (used - r.extract.keys).forEach { out += "token $it sem regex em refresh.extract" }
        r.extract.forEach { (k, rx) -> if (runCatching { Regex(rx) }.isFailure) out += "regex inválida em refresh.extract.$k" }
        return out
    }

    /** Extrai os tokens do texto da página; faltou algum → nome dele (erro acionável). */
    fun extract(r: WebApiHttpRefresh, page: String): Pair<Map<String, String>, List<String>> {
        val got = LinkedHashMap<String, String>(); val missing = ArrayList<String>()
        r.extract.forEach { (k, rx) ->
            val v = runCatching { Regex(rx).find(page)?.let { m -> m.groupValues.drop(1).firstOrNull { it.isNotEmpty() } ?: m.value } }.getOrNull()
            if (v.isNullOrBlank()) missing += k else got[k] = v
        }
        return got to missing
    }

    fun apply(spec: WebApiHttpSpec, tokens: Map<String, String>): WebApiHttpSpec {
        fun sub(t: String) = MARK.replace(t) { m -> tokens[m.groupValues[1]] ?: m.value }
        return spec.copy(url = sub(spec.url), body = sub(spec.body), headers = spec.headers.mapValues { sub(it.value) }, query = spec.query.mapValues { sub(it.value) })
    }

    /** Valores de token conhecidos na página → regex que os relê (meta/inputs/JSON comuns). */
    fun regexFor(name: String): String = when (name.lowercase()) {
        "csrf", "xsrf" -> "(?i)(?:name=[\"'](?:csrf-token|_csrf|csrf|xsrf-token)[\"'][^>]*content=[\"']([^\"']+))|(?:[\"'](?:csrfToken|csrf_token|_csrf)[\"']\\s*:\\s*[\"']([^\"']+))"
        else -> "(?i)[\"']$name[\"']\\s*:\\s*[\"']([^\"']+)"
    }
}
