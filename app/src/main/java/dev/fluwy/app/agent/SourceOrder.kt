package dev.fluwy.app.agent

/**
 * Ordem de fontes do agente geral (pura, testada na JVM): Web APIs do Hub → conectores → web/browser.
 * Monta as linhas de <fontes_sugeridas> e decide o nudge (aviso, nunca bloqueio) quando o agente vai à web com
 * uma API do Hub relevante ainda não tentada no turno.
 */
object SourceOrder {
    /** Fonte sugerida: nome, o que faz e como chamar. */
    data class Src(val name: String, val what: String, val how: String) {
        fun line() = "- $name: ${what.replace(Regex("\\s+"), " ").trim().take(160)} → $how"
    }

    val WEB_TOOLS = setOf("web_search", "web_fetch", "browser_navigate")

    /** Conectores cujas palavras-chave aparecem no pedido (≥ 1 palavra de 4+ letras em comum), mais aderentes primeiro. */
    fun relevantConnectors(query: String, conns: List<Pair<Src, Set<String>>>, max: Int = 4): List<Src> {
        val words = ToolContextPlanner.norm(query).split(Regex("[^a-z0-9]+")).filter { it.length >= 4 }.toSet()
        if (words.isEmpty()) return emptyList()
        return conns.map { (s, kw) -> s to words.count { w -> kw.any { k -> k == w || (k.length >= 5 && w.length >= 5 && (k.startsWith(w.take(5)) || w.startsWith(k.take(5)))) } } }
            .filter { it.second >= 1 }.sortedByDescending { it.second }.take(max).map { it.first }
    }

    /** Estado do turno: APIs relevantes (não sensíveis), as já tentadas e se o aviso já saiu. */
    data class Turn(val key: Int, val relevant: List<String>, val tried: Set<String> = emptySet(), val nudged: Boolean = false)

    /** Novo pedido do usuário (chave diferente) zera o turno; mesmo pedido preserva tentativas e o aviso. */
    fun nextTurn(prev: Turn?, key: Int, relevant: List<String>): Turn =
        if (prev != null && prev.key == key) prev.copy(relevant = relevant) else Turn(key, relevant)

    fun recordCall(t: Turn, tool: String, api: String?): Turn = if (tool == "webapi_call" && !api.isNullOrBlank()) t.copy(tried = t.tried + api.trim()) else t

    /** APIs a sugerir no aviso (null = sem aviso): ferramenta web, API relevante não tentada e aviso ainda não dado no turno. */
    fun nudge(t: Turn, tool: String): List<String>? {
        if (tool !in WEB_TOOLS || t.nudged) return null
        val untried = t.relevant.filter { it !in t.tried }
        return untried.takeIf { it.isNotEmpty() }
    }
}
