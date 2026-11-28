package dev.fluwy.app.ui.code

/**
 * Números de linha com quebra suave: cada linha LÓGICA (separada por '\n') recebe o número só na primeira linha
 * VISUAL que ocupa; as continuações ficam em branco. Puro (o mapeamento offset → linha visual vem do layout do texto).
 */
object LineGutter {
    /** Offset onde começa cada linha lógica (a primeira é sempre 0). */
    fun logicalLineStarts(text: String): IntArray {
        val out = ArrayList<Int>(64).apply { add(0) }
        text.forEachIndexed { i, ch -> if (ch == '\n') out.add(i + 1) }
        return out.toIntArray()
    }

    /**
     * Rótulos por linha visual. [visualLineOf] diz em qual linha visual cai um offset; [visualLineCount] é o total
     * de linhas visuais do layout. Com a quebra desligada, cada linha lógica é uma visual (1, 2, 3…).
     */
    fun labels(text: String, visualLineCount: Int, visualLineOf: (Int) -> Int): List<String> {
        val starts = logicalLineStarts(text)
        val total = visualLineCount.coerceAtLeast(starts.size)
        val out = MutableList(total) { "" }
        starts.forEachIndexed { n, off -> visualLineOf(off).coerceIn(0, total - 1).let { v -> if (out[v].isEmpty()) out[v] = (n + 1).toString() } }
        return out
    }

    /** Linha lógica (1-based) que contém o offset — usado para mostrar "linha X" no editor. */
    fun logicalLineAt(text: String, offset: Int): Int {
        val starts = logicalLineStarts(text)
        val o = offset.coerceIn(0, text.length)
        var lo = 0; var hi = starts.size - 1
        while (lo < hi) { val mid = (lo + hi + 1) / 2; if (starts[mid] <= o) lo = mid else hi = mid - 1 }
        return lo + 1
    }

    /** Quebra simulada por largura fixa em colunas (fonte monoespaçada): referência para testes e estimativas. */
    fun wrapByColumns(text: String, columns: Int): Pair<Int, (Int) -> Int> {
        val cols = columns.coerceAtLeast(1)
        val starts = logicalLineStarts(text)
        val firstVisual = IntArray(starts.size)
        var acc = 0
        starts.forEachIndexed { n, s ->
            firstVisual[n] = acc
            val end = if (n + 1 < starts.size) starts[n + 1] - 1 else text.length
            acc += maxOf(1, (end - s + cols - 1) / cols)
        }
        val map: (Int) -> Int = { off ->
            val line = logicalLineAt(text, off) - 1
            firstVisual[line] + (off - starts[line]) / cols
        }
        return acc to map
    }
}
