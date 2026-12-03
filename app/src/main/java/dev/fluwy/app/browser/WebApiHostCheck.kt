package dev.fluwy.app.browser

/**
 * A página final pertence ao site esperado? (diag: teste do Google terminou em reqbin-com.translate.goog e o resultado
 * foi aceito como se fosse do Google). Host esperado = host fixo do template (ou da URL pedida); a URL final precisa
 * ser do mesmo site ou de um site da mesma marca (duck.ai → duckduckgo.com). Proxies/tradutores/cache nunca contam
 * como o site. Puro (JVM).
 */
object WebApiHostCheck {
    private val PROXY = Regex("(^|\\.)(translate\\.goog|translate\\.google\\.[a-z.]+|webcache\\.googleusercontent\\.com|archive\\.(org|ph|is|today)|proxysite\\.com|croxyproxy\\.com)$")

    /** Host fixo do template (antes de qualquer `${`/`{{`), ou "" quando o host vem de argumento. */
    fun staticHost(template: String): String {
        val t = template.trim()
        val rest = t.substringAfter("://", "").ifEmpty { return "" }
        val hostPart = rest.substringBefore('/').substringBefore('?').substringBefore('#')
        if (hostPart.contains("\${") || hostPart.contains("{{") || hostPart.isBlank()) return ""
        return hostPart.substringAfter('@').substringBefore(':').lowercase()
    }

    fun hostOf(url: String): String = runCatching { java.net.URI(url.trim()).host?.lowercase() }.getOrNull().orEmpty()

    private fun brand(host: String): String = WebApiPool.site("https://$host").substringBefore('.')

    /** null = ok; senão o motivo (texto curto pt-BR). */
    fun mismatch(expectedHost: String, finalUrl: String): String? {
        val exp = expectedHost.lowercase().removePrefix("www.")
        val fin = hostOf(finalUrl).removePrefix("www.")
        if (exp.isBlank() || fin.isBlank() || finalUrl.startsWith("about:")) return null
        if (PROXY.containsMatchIn(fin) && !PROXY.containsMatchIn(exp))
            return "página de destino inesperada: $fin é um proxy/tradutor, não $exp"
        if (exp == fin || fin.endsWith(".$exp") || exp.endsWith(".$fin")) return null
        val be = brand(exp); val bf = brand(fin)
        if (WebApiPool.site("https://$exp") == WebApiPool.site("https://$fin")) return null
        if (be.length >= 3 && bf.length >= 3 && (bf.startsWith(be) || be.startsWith(bf))) return null
        return "página de destino inesperada: terminou em $fin, esperado $exp"
    }
}
