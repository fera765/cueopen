package dev.fluwy.app.evolution

import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * Amadurecimento do agente, como o desenvolvimento de uma criança: experiência acumulada, taxa de acerto,
 * queda dos erros ao longo do tempo e correções aprendidas. Tudo medido nas tarefas reais; nada inventado.
 */
object Maturity {
    enum class Stage(val label: String, val emoji: String, val hint: String) {
        NEWBORN("Recém-nascido", "🥚", "Acabou de começar: ainda observando como você trabalha."),
        BABY("Bebê", "🍼", "Já reconhece erros repetidos e começa a guardar o que funcionou."),
        CHILD("Criança", "🧒", "Usa as correções aprendidas e erra menos nas tarefas comuns."),
        TEEN("Adolescente", "🧑", "Experiente: escolhe melhor as ferramentas e se recupera sozinho."),
        ADULT("Adulto", "🧠", "Maduro: alta taxa de acerto e poucos erros repetidos."),
    }

    data class Report(
        val stage: Stage,
        /** 0–100. */
        val score: Int,
        val tasks: Int,
        val recentSuccess: Double,
        val earlySuccess: Double,
        val learned: Int,
        val recallWins: Int,
        /** Taxa de erro (falhas de ferramenta por tarefa) por janela, da mais antiga para a mais recente. */
        val errorCurve: List<Double>,
        /** "O que o agente pensa de si": frases curtas, em primeira pessoa, tiradas dos números. */
        val selfModel: List<String>,
    )

    fun report(metrics: List<EvoMetric>, experiences: List<Experience>): Report {
        val n = metrics.size
        val window = (n / 4).coerceIn(5, 30)
        val early = metrics.take(window)
        val recent = metrics.takeLast(window)
        fun success(l: List<EvoMetric>) = if (l.isEmpty()) 0.0 else l.count { it.success }.toDouble() / l.size
        fun fails(l: List<EvoMetric>) = if (l.isEmpty()) 0.0 else l.sumOf { it.toolFails.values.sum() + it.repeats.values.sum() }.toDouble() / l.size
        val learned = experiences.count { it.fix.isNotBlank() }
        val wins = experiences.sumOf { it.recallWins }
        val recentS = success(recent); val earlyS = success(early)
        val improvement = if (n < window * 2) 0.0 else ((fails(early) - fails(recent)) / (fails(early) + 1.0)).coerceIn(0.0, 1.0)
        // Experiência pesa por log (as primeiras tarefas ensinam mais), acerto recente, melhora e correções aprendidas.
        val exp = (ln(1.0 + n) / ln(301.0)).coerceAtMost(1.0)
        val score = (100 * (0.35 * exp + 0.35 * recentS + 0.15 * improvement + 0.15 * (learned / 20.0).coerceAtMost(1.0))).roundToInt().coerceIn(0, 100)
        val stage = when {
            n < 10 -> Stage.NEWBORN
            n < 40 || score < 40 -> Stage.BABY
            n < 120 || score < 60 -> Stage.CHILD
            n < 300 || score < 80 || recentS < 0.85 -> Stage.TEEN
            else -> Stage.ADULT
        }
        val curve = metrics.chunked(window).filter { it.size >= window / 2 }.map { fails(it) }
        return Report(stage, score, n, recentS, earlyS, learned, wins, curve, selfModel(metrics.takeLast(100), experiences, earlyS, recentS, n))
    }

    private fun selfModel(recent: List<EvoMetric>, exps: List<Experience>, earlyS: Double, recentS: Double, n: Int): List<String> {
        if (n == 0) return listOf("Ainda não fiz nenhuma tarefa medida. Ligue a evolução e use o app normalmente.")
        val out = ArrayList<String>()
        val pct = (recentS * 100).roundToInt()
        out += "Concluo bem $pct% das tarefas recentes" + when {
            n >= 20 && recentS > earlyS + 0.05 -> ", melhor do que no começo (${(earlyS * 100).roundToInt()}%)."
            n >= 20 && recentS < earlyS - 0.05 -> ", pior do que no começo (${(earlyS * 100).roundToInt()}%): algo mudou e preciso me corrigir."
            else -> "."
        }
        val byType = recent.filter { it.type.isNotBlank() }.groupBy { it.type }.filterValues { it.size >= 3 }
            .mapValues { (_, l) -> l.count { it.success }.toDouble() / l.size }
        byType.maxByOrNull { it.value }?.takeIf { it.value >= 0.8 }?.let { out += "Sou bom em tarefas de ${it.key} (${(it.value * 100).roundToInt()}% de acerto)." }
        byType.minByOrNull { it.value }?.takeIf { it.value < 0.7 }?.let { out += "Ainda tropeço em tarefas de ${it.key} (${(it.value * 100).roundToInt()}%): é onde mais preciso aprender." }
        val failing = recent.flatMap { it.toolFails.entries }.groupBy({ it.key }, { it.value }).mapValues { it.value.sum() }
        failing.maxByOrNull { it.value }?.takeIf { it.value >= 3 }?.let { out += "A ferramenta que mais me faz errar é ${it.key} (${it.value} falhas recentes)." }
        val unresolved = exps.filter { it.fix.isBlank() && it.seen >= 3 }.maxByOrNull { it.seen }
        unresolved?.let { out += "Tem um erro que vi ${it.seen}× e ainda não sei resolver em ${it.tool}: \"${it.example.take(80)}\"." }
        val learned = exps.count { it.fix.isNotBlank() }
        if (learned > 0) out += "Já aprendi a corrigir $learned tipo(s) de erro sozinho" +
            exps.sumOf { it.recallWins }.let { w -> if (w > 0) "; lembrar dessas correções já me salvou $w vez(es)." else "." }
        return out
    }
}
