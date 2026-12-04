package dev.fluwy.app.evolution

/** Decide se uma mudança em canário é promovida ou revertida, comparando a janela anterior com a posterior. */
object Canary {
    const val WINDOW = 20

    fun stats(list: List<EvoMetric>): EvoStats {
        if (list.isEmpty()) return EvoStats()
        val n = list.size.toDouble()
        return EvoStats(list.size, list.count { it.success } / n, list.sumOf { it.tokens } / n, list.sumOf { it.ms } / n,
            list.sumOf { it.toolFails.values.sum() } / n,
            list.sumOf { it.calls } / n, list.sumOf { it.repeats.values.sum() } / n)
    }

    data class Decision(val promote: Boolean, val reason: String)

    fun decide(before: EvoStats, after: EvoStats): Decision {
        if (after.tasks == 0) return Decision(false, "sem tarefas medidas")
        if (before.tasks < 3) return if (after.successRate >= 0.5) Decision(true, "sem base suficiente; sucesso ${pct(after.successRate)}")
            else Decision(false, "sucesso baixo (${pct(after.successRate)}) sem base para comparar")
        if (after.successRate < before.successRate - 0.1) return Decision(false, "sucesso caiu ${pct(before.successRate)} → ${pct(after.successRate)}")
        if (after.toolFailsPerTask > before.toolFailsPerTask * 1.5 + 0.5) return Decision(false, "falhas de ferramenta subiram")
        if (after.repeatsPerTask > before.repeatsPerTask * 1.5 + 0.3) return Decision(false, "chamadas falhas repetidas subiram")
        val noGain = after.successRate <= before.successRate
        if (noGain && before.callsPerTask > 0 && after.callsPerTask > before.callsPerTask * 1.3) return Decision(false, "mais chamadas de ferramenta por tarefa sem ganho de sucesso")
        if (noGain && before.avgTokens > 0 && after.avgTokens > before.avgTokens * 1.2)
            return Decision(false, "tokens por tarefa subiram sem ganho de sucesso")
        return Decision(true, "sucesso ${pct(before.successRate)} → ${pct(after.successRate)}")
    }

    private fun pct(d: Double) = "${(d * 100).toInt()}%"
}
