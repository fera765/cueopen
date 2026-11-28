package dev.fluwy.app.ui.code

/**
 * Realce eficiente em arquivos grandes: a tokenização completa roda fora da thread de UI com debounce; enquanto ela não
 * chega, [reuse] reaproveita os trechos da última versão — os antes da edição ficam como estão, os depois são deslocados
 * pelo tamanho da mudança e os que cruzam a região editada são descartados. Sem Android: testável na JVM.
 */
object IncrementalHighlight {
    /** Acima disto, nem em segundo plano (memória/tempo de layout). */
    const val MAX_CHARS = 1_000_000
    /** Até aqui tokeniza sem esperar; acima, espera o usuário parar de digitar. */
    const val SYNC_LIMIT = 20_000

    fun debounceMs(length: Int): Long = when {
        length <= SYNC_LIMIT -> 0L
        length <= 200_000 -> 150L
        else -> 400L
    }

    fun reuse(oldText: String, tokens: List<SyntaxHighlighter.Token>, newText: String): List<SyntaxHighlighter.Token> {
        if (oldText == newText) return tokens
        val max = minOf(oldText.length, newText.length)
        var pre = 0
        while (pre < max && oldText[pre] == newText[pre]) pre++
        var suf = 0
        while (suf < max - pre && oldText[oldText.length - 1 - suf] == newText[newText.length - 1 - suf]) suf++
        val oldChangeEnd = oldText.length - suf
        val delta = newText.length - oldText.length
        return tokens.mapNotNull { t ->
            when {
                t.end <= pre -> t
                t.start >= oldChangeEnd -> t.copy(start = t.start + delta, end = t.end + delta)
                else -> null
            }
        }.filter { it.start >= 0 && it.end <= newText.length && it.end > it.start }
    }
}
