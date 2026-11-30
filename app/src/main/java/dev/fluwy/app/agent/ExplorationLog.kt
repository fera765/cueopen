package dev.fluwy.app.agent

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.net.URI
import java.util.concurrent.ConcurrentHashMap

/**
 * Memória de exploração da sessão: o que o agente já visitou e descobriu na web (sites, URLs, endpoints, seletores,
 * erros/bloqueios, conclusões e buscas). É estruturada e persistida em `.fluwy/exploration.json` no workspace da
 * sessão, então sobrevive à compactação do contexto e a "continuar". Entra no prompt como bloco curto
 * (`<exploration_log>`) e as ferramentas de exploração recebem um aviso quando voltam ao que já foi visto.
 * Pura (sem Android): testável na JVM.
 */
object ExplorationLog {
    @Serializable data class Finding(val kind: String, val text: String, val at: Long = 0)
    @Serializable data class Site(
        val domain: String,
        val urls: List<String> = emptyList(),
        /** Visitas por URL normalizada (mesma ordem de [urls]). */
        val urlVisits: List<Int> = emptyList(),
        val visits: Int = 0,
        val findings: List<Finding> = emptyList(),
        val lastAt: Long = 0,
    )
    @Serializable data class Search(val query: String, val count: Int = 1, val top: List<String> = emptyList(), val at: Long = 0)
    @Serializable data class State(val sites: List<Site> = emptyList(), val searches: List<Search> = emptyList())

    /** Resultado de observar uma chamada: aviso para anexar à saída e se trouxe informação nova. */
    data class Observation(val notice: String?, val newInfo: Boolean, val domain: String?)

    const val MAX_SITES = 30
    const val MAX_URLS = 12
    const val MAX_FINDINGS = 14
    const val MAX_SEARCHES = 20
    const val PROMPT_CHARS = 1_800

    /** Ferramentas cuja chamada conta como exploração. */
    val TOOLS = setOf("browser_navigate", "web_fetch", "web_search", "webapi_probe", "webapi_test", "browser_js", "browser_read", "browser_network", "webapi_inspect")

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val states = ConcurrentHashMap<String, State>()
    @Volatile var dirResolver: ((String) -> File)? = null

    private fun file(sessionId: String): File? = runCatching { dirResolver?.invoke(sessionId)?.let { File(it, ".fluwy/exploration.json") } }.getOrNull()

    fun state(sessionId: String): State = states.getOrPut(sessionId) {
        runCatching { file(sessionId)?.takeIf { it.isFile }?.readText()?.let { json.decodeFromString(State.serializer(), it) } }.getOrNull() ?: State()
    }

    private fun save(sessionId: String, s: State) {
        states[sessionId] = s
        runCatching { file(sessionId)?.let { f -> f.parentFile?.mkdirs(); f.writeText(json.encodeToString(State.serializer(), s)) } }
    }

    fun clear(sessionId: String) { states.remove(sessionId); runCatching { file(sessionId)?.delete() } }

    fun domainOf(url: String): String? = runCatching {
        val clean = url.trim().replace(Regex("\\$\\{[^}]*\\}"), "x").replace(Regex("\\{\\{[^}]*\\}\\}"), "x")
        URI(clean).host?.let { BrowserVisitLog.hostKey(it) }
    }.getOrNull()

    fun normQuery(q: String) = q.lowercase().replace(Regex("\\s+"), " ").trim()

    /** Achado novo dedupado por texto; devolve o site atualizado e se algo foi acrescentado. */
    private fun addFinding(site: Site, f: Finding): Pair<Site, Boolean> {
        val key = f.text.lowercase().take(120)
        if (site.findings.any { it.kind == f.kind && it.text.lowercase().take(120) == key }) return site to false
        return site.copy(findings = (site.findings + f).takeLast(MAX_FINDINGS)) to true
    }

    private fun touch(s: State, domain: String, now: Long, block: (Site) -> Pair<Site, Boolean>): Pair<State, Boolean> {
        val cur = s.sites.firstOrNull { it.domain == domain } ?: Site(domain)
        val (next, changed) = block(cur)
        val sites = (s.sites.filterNot { it.domain == domain } + next.copy(lastAt = now)).sortedBy { it.lastAt }.takeLast(MAX_SITES)
        return s.copy(sites = sites) to changed
    }

    /** O que já se sabe de um site, em poucas linhas (para avisos). */
    fun known(site: Site, max: Int = 6): String = buildString {
        if (site.urls.isNotEmpty()) append("URLs vistas: ").append(site.urls.takeLast(4).joinToString(", ") { it.take(100) }).append('\n')
        site.findings.takeLast(max).forEach { append("- [").append(it.kind).append("] ").append(it.text.take(180)).append('\n') }
    }.trimEnd()

