package dev.fluwy.app.agent

/**
 * Leitura direta E browser bloqueados (403/429/forbidden) — típico de APIs públicas que exigem token
 * (ex.: api.mercadolibre.com). Em vez de deixar o agente insistir, sugere a fonte alternativa: a página HTML
 * pública do mesmo site, que costuma trazer JSON-LD/estado embutido. Puro, testável na JVM.
 */
object BlockedSourceHint {
    private val BLOCK = Regex("HTTP 40[13]|HTTP 429|\\bforbidden\\b|limitando os acessos|bloqueou a leitura|access denied|unauthorized", RegexOption.IGNORE_CASE)

    fun isBlocked(text: String): Boolean = BLOCK.containsMatchIn(text)

    /** Host do site "humano" correspondente: api.x.com → www.x.com (null se não for host de API). */
    fun siteFor(url: String): String? {
        val host = runCatching { java.net.URI(url.trim()).host }.getOrNull()?.lowercase() ?: return null
        val base = host.removePrefix("api.").removePrefix("apis.").removePrefix("api-")
        return if (base == host) null else "https://www.$base"
    }

    fun hint(url: String, direct: String, browser: String): String? {
        if (!isBlocked(direct) || !isBlocked(browser)) return null
        val host = runCatching { java.net.URI(url.trim()).host }.getOrNull() ?: return null
        return dev.fluwy.app.prompts.Prompts.render("tool.blocked_source_hint", mapOf("host" to host, "site" to (siteFor(url) ?: "a página pública do site")))
    }
}
