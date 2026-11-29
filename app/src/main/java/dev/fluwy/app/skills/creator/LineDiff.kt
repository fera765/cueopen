package dev.fluwy.app.skills.creator

/** Resumo de mudanças entre duas versões de uma skill (arquivos e linhas), para mostrar no chat. Puro. */
object LineDiff {
    data class FileChange(val path: String, val kind: String, val added: Int, val removed: Int)

    fun changes(old: Map<String, String>, new: Map<String, String>): List<FileChange> =
        (old.keys + new.keys).toSortedSet().mapNotNull { p ->
            val a = old[p]; val b = new[p]
            when {
                a == null && b != null -> FileChange(p, "novo", b.lines().size, 0)
                a != null && b == null -> FileChange(p, "apagado", 0, a.lines().size)
                a != null && b != null && a != b -> { val (add, rem) = counts(a.lines(), b.lines()); FileChange(p, "alterado", add, rem) }
                else -> null
            }
        }

    /** Linhas com "+"/"-" (só as mudadas), no máximo [maxLines]. */
    fun unified(old: String, new: String, maxLines: Int = 40): String {
        val ops = ops(old.lines(), new.lines()).filter { it.first != ' ' }
        val out = ops.take(maxLines).joinToString("\n") { "${it.first} ${it.second.take(160)}" }
        return if (ops.size > maxLines) "$out\n… (+${ops.size - maxLines} linhas)" else out
    }

    /** Markdown: lista de arquivos + diff do SKILL.md. */
    fun markdown(old: Map<String, String>, new: Map<String, String>): String {
        val ch = changes(old, new).filter { !it.path.startsWith("evals/") }
        if (ch.isEmpty()) return "Nenhum arquivo da skill mudou."
        val list = ch.joinToString("\n") { "- `${it.path}` (${it.kind}, +${it.added} −${it.removed})" }
        val md = if (old["SKILL.md"] != null && new["SKILL.md"] != null && old["SKILL.md"] != new["SKILL.md"])
            "\n\n```diff\n" + unified(old.getValue("SKILL.md"), new.getValue("SKILL.md")) + "\n```" else ""
        return list + md
    }

    private fun counts(a: List<String>, b: List<String>): Pair<Int, Int> {
        val o = ops(a, b)
        return o.count { it.first == '+' } to o.count { it.first == '-' }
    }

    /** LCS por linhas (arquivos grandes caem para "tudo removido/tudo novo"). */
    private fun ops(a: List<String>, b: List<String>): List<Pair<Char, String>> {
        if (a.size.toLong() * b.size > 4_000_000L) return a.map { '-' to it } + b.map { '+' to it }
        val dp = Array(a.size + 1) { IntArray(b.size + 1) }
        for (i in a.indices.reversed()) for (j in b.indices.reversed())
            dp[i][j] = if (a[i] == b[j]) dp[i + 1][j + 1] + 1 else maxOf(dp[i + 1][j], dp[i][j + 1])
        val out = mutableListOf<Pair<Char, String>>()
        var i = 0; var j = 0
        while (i < a.size && j < b.size) when {
            a[i] == b[j] -> { out += ' ' to a[i]; i++; j++ }
            dp[i + 1][j] >= dp[i][j + 1] -> { out += '-' to a[i]; i++ }
            else -> { out += '+' to b[j]; j++ }
        }
        while (i < a.size) out += '-' to a[i++]
        while (j < b.size) out += '+' to b[j++]
        return out
    }
}
