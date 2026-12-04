package dev.fluwy.app.lince

import android.content.Context
import dev.fluwy.app.lince.LinceLadder.Tier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Lince — o motor de leitura da web do Fluwy (scrape, mapa e crawl), separado do browser interativo.
 *
 *  • Browser (browser_*): o agente CLICA, digita, loga, preenche — uma aba visível e controlada.
 *  • Lince (web_fetch/web_map/web_crawl): só LÊ — devolve Markdown limpo, sobe sozinho pela escada
 *    HTTP → navegador invisível → verificação humana, lembra o que funcionou em cada site e respeita o ritmo do site.
 *  • Integração: os dois usam o mesmo perfil de cookies (o que o usuário ou o agente logou no browser vale no Lince),
 *    e web_fetch(from_browser=true) converte em Markdown a página que o browser do agente tem aberta.
 */
object Lince {
    sealed class Outcome {
        data class Ok(val page: LinceMarkdown.Page, val tier: Tier, val note: String = "", val links: List<LinceLinks.Link> = emptyList()) : Outcome()
        data class Raw(val url: String, val body: String, val contentType: String) : Outcome()
        data class Challenge(val url: String, val reason: String) : Outcome()
        data class Error(val message: String) : Outcome()
    }

    suspend fun scrape(ctx: Context, url: String, mode: String = "auto", crawl: Boolean = false, wantLinks: Boolean = false): Outcome = withContext(Dispatchers.IO) {
        val host = LinceLinks.host(url)
        var tier = LinceLadder.start(mode, LinceMemory.remembered(ctx, host))
        var httpPage: LinceMarkdown.Page? = null
        var httpLinks = emptyList<LinceLinks.Link>()
        var escalation = ""
        if (tier == Tier.HTTP) {
            LinceMemory.pace(host, LinceLadder.pacingMs(crawl, Tier.HTTP))
            val r = LinceHttp.get(url)
            val textual = r.contentType.isBlank() || r.contentType.contains("html")
            if (r.code in 200..299 && !textual) {
                if (r.body.isBlank()) return@withContext Outcome.Error("conteúdo não textual (${r.contentType}): baixe com shell (curl) se precisar do arquivo.")
                return@withContext Outcome.Raw(r.finalUrl, r.body, r.contentType)
            }
            val page = if (r.body.isNotBlank() && textual) runCatching { LinceMarkdown.convert(r.body, r.finalUrl) }.getOrNull() else null
            val why = LinceLadder.httpInsufficient(LinceLadder.HttpOutcome(r.code, r.contentType, r.body, page?.markdown?.length ?: 0))
            if (why == null) {
                if (r.code >= 400) return@withContext Outcome.Error("HTTP ${r.code} em $url")
                LinceMemory.remember(ctx, host, Tier.HTTP)
                return@withContext Outcome.Ok(page ?: LinceMarkdown.Page("", r.finalUrl, "", ""), Tier.HTTP,
                    links = if (wantLinks) LinceLinks.extract(r.body, r.finalUrl) else emptyList())
            }
            httpPage = page
            if (wantLinks && r.body.isNotBlank()) httpLinks = LinceLinks.extract(r.body, r.finalUrl)
            escalation = why
            if (mode.equals("http", true)) return@withContext page?.let { Outcome.Ok(it, Tier.HTTP, note = "HTTP insuficiente: $why") } ?: Outcome.Error("HTTP insuficiente: $why")
            tier = Tier.RENDER
        }
        LinceMemory.pace(host, LinceLadder.pacingMs(crawl, Tier.RENDER))
        when (val res = LinceRender.load(url)) {
            is LinceRender.Result.Page -> {
                val page = LinceMarkdown.convert(res.html, res.url).let { if (it.title.isBlank()) it.copy(title = res.title) else it }
                LinceMemory.remember(ctx, host, Tier.RENDER)
                val note = listOfNotNull(escalation.takeIf { it.isNotBlank() }?.let { "aberto no navegador porque o HTTP deu: $it" }, res.warning.takeIf { it.isNotBlank() }).joinToString("; ")
                Outcome.Ok(page, Tier.RENDER, note, links = if (wantLinks) LinceLinks.extract(res.html, res.url) else emptyList())
            }
            is LinceRender.Result.Challenge -> Outcome.Challenge(res.url, res.reason)
            is LinceRender.Result.Failed -> httpPage?.takeIf { it.markdown.isNotBlank() }?.let { Outcome.Ok(it, Tier.HTTP, "navegador falhou (${res.error}); conteúdo do HTTP", httpLinks) }
                ?: Outcome.Error("não consegui ler $url: ${res.error}")
        }
    }

    /** Página aberta agora no [browser] do agente, convertida em Markdown. */
    suspend fun fromBrowser(browser: dev.fluwy.app.browser.BrowserHost, wantLinks: Boolean = false): Outcome = when (val r = LinceRender.fromBrowser(browser)) {
        is LinceRender.Result.Page -> Outcome.Ok(withContext(Dispatchers.Default) { LinceMarkdown.convert(r.html, r.url) }, Tier.RENDER, "página aberta no seu browser",
            if (wantLinks) LinceLinks.extract(r.html, r.url) else emptyList())
        is LinceRender.Result.Failed -> Outcome.Error(r.error)
        is LinceRender.Result.Challenge -> Outcome.Challenge(r.url, r.reason)
    }

