package dev.fluwy.app.agent.memfiles

import dev.fluwy.app.agent.MemoryCurator
import java.time.LocalDate

/**
 * Curadoria dos arquivos de /memories (junto do [MemoryCurator] dos fatos): apaga arquivos vencidos (`expira: AAAA-MM-DD`
 * no cabeçalho, ou sem uso há [ttlDays]), remove linhas repetidas/quase iguais (mesma similaridade do curador de fatos),
 * corta arquivos grandes (mantém o título e as linhas mais novas, que ficam no fim) e limpa dados sensíveis.
 */
object MemoryFilesCurator {
    data class Report(val expired: Int = 0, val deduped: Int = 0, val trimmed: Int = 0, val scrubbed: Int = 0) {
        fun changed() = expired + deduped + trimmed + scrubbed > 0
    }

    private val EXPIRES = Regex("(?im)^(expira|expires)\\s*:\\s*(\\d{4}-\\d{2}-\\d{2})\\s*$")

    fun curate(mf: MemoryFiles, today: LocalDate = LocalDate.now(), now: Long = System.currentTimeMillis(), ttlDays: Long = 365): Report {
        var r = Report()
        for (f in mf.files()) {
            val text = f.readText()
            val exp = EXPIRES.find(text)?.groupValues?.get(2)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            if ((exp != null && exp.isBefore(today)) || now - f.lastModified() > ttlDays * 86_400_000L) { f.delete(); r = r.copy(expired = r.expired + 1); continue }
            var out = text
            val scrubbed = SensitiveText.scrub(out)
            if (scrubbed != out && SensitiveText.blockReason(out) != null) { out = scrubbed; r = r.copy(scrubbed = r.scrubbed + 1) }
            val (deduped, n) = dedupe(out)
            if (n > 0) { out = deduped; r = r.copy(deduped = r.deduped + n) }
            if (out.length > MemoryFiles.MAX_FILE) { out = trim(out); r = r.copy(trimmed = r.trimmed + 1) }
            if (out != text) f.writeText(out)
        }
        return r
    }

    /** Remove linhas de conteúdo repetidas ou quase iguais (mantém a mais recente = a de baixo). */
    fun dedupe(text: String): Pair<String, Int> {
        val lines = text.lines()
        val keep = BooleanArray(lines.size) { true }
        var removed = 0
        for (i in lines.indices.reversed()) {
            val a = content(lines[i]) ?: continue
            for (j in (i + 1) until lines.size) {
                if (!keep[j]) continue
                val b = content(lines[j]) ?: continue
                if (a == b || (a.length > 20 && !vote(a) && !vote(b) && MemoryCurator.similarity(a, b) >= MemoryCurator.DUP_THRESHOLD)) { keep[i] = false; removed++; break }
            }
        }
        return lines.filterIndexed { i, _ -> keep[i] }.joinToString("\n") to removed
    }

    /** Linhas de voto (👍/👎) só caem se forem idênticas: cada uma é um sinal. */
    private fun vote(s: String) = s.startsWith("👍") || s.startsWith("👎")

    private fun content(l: String): String? = l.trim().removePrefix("-").removePrefix("*").trim().takeIf { it.length >= 6 && !it.startsWith("#") && !it.startsWith("---") && !EXPIRES.matches(l.trim()) }

    private fun trim(text: String): String {
        val lines = text.lines()
        val head = lines.takeWhile { it.startsWith("#") || it.startsWith("---") || EXPIRES.matches(it.trim()) || it.isBlank() }
        val body = lines.drop(head.size)
        val budget = MemoryFiles.MAX_FILE - head.sumOf { it.length + 1 } - 1
        val tail = ArrayDeque<String>(); var used = 0
        for (l in body.reversed()) { if (used + l.length + 1 > budget) break; tail.addFirst(l); used += l.length + 1 }
        return (head + tail).joinToString("\n")
    }
}
