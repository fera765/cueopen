package dev.fluwy.app.evolution

/** Diff unificado de linhas (LCS) para o histórico da camada evolutiva. Pequeno e sem dependências. */
object UnifiedDiff {
    private const val MAX_CELLS = 4_000_000L

    fun diff(path: String, before: String?, after: String?, context: Int = 2): String {
        val a = before?.lines().orEmpty().let { if (before.isNullOrEmpty()) emptyList() else it }
        val b = after?.lines().orEmpty().let { if (after.isNullOrEmpty()) emptyList() else it }
        val ops = ops(a, b)
        val sb = StringBuilder("--- a/$path\n+++ b/$path\n")
        if (ops.none { it.first != ' ' }) return sb.toString()
        // Agrupa em hunks com contexto.
        val changed = ops.indices.filter { ops[it].first != ' ' }
        var i = 0
        while (i < changed.size) {
            val start = (changed[i] - context).coerceAtLeast(0)
            var end = (changed[i] + context).coerceAtMost(ops.size - 1)
            var j = i + 1
            while (j < changed.size && changed[j] - context <= end + 1) { end = (changed[j] + context).coerceAtMost(ops.size - 1); j++ }
            var aLine = 1; var bLine = 1
            for (k in 0 until start) { if (ops[k].first != '+') aLine++; if (ops[k].first != '-') bLine++ }
            val slice = ops.subList(start, end + 1)
            val aCount = slice.count { it.first != '+' }; val bCount = slice.count { it.first != '-' }
            sb.append("@@ -").append(if (aCount == 0) aLine - 1 else aLine).append(',').append(aCount)
                .append(" +").append(if (bCount == 0) bLine - 1 else bLine).append(',').append(bCount).append(" @@\n")
            slice.forEach { sb.append(it.first).append(it.second).append('\n') }
            i = j
        }
        return sb.toString()
    }

    /** Lista de (op, linha): ' ' igual, '-' removida, '+' adicionada. */
    fun ops(a: List<String>, b: List<String>): List<Pair<Char, String>> {
        if (a.size.toLong() * b.size > MAX_CELLS) return a.map { '-' to it } + b.map { '+' to it }
        val n = a.size; val m = b.size
        val dp = Array(n + 1) { IntArray(m + 1) }
        for (x in n - 1 downTo 0) for (y in m - 1 downTo 0)
            dp[x][y] = if (a[x] == b[y]) dp[x + 1][y + 1] + 1 else maxOf(dp[x + 1][y], dp[x][y + 1])
        val out = ArrayList<Pair<Char, String>>()
        var x = 0; var y = 0
        while (x < n && y < m) when {
            a[x] == b[y] -> { out += ' ' to a[x]; x++; y++ }
            dp[x + 1][y] >= dp[x][y + 1] -> { out += '-' to a[x]; x++ }
            else -> { out += '+' to b[y]; y++ }
        }
        while (x < n) out += '-' to a[x++]
        while (y < m) out += '+' to b[y++]
        return out
    }
}
