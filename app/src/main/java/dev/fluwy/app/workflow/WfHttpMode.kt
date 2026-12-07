package dev.fluwy.app.workflow

// Decisão pura do nó Requisição HTTP: ler um SITE (Lince) ou chamar uma API (curl no Linux do app).

object WfHttpMode {
    enum class Route { SITE, API, PROBE }

    val MODES = listOf("auto" to "Automático", "site" to "Site (Lince)", "api" to "API (curl)")

    private val AUTH = Regex("^(authorization|x-api-key|api-key|apikey|x-auth-token|x-access-token|proxy-authorization)\\s*:", RegexOption.IGNORE_CASE)
    private val API_URL = Regex("(^https?://api\\.|/api(/|\\?|$)|/v\\d+(/|\\?|$)|\\.json(\\?|$)|graphql|[?&](format|output)=json|/rest/|/webhook)", RegexOption.IGNORE_CASE)

    fun headerLines(headers: String) = headers.lines().map { it.trim() }.filter { it.contains(':') }

    /** PROBE = modo automático sem pistas: faz o GET e decide pelo Content-Type da resposta ([isHtml]). */
    fun decide(mode: String, method: String, headers: String, url: String, body: String = ""): Route {
        when (mode.trim().lowercase()) { "site" -> return Route.SITE; "api" -> return Route.API }
        val m = method.trim().uppercase().ifBlank { "GET" }
        if (m !in setOf("GET", "HEAD")) return Route.API
        val hs = headerLines(headers)
        if (hs.any { AUTH.containsMatchIn(it) }) return Route.API
        val accept = hs.firstOrNull { it.lowercase().startsWith("accept:") }?.substringAfter(':')?.lowercase().orEmpty()
        if (accept.contains("json") || accept.contains("xml") && !accept.contains("html")) return Route.API
        if (accept.contains("text/html")) return Route.SITE
        if (body.isNotBlank()) return Route.API
        if (API_URL.containsMatchIn(url.trim())) return Route.API
        return Route.PROBE
    }

    fun isHtml(contentType: String, body: String): Boolean =
        contentType.lowercase().let { it.contains("text/html") || it.contains("xhtml") } ||
            (contentType.isBlank() && Regex("^\\s*(<!doctype html|<html)", RegexOption.IGNORE_CASE).containsMatchIn(body.take(500)))

    private fun q(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ").replace("\r", " ") + "\""

    /** Arquivo de configuração do curl (-K): URL, método e cabeçalhos ficam fora da linha de comando (sem segredos em args/logs). */
    fun curlConfig(method: String, url: String, headers: String, hasBody: Boolean, bodyIsJson: Boolean, bodyPath: String, outPath: String, timeoutSec: Int): String {
        val m = method.trim().uppercase().ifBlank { "GET" }
        val hs = headerLines(headers)
        return buildString {
            appendLine("url = ${q(url.trim())}")
            appendLine("request = ${q(m)}")
            appendLine("location"); appendLine("silent"); appendLine("show-error"); appendLine("compressed")
            appendLine("max-time = ${timeoutSec.coerceIn(1, 300)}")
            appendLine("connect-timeout = 15")
            appendLine("output = ${q(outPath)}")
            appendLine("write-out = ${q("%{http_code} %{content_type}")}")
            hs.forEach { appendLine("header = ${q(it)}") }
            if (hasBody && m != "GET") {
                if (hs.none { it.lowercase().startsWith("content-type:") })
                    appendLine("header = ${q("Content-Type: " + if (bodyIsJson) "application/json" else "text/plain; charset=utf-8")}")
                appendLine("data-binary = ${q("@$bodyPath")}")
            }
        }
    }

    /** Lê a saída do write-out ("200 application/json"); null se não veio. */
    fun parseWriteOut(out: String): Pair<Int, String>? {
        val line = out.lines().map { it.trim() }.lastOrNull { Regex("^\\d{3}( |$)").containsMatchIn(it) } ?: return null
        return line.substringBefore(' ').toInt() to line.substringAfter(' ', "").trim()
    }
}