    /** Texto para o agente: cabeçalho curto + Markdown, cortado em [maxChars]. */
    fun format(o: Outcome.Ok, maxChars: Int): String {
        val via = if (o.tier == Tier.HTTP) "HTTP" else "navegador"
        val head = buildString {
            if (o.page.title.isNotBlank()) append("# ").append(o.page.title).append('\n')
            append("URL: ").append(o.page.url).append(" · Lince via ").append(via).append('\n')
            if (o.page.description.isNotBlank()) append("Resumo: ").append(o.page.description.take(300)).append('\n')
            if (o.note.isNotBlank()) append("Obs.: ").append(o.note).append('\n')
            append('\n')
        }
        val body = o.page.markdown.ifBlank { "(página sem texto legível)" }
        val all = head + body
        return if (all.length <= maxChars) all else all.take(maxChars) + "\n\n[… cortado em $maxChars caracteres; peça max_chars maior se precisar do resto]"
    }

    // ---------- Mapa do site ----------

    data class SiteMap(val root: String, val links: List<LinceLinks.Link>, val fromSitemap: Int, val robots: LinceLinks.Robots)

    suspend fun robots(url: String): LinceLinks.Robots = withContext(Dispatchers.IO) {
        val origin = origin(url) ?: return@withContext LinceLinks.OPEN
        val r = LinceHttp.get("$origin/robots.txt", accept = "text/plain,*/*")
        if (r.code in 200..299 && !r.contentType.contains("html")) LinceLinks.parseRobots(r.body) else LinceLinks.OPEN
    }

    suspend fun map(ctx: Context, url: String, search: String = "", limit: Int = 200): Outcome {
        val (m, fail) = siteMap(ctx, url, limit * 3)
        if (m == null) return fail ?: Outcome.Error("não consegui abrir $url")
        val q = search.trim().lowercase()
        val filtered = m.links.filter { q.isBlank() || it.url.lowercase().contains(q) || it.text.lowercase().contains(q) }.take(limit)
        val body = buildString {
            append("Mapa de ").append(m.root).append(": ").append(filtered.size).append(" URLs")
            if (m.fromSitemap > 0) append(" (sitemap: ").append(m.fromSitemap).append(')')
            if (q.isNotBlank()) append(" com \"").append(search).append('"')
            append("\n\n")
            filtered.forEach { append("- ").append(it.url).append(if (it.text.isNotBlank()) " — ${it.text}" else "").append('\n') }
        }
        return Outcome.Raw(m.root, body, "text/markdown")
    }

    /** Sitemap(s) declarados no robots.txt ou em /sitemap.xml + links da página inicial (mesmo site). */
    internal suspend fun siteMap(ctx: Context, url: String, cap: Int): Pair<SiteMap?, Outcome?> = withContext(Dispatchers.IO) {
        val origin = origin(url) ?: return@withContext null to Outcome.Error("URL inválida")
        val robots = robots(url)
        val fromMaps = LinkedHashSet<String>()
        val queue = ArrayDeque(robots.sitemaps.ifEmpty { listOf("$origin/sitemap.xml") }.take(5))
        var fetched = 0
        while (queue.isNotEmpty() && fromMaps.size < cap && fetched < 8) {
            val sm = LinceHttp.get(queue.removeFirst(), accept = "application/xml,text/xml,*/*"); fetched++
            if (sm.code !in 200..299 || sm.body.isBlank()) continue
            val parsed = LinceLinks.parseSitemap(sm.body)
            parsed.nested.take(5).forEach { queue.addLast(it) }
            parsed.urls.filter { LinceLinks.sameSite(it, origin, subdomains = true) }.forEach { if (fromMaps.size < cap) fromMaps += it }
        }
        val page = scrape(ctx, url, wantLinks = true)
        if (page is Outcome.Challenge) return@withContext null to page
        val pageLinks = (page as? Outcome.Ok)?.links.orEmpty().filter { LinceLinks.sameSite(it.url, origin) }
        if (pageLinks.isEmpty() && fromMaps.isEmpty()) return@withContext null to ((page as? Outcome.Error) ?: Outcome.Error("nenhum link encontrado em $url"))
        val merged = LinkedHashMap<String, LinceLinks.Link>()
        pageLinks.forEach { merged[it.url] = it }
        fromMaps.forEach { if (it !in merged) merged[it] = LinceLinks.Link(it, "") }
        SiteMap(origin, merged.values.filter { robots.allowed(it.url) }.take(cap), fromMaps.size, robots) to null
    }

    fun origin(url: String): String? = runCatching { java.net.URI(url.trim()).let { if (it.host.isNullOrBlank()) null else "${it.scheme}://${it.host}" + if (it.port > 0) ":${it.port}" else "" } }.getOrNull()
}
