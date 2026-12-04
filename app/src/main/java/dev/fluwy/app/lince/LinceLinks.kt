package dev.fluwy.app.lince

import org.jsoup.Jsoup
import java.net.URI

/** Links, sitemap e robots.txt do Lince (puro, JVM-testável). */
object LinceLinks {
    data class Link(val url: String, val text: String)

    private val SKIP_EXT = Regex("\\.(jpg|jpeg|png|gif|webp|svg|ico|css|js|mp4|mp3|webm|zip|rar|7z|gz|exe|apk|dmg|woff2?|ttf)(\\?|$)", RegexOption.IGNORE_CASE)
    private val TRACKING = setOf("utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content", "fbclid", "gclid", "mc_cid", "mc_eid", "ref_src")

    /** URL canônica para não visitar a mesma página duas vezes: sem #âncora, sem rastreadores, host minúsculo, sem / final. */
    fun normalize(raw: String): String? = runCatching {
        val u = URI(raw.trim())
        if (u.scheme?.lowercase() !in setOf("http", "https") || u.host.isNullOrBlank()) return null
        val query = u.rawQuery?.split('&')?.filter { p -> p.isNotBlank() && p.substringBefore('=').lowercase() !in TRACKING }?.sorted()?.joinToString("&")
        val path = (u.rawPath ?: "").ifBlank { "/" }.let { if (it.length > 1) it.trimEnd('/') else it }
        val port = if (u.port > 0 && u.port != 80 && u.port != 443) ":${u.port}" else ""
        "${u.scheme.lowercase()}://${u.host.lowercase()}$port$path" + (if (query.isNullOrBlank()) "" else "?$query")
    }.getOrNull()

    fun host(url: String): String = runCatching { URI(url).host.orEmpty().lowercase().removePrefix("www.") }.getOrDefault("")

    /** Mesmo site (aceita subdomínios do mesmo domínio quando [subdomains]). */
    fun sameSite(a: String, b: String, subdomains: Boolean = false): Boolean {
        val ha = host(a); val hb = host(b)
        if (ha.isBlank() || hb.isBlank()) return false
        return ha == hb || (subdomains && (ha.endsWith(".$hb") || hb.endsWith(".$ha")))
    }

    /** Links de uma página HTML, absolutos e normalizados, sem repetidos nem arquivos binários. */
    fun extract(html: String, baseUrl: String): List<Link> {
        val doc = Jsoup.parse(html, baseUrl)
        val seen = LinkedHashMap<String, Link>()
        for (a in doc.select("a[href]")) {
            val abs = a.absUrl("href")
            if (abs.isBlank() || SKIP_EXT.containsMatchIn(abs)) continue
            val n = normalize(abs) ?: continue
            val text = a.text().trim().ifBlank { a.attr("title").trim() }.take(120)
            val prev = seen[n]
            if (prev == null || (prev.text.isBlank() && text.isNotBlank())) seen[n] = Link(n, text)
        }
        return seen.values.toList()
    }

    /** URLs de um sitemap (ou índice de sitemaps: devolve os sub-sitemaps em [nested]). */
    data class Sitemap(val urls: List<String>, val nested: List<String>)

    fun parseSitemap(xml: String): Sitemap {
        val locs = Regex("<loc>\\s*(?:<!\\[CDATA\\[)?\\s*([^<\\]\\s]+)", RegexOption.IGNORE_CASE).findAll(xml).map { it.groupValues[1].replace("&amp;", "&").trim() }.toList()
        val isIndex = Regex("<sitemapindex", RegexOption.IGNORE_CASE).containsMatchIn(xml)
        return if (isIndex) Sitemap(emptyList(), locs) else Sitemap(locs.mapNotNull { normalize(it) }.distinct(), emptyList())
    }

    /** Regras do robots.txt que valem para nós (grupo "*"), mais os sitemaps declarados. */
    data class Robots(val allow: List<String>, val disallow: List<String>, val sitemaps: List<String>, val crawlDelayMs: Long) {
        /** Regra mais longa vence (como o Google); empate favorece Allow. Curingas * e $ suportados. */
        fun allowed(url: String): Boolean {
            val path = runCatching { URI(url).let { (it.rawPath ?: "/").ifBlank { "/" } + (it.rawQuery?.let { q -> "?$q" } ?: "") } }.getOrDefault("/")
            val a = allow.filter { matches(it, path) }.maxOfOrNull { it.length } ?: -1
            val d = disallow.filter { matches(it, path) }.maxOfOrNull { it.length } ?: -1
            return d < 0 || a >= d
        }
    }

    val OPEN = Robots(emptyList(), emptyList(), emptyList(), 0)

    fun parseRobots(txt: String): Robots {
        val allow = mutableListOf<String>(); val disallow = mutableListOf<String>(); val maps = mutableListOf<String>()
        var delay = 0L
        var inStar = false
        var lastWasAgent = false
        for (raw in txt.lineSequence()) {
            val line = raw.substringBefore('#').trim()
            if (line.isBlank()) continue
            val key = line.substringBefore(':').trim().lowercase()
            val value = line.substringAfter(':', "").trim()
            when (key) {
                "user-agent" -> { inStar = if (lastWasAgent) inStar || value == "*" else value == "*"; lastWasAgent = true; continue }
                "sitemap" -> maps += value
                "allow" -> if (inStar && value.isNotBlank()) allow += value
                "disallow" -> if (inStar && value.isNotBlank()) disallow += value
                "crawl-delay" -> if (inStar) delay = ((value.toDoubleOrNull() ?: 0.0) * 1000).toLong().coerceIn(0, 30_000)
            }
            lastWasAgent = false
        }
        return Robots(allow, disallow, maps, delay)
    }

    internal fun matches(rule: String, path: String): Boolean {
        val anchored = rule.endsWith("$")
        val body = rule.removeSuffix("$")
        val rx = body.split('*').joinToString(".*") { Regex.escape(it) }
        return Regex("^$rx" + if (anchored) "$" else "").containsMatchIn(path)
    }

    /** Filtro de caminho do crawl (ex.: "/blog" ou "/docs/" seguido de curinga); vazio = tudo. */
    fun pathMatches(url: String, include: String): Boolean {
        if (include.isBlank()) return true
        val path = runCatching { URI(url).rawPath.orEmpty() }.getOrDefault("")
        return include.split(',').map { it.trim() }.filter { it.isNotBlank() }.any { matches(it, path) }
    }

    /** Nome de arquivo .md estável e legível para uma URL (usado pelo crawl). */
    fun fileName(url: String): String {
        val u = runCatching { URI(url) }.getOrNull()
        val base = ((u?.rawPath ?: "").trim('/').ifBlank { "index" } + (u?.rawQuery?.let { "_$it" } ?: ""))
            .replace(Regex("[^A-Za-z0-9._-]+"), "_").trim('_').take(90).ifBlank { "index" }
        return "$base.md"
    }
}
