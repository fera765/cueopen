package dev.fluwy.app.agent

import dev.fluwy.app.prompts.Prompts

/** Erros de ferramenta acionáveis: dizem ao modelo o que fazer em vez de só "falhou". */
object ToolErrorHints {
    /** Nomes parecidos (prefixo comum ou distância de edição pequena), mais próximos primeiro. */
    fun similar(name: String, known: Collection<String>, max: Int = 3): List<String> {
        val n = name.lowercase()
        return known.map { it to dist(n, it.lowercase()) }
            .filter { (k, d) -> d <= maxOf(2, n.length / 3) || k.lowercase().startsWith(n.take(5)) && n.length >= 5 }
            .sortedBy { it.second }.take(max).map { it.first }
    }

    fun unknownTool(name: String, known: Collection<String>): String {
        val s = similar(name, known)
        val hint = if (s.isNotEmpty()) Prompts.render("tool.unknown_hint_similar", mapOf("suggestions" to s.joinToString(", ")))
            else Prompts.render("tool.unknown_hint_load")
        return Prompts.render("tool.unknown", mapOf("name" to name, "hint" to hint))
    }

    internal fun dist(a: String, b: String): Int {
        val d = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = d[0]; d[0] = i
            for (j in 1..b.length) { val t = d[j]; d[j] = minOf(d[j] + 1, d[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1); prev = t }
        }
        return d[b.length]
    }
}
