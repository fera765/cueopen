package dev.fluwy.app.agent

/**
 * Métricas e vigilância dos workers do exército (build_team) e do multi_agents: tempo/tokens por worker,
 * detecção de worker travado e relatório estruturado. Lógica pura (testável na JVM).
 */
object WorkerMetrics {
    /** Sem nenhuma atividade (sessão sem atualização) por este tempo, o worker é considerado travado. */
    const val STALL_MS = 8 * 60_000L

    data class Snapshot(val ms: Long, val tokensIn: Long, val tokensOut: Long, val cached: Long, val calls: Int) {
        val tokens get() = tokensIn + tokensOut
    }

    /** "1m 32s · 41k tok · 12 chamadas" (curto, cabe numa linha do card). */
    fun label(ms: Long, tokens: Long, calls: Int): String = buildList {
        if (ms > 0) add(duration(ms))
        if (tokens > 0) add(compact(tokens) + " tok")
        if (calls > 0) add("$calls " + if (calls == 1) "chamada" else "chamadas")
    }.joinToString(" · ")

    fun duration(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return when {
            s < 60 -> "${s}s"
            s < 3600 -> "${s / 60}m ${s % 60}s"
            else -> "${s / 3600}h ${(s % 3600) / 60}m"
        }
    }

    fun compact(n: Long): String = when {
        n >= 1_000_000 -> String.format(java.util.Locale.US, "%.1fM", n / 1_000_000.0)
        n >= 1_000 -> "${n / 1_000}k"
        else -> n.toString()
    }

    /** Travado: rodando, sem atividade há [stallMs] e sem aprovação pendente (esperar o usuário não é travar). */
    fun stalled(lastActivity: Long, now: Long, waitingUser: Boolean, stallMs: Long = STALL_MS): Boolean =
        !waitingUser && lastActivity > 0 && now - lastActivity >= stallMs

    /** Parte do prompt de sistema reaproveitada por todos (cache): fração de tokens de entrada vindos do cache. */
    fun cacheRatio(s: Snapshot): Int = if (s.tokensIn <= 0) 0 else ((s.cached * 100) / s.tokensIn).toInt().coerceIn(0, 100)

    data class Row(val name: String, val label: String, val ok: Boolean, val metrics: String, val summary: String)

    /** Relatório estruturado: uma linha por worker com status, métricas e resumo, e um total no fim. */
    fun report(rows: List<Row>, totalMs: Long, totalTokens: Long): String = buildString {
        rows.forEach { r ->
            append("- ").append(r.name).append(" · ").append(r.label).append(": ").append(if (r.ok) "ok" else "FALHOU")
            if (r.metrics.isNotBlank()) append(" [").append(r.metrics).append("]")
            if (r.summary.isNotBlank()) append(" — ").append(r.summary)
            append('\n')
        }
        append("Total: ").append(label(totalMs, totalTokens, 0).ifBlank { "0s" })
    }
}
