package dev.fluwy.app.evolution

/**
 * Merge de 3 vias por linhas (estilo diff3), usado para reverter uma mudança ANTIGA sem desfazer as posteriores:
 * base = conteúdo logo depois da mudança antiga, a = conteúdo atual, b = conteúdo de antes da mudança antiga.
 * Devolve null quando as edições se sobrepõem (conflito): a reversão é bloqueada com mensagem. Puro (JVM).
 */
object ThreeWayMerge {
    private data class Hunk(val start: Int, val end: Int, val lines: List<String>)

    private fun split(s: String?): List<String> = if (s.isNullOrEmpty()) emptyList() else s.lines()

    private fun hunks(base: List<String>, x: List<String>): List<Hunk> {
        val out = ArrayList<Hunk>()
        var i = 0; var start = -1; val add = ArrayList<String>()
        fun flush() { if (start >= 0) { out += Hunk(start, i, add.toList()); start = -1; add.clear() } }
        for ((op, line) in UnifiedDiff.ops(base, x)) when (op) {
            ' ' -> { flush(); i++ }
            '-' -> { if (start < 0) start = i; i++ }
            else -> { if (start < 0) start = i; add += line }
        }
        flush()
        return out
    }

    private fun overlaps(a: Hunk, b: Hunk): Boolean {
        if (a == b) return false
        if (a.start == b.start) return true
        if (maxOf(a.start, b.start) < minOf(a.end, b.end)) return true
        if (a.start == a.end && a.start > b.start && a.start < b.end) return true
        if (b.start == b.end && b.start > a.start && b.start < a.end) return true
        return false
    }

    /** null = conflito. Conteúdo vazio vira null (módulo removido). */
    fun merge(base: String?, a: String?, b: String?): Result {
        if (a == base) return Result(true, b)
        if (b == base) return Result(true, a)
        val bl = split(base)
        val ha = hunks(bl, split(a)); val hb = hunks(bl, split(b))
        if (ha.any { x -> hb.any { y -> overlaps(x, y) } }) return Result(false, null)
        val all = (ha + hb).distinct().sortedBy { it.start }
        val out = ArrayList<String>(); var i = 0
        for (h in all) { while (i < h.start) out += bl[i++]; out += h.lines; i = maxOf(i, h.end) }
        while (i < bl.size) out += bl[i++]
        return Result(true, if (out.isEmpty()) null else out.joinToString("\n"))
    }

    data class Result(val ok: Boolean, val content: String?)
}