    /** Aviso de revisita, calculado ANTES de registrar a chamada atual. */
    fun revisitNotice(sessionId: String, tool: String, url: String?, query: String?): String? {
        val s = state(sessionId)
        if (query != null) {
            val q = normQuery(query)
            val prev = s.searches.firstOrNull { it.query == q } ?: return null
            return dev.fluwy.app.prompts.Prompts.render("explore.search_seen", mapOf(
                "query" to query.take(120), "count" to prev.count,
                "top" to prev.top.joinToString("\n") { "- $it" }.ifBlank { "(sem resultados registrados)" }))
        }
        val d = url?.let(::domainOf) ?: return null
        val site = s.sites.firstOrNull { it.domain == d } ?: return null
        val norm = BrowserVisitLog.normalize(url)
        val idx = site.urls.indexOf(norm)
        return when {
            idx >= 0 && tool != "browser_js" && tool != "browser_read" && tool != "browser_network" -> dev.fluwy.app.prompts.Prompts.render("explore.url_seen", mapOf(
                "url" to url.take(160), "count" to site.urlVisits.getOrElse(idx) { 1 }, "domain" to d, "known" to known(site)))
            site.findings.isNotEmpty() && (idx < 0 || tool == "browser_js") && site.visits >= 2 -> dev.fluwy.app.prompts.Prompts.render("explore.domain_seen", mapOf(
                "domain" to d, "visits" to site.visits, "known" to known(site, 4)))
            else -> null
        }
    }

    /**
     * Observa uma chamada de exploração já executada: avisa se era revisita e registra o que ela trouxe.
     * @param currentUrl URL da aba ativa (para browser_js/browser_read, que não têm URL nos argumentos).
     */
    fun observe(sessionId: String, tool: String, args: Map<String, String>, output: String, currentUrl: String? = null, now: Long = System.currentTimeMillis()): Observation {
        if (tool !in TOOLS) return Observation(null, true, null)
        val query = if (tool == "web_search") args["query"]?.takeIf { it.isNotBlank() } else null
        val url = when (tool) {
            "web_search" -> null
            "webapi_test", "webapi_inspect" -> args["url_template"]?.takeIf { it.isNotBlank() } ?: currentUrl
            "browser_js", "browser_read", "browser_network" -> currentUrl
            else -> args["url"]
        }?.takeIf { it.isNotBlank() }
        val notice = revisitNotice(sessionId, tool, url, query)
        var s = state(sessionId)
        var newInfo = false
        if (query != null) {
            val q = normQuery(query)
            val prev = s.searches.firstOrNull { it.query == q }
            val top = ExplorationExtract.searchTop(output)
            newInfo = prev == null || (top.isNotEmpty() && top.any { it !in prev.top })
            val next = Search(q, (prev?.count ?: 0) + 1, top.ifEmpty { prev?.top.orEmpty() }, now)
            s = s.copy(searches = (s.searches.filterNot { it.query == q } + next).takeLast(MAX_SEARCHES))
            save(sessionId, s)
            return Observation(notice, newInfo, null)
        }
        val domain = url?.let(::domainOf) ?: return Observation(notice, true, null)
        val findings = ExplorationExtract.findings(tool, args, output, now)
        val (next, changed) = touch(s, domain, now) { site0 ->
            var site = site0.copy(visits = site0.visits + 1)
            var added = false
            if (tool in setOf("browser_navigate", "web_fetch", "webapi_probe")) {
                val norm = BrowserVisitLog.normalize(url)
                val i = site.urls.indexOf(norm)
                if (i >= 0) {
                    site = site.copy(urlVisits = site.urlVisits.toMutableList().also { v -> while (v.size < site.urls.size) v += 1; v[i] = v[i] + 1 })
                } else {
                    added = true
                    val urls = site.urls + norm; val visits = site.urlVisits + 1
                    site = site.copy(urls = urls.takeLast(MAX_URLS), urlVisits = visits.takeLast(MAX_URLS))
                }
            }
            for (f in findings) { val (n, a) = addFinding(site, f); site = n; added = added || a }
            site to added
        }
        save(sessionId, next)
        newInfo = changed
        return Observation(notice, newInfo, domain)
    }

    /** Conclusão anotada pelo agente (exploration_note). */
    fun note(sessionId: String, target: String, text: String, now: Long = System.currentTimeMillis()): String {
        val t = text.trim().take(300)
        if (t.isBlank()) return "ERRO: informe text com a conclusão (1–2 frases)."
        val domain = domainOf(target) ?: domainOf("https://" + target.trim().removePrefix("https://").removePrefix("http://")) ?: "geral"
        val (next, _) = touch(state(sessionId), domain, now) { addFinding(it, Finding("conclusão", t, now)) }
        save(sessionId, next)
        return "OK: anotado em $domain. Isso fica no <exploration_log> mesmo depois da compactação."
    }

    /** Bloco para o system prompt (vazio se nada foi explorado). Mais recentes primeiro, com teto de tamanho. */
    fun promptBlock(sessionId: String, maxChars: Int = PROMPT_CHARS): String {
        val s = state(sessionId)
        if (s.sites.isEmpty() && s.searches.isEmpty()) return ""
        val lines = ArrayList<String>()
        s.sites.sortedByDescending { it.lastAt }.forEach { site ->
            lines += "- ${site.domain} (${site.visits} visita(s); ${site.urls.size} URL(s))" +
                site.findings.takeLast(4).joinToString("") { "\n  · [${it.kind}] ${it.text.take(140)}" }
        }
        s.searches.sortedByDescending { it.at }.take(6).forEach { q ->
            lines += "- busca \"${q.query.take(80)}\" (${q.count}×)" + (q.top.take(2).joinToString("") { "\n  · ${it.take(120)}" })
        }
        val body = StringBuilder()
        for (l in lines) { if (body.length + l.length + 1 > maxChars) { body.append("- …(mais itens omitidos)"); break }; body.append(l).append('\n') }
        return dev.fluwy.app.prompts.Prompts.render("explore.block") + "\n" +
            PromptContextPolicy.untrustedBlock("exploration_log", body.toString().trimEnd(), maxChars + 200)
    }
}
