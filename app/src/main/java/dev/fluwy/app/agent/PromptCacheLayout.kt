package dev.fluwy.app.agent

/**
 * Prompt de sistema amigável ao cache de prefixo dos provedores: as seções que mudam a cada turno (memória recuperada,
 * conversas/knowledge relevantes ao pedido, resumo e notas da tarefa) vão para o FIM, em ordem fixa, e a parte estável
 * (identidade, regras, ferramentas, skills em ordem alfabética) fica no começo, byte a byte igual entre turnos.
 */
object PromptCacheLayout {
    /** Cabeçalhos das seções voláteis, na ordem em que ficam no fim. */
    val VOLATILE = listOf(
        "## Knowledge do usuário", "## Conversas anteriores relacionadas", "## Memória recuperada", "## Lições do feedback",
        "## Resumo da sessão", "## Anotações da tarefa",
    )

    fun stabilize(system: String): String {
        val parts = split(system)
        if (parts.size < 2) return system
        val (vol, fixed) = parts.partition { p -> VOLATILE.any { p.startsWith(it) } }
        if (vol.isEmpty()) return system
        val ordered = vol.sortedBy { p -> VOLATILE.indexOfFirst { p.startsWith(it) } }
        val joined = (fixed + ordered).joinToString("") { it.trimEnd('\n') + "\n" }
        return if (system.endsWith("\n")) joined else joined.removeSuffix("\n")
    }

    /** Divide em blocos que começam em "## " (o primeiro bloco é o cabeçalho sem título). */
    private fun split(s: String): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        s.lineSequence().forEach { line ->
            if (line.startsWith("## ") && cur.isNotEmpty()) { out += cur.toString(); cur.clear() }
            cur.append(line).append('\n')
        }
        if (cur.isNotEmpty()) out += cur.toString()
        return out
    }

    /** Tamanho do prefixo comum (caracteres) — base do cálculo de acerto de cache. */
    fun sharedPrefix(a: String, b: String): Int {
        val n = minOf(a.length, b.length)
        var i = 0
        while (i < n && a[i] == b[i]) i++
        return i
    }
}
