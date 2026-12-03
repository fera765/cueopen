package dev.fluwy.app.agent.learning

import java.text.Normalizer

/** Lição estruturada de uma tarefa. [hits] = quantas vezes reapareceu; [score] = saldo de 👍/👎 das tarefas em que foi usada. */
data class TaskLesson(val type: String, val worked: String, val failed: String, val fix: String, val hits: Int = 1, val score: Int = 0) {
    val weight get() = hits + 2 * score
}

/**
 * Livro de lições (puro): deduplica por semelhança, pontua por recorrência/feedback, limita por tipo e escolhe
 * no máximo [INJECT] lições compactas para o início de uma tarefa parecida. Persistido em /memories/lições/<tipo>.md.
 */
object LessonBook {
    const val MAX_PER_TYPE = 12
    const val INJECT = 3
    const val DIR = "/memories/lições"
    private val LINE = Regex("^- \\[n=(\\d+) s=([+-]?\\d+)\\] (.*)$")

    fun path(type: String) = "$DIR/$type.md"

    private fun norm(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
    fun words(s: String): Set<String> = norm(s).split(Regex("[^a-z0-9_]+")).filter { it.length >= 4 }.toSet()

    private fun sig(l: TaskLesson) = words(l.failed + " " + l.fix)

    fun similar(a: TaskLesson, b: TaskLesson): Boolean {
        val x = sig(a); val y = sig(b)
        if (x.isEmpty() || y.isEmpty()) return norm(a.fix) == norm(b.fix)
        return x.intersect(y).size.toDouble() / x.union(y).size >= 0.5
    }

    /** Junta [new] às lições do tipo: igual/semelhante soma recorrência; o total fica em [MAX_PER_TYPE] (as de menor peso saem). */
    fun merge(list: List<TaskLesson>, new: TaskLesson): List<TaskLesson> {
        val i = list.indexOfFirst { similar(it, new) }
        val out = if (i >= 0) list.toMutableList().also { it[i] = it[i].copy(hits = it[i].hits + 1) } else list + new
        return out.sortedByDescending { it.weight }.take(MAX_PER_TYPE)
    }

    /** 👍/👎 numa tarefa ajusta as lições usadas nela; lição com saldo ≤ −2 é descartada. */
    fun feedback(list: List<TaskLesson>, used: Collection<TaskLesson>, delta: Int): List<TaskLesson> =
        list.map { l -> if (used.any { similar(it, l) }) l.copy(score = l.score + delta) else l }.filter { it.score > -2 }

    /** Até [n] lições mais relevantes para o pedido (palavras em comum + peso). */
    fun select(list: List<TaskLesson>, request: String, n: Int = INJECT): List<TaskLesson> {
        val q = words(request)
        return list.filter { it.weight > 0 }
            .sortedByDescending { l -> words(l.failed + " " + l.fix + " " + l.worked).intersect(q).size * 2 + l.weight }
            .take(n)
    }

    fun compact(l: TaskLesson): String = buildString {
        append("- ")
        if (l.failed.isNotBlank()) append("evite: ").append(l.failed.take(90)).append("; ")
        append("faça: ").append(l.fix.take(110))
    }

    fun serialize(type: String, list: List<TaskLesson>): String = "# Lições aprendidas · $type\n" + list.joinToString("\n") {
        "- [n=${it.hits} s=${it.score}] ${field(it.worked)} | ${field(it.failed)} | ${field(it.fix)}"
    }

    private fun field(s: String) = s.replace('|', '/').replace(Regex("\\s+"), " ").trim()

    fun parse(type: String, text: String): List<TaskLesson> = text.lines().mapNotNull { line ->
        val m = LINE.find(line.trim()) ?: return@mapNotNull null
        val parts = m.groupValues[3].split(" | ")
        if (parts.size < 3) return@mapNotNull null
        TaskLesson(type, parts[0].trim(), parts[1].trim(), parts[2].trim(), m.groupValues[1].toInt(), m.groupValues[2].toInt())
    }
}
