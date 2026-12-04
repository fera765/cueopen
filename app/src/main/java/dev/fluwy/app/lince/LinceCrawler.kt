package dev.fluwy.app.lince

import android.content.Context
import java.io.File

/**
 * Crawl do Lince: lê várias páginas do mesmo site em largura (BFS), em ritmo educado, respeitando robots.txt e o
 * Crawl-delay. Cada página vira um .md em [outDir]. Para no primeiro desafio humano (o resto continua depois).
 */
object LinceCrawler {
    const val MAX_PAGES = 25
    private const val MAX_DEPTH = 3
    private const val BUDGET_MS = 4 * 60_000L

    data class Report(val pages: List<Pair<String, String>>, val failed: List<String>, val challenge: Lince.Outcome.Challenge?, val dir: File, val stoppedByTime: Boolean)

    fun fileName(url: String): String = LinceLinks.fileName(url)

    suspend fun crawl(ctx: Context, start: String, maxPages: Int, include: String, outDir: File, onProgress: (Int, String) -> Unit = { _, _ -> }): Report {
        val limit = maxPages.coerceIn(1, MAX_PAGES)
        val root = LinceLinks.normalize(start) ?: start
        val robots = Lince.robots(root)
        val queue = ArrayDeque(listOf(root to 0))
        val seen = hashSetOf(root)
        // Sitemap como semente: páginas que o próprio site declara (úteis quando a home tem poucos links).
        runCatching { Lince.siteMap(ctx, root, limit * 4).first }.getOrNull()?.links
            ?.filter { LinceLinks.pathMatches(it.url, include) }?.forEach { if (seen.add(it.url)) queue.addLast(it.url to 1) }
        val pages = mutableListOf<Pair<String, String>>(); val failed = mutableListOf<String>()
        val deadline = System.currentTimeMillis() + BUDGET_MS
        outDir.mkdirs()
        while (queue.isNotEmpty() && pages.size < limit) {
            if (System.currentTimeMillis() > deadline) return Report(pages, failed, null, outDir, stoppedByTime = true)
            val (url, depth) = queue.removeFirst()
            if (!robots.allowed(url)) continue
            if (url != root && !LinceLinks.pathMatches(url, include)) continue
            if (robots.crawlDelayMs > 0) LinceMemory.pace(LinceLinks.host(url), robots.crawlDelayMs)
            onProgress(pages.size + 1, url)
            when (val o = Lince.scrape(ctx, url, crawl = true, wantLinks = depth < MAX_DEPTH)) {
                is Lince.Outcome.Ok -> {
                    val name = fileName(o.page.url)
                    runCatching { File(outDir, name).writeText(Lince.format(o, 200_000)) }
                    pages += o.page.url to (o.page.title.ifBlank { name })
                    o.links.filter { LinceLinks.sameSite(it.url, root) && LinceLinks.pathMatches(it.url, include) }
                        .forEach { if (seen.add(it.url)) queue.addLast(it.url to depth + 1) }
                }
                is Lince.Outcome.Challenge -> return Report(pages, failed, o, outDir, stoppedByTime = false)
                is Lince.Outcome.Raw -> failed += "$url (não é página HTML)"
                is Lince.Outcome.Error -> failed += "$url (${o.message.take(80)})"
            }
        }
        return Report(pages, failed, null, outDir, stoppedByTime = false)
    }
}
