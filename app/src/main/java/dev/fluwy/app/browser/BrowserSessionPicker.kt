package dev.fluwy.app.browser

/**
 * Escolha de um browser JÁ ABERTO de outro chat/seção (browser_sessions + parâmetro `session`). Nunca cria
 * WebView novo para outro chat: só os que a frota já mantém vivos entram na lista. Puro, testável na JVM.
 */
object BrowserSessionPicker {
    data class Entry(val sessionId: String, val chatTitle: String, val url: String, val pageTitle: String)

    fun list(entries: List<Entry>, current: String): String =
        if (entries.isEmpty()) "Nenhum browser aberto."
        else entries.sortedBy { it.sessionId != current }.joinToString("\n") { e ->
            "- session=${e.sessionId}" + (if (e.sessionId == current) " (este chat)" else "") +
                " · chat: ${e.chatTitle.take(60)} · página: ${e.pageTitle.take(60).ifBlank { "-" }} · ${e.url.take(120).ifBlank { "vazio" }}"
        }

    /** Id exato, ou trecho único do título do chat (sem diferenciar caixa). null = não achou ou ambíguo. */
    fun resolve(query: String, entries: List<Entry>): Entry? {
        val q = query.trim()
        if (q.isEmpty()) return null
        entries.firstOrNull { it.sessionId == q }?.let { return it }
        val hits = entries.filter { it.chatTitle.contains(q, ignoreCase = true) }
        return hits.singleOrNull()
    }

    private val CURRENT = Regex("^(tab-?\\d+|tab|aba(-?\\d+)?|current|atual|este|this|self|default|padr[aã]o)$", RegexOption.IGNORE_CASE)

    /**
     * Como [resolve], mas valores que claramente se referem ao browser desta conversa (id de aba como "tab-1",
     * "atual", prefixo do próprio id de sessão) ou que não acham nada caem no browser da sessão atual, se ele existe.
     */
    fun resolveOrCurrent(query: String, entries: List<Entry>, current: String): String? {
        val q = query.trim()
        resolve(q, entries)?.let { return it.sessionId }
        val mine = entries.any { it.sessionId == current }
        if (CURRENT.matches(q) || current.startsWith(q) || (q.length >= 6 && current.startsWith(q.take(8)))) return current
        return if (mine && entries.none { it.sessionId.startsWith(q) || it.chatTitle.contains(q, ignoreCase = true) }) current else null
    }
}
