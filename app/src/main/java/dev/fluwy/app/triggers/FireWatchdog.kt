package dev.fluwy.app.triggers

/**
 * Vigia "deveria ter disparado e não disparou" (Kotlin puro, relógio injetado). Recebe o que cada gatilho espera
 * (próximo disparo armado, último disparo, intervalo, escutador vivo) e decide a correção:
 * REARM = reagendar; CATCH_UP = uma execução de recuperação (com teto por varredura, nunca rajada); RESTART = religar
 * escutador/loop. Usado no boot, a cada atualização/mudança de hora e periodicamente.
 */
object FireWatchdog {
    enum class Kind { SCHEDULE, WORKFLOW, POLL, CLASSIC, LISTENER }
    enum class Fix { REARM, CATCH_UP, RESTART }

    data class Expect(
        val id: String, val kind: Kind, val enabled: Boolean = true,
        /** Próximo disparo armado (null = nada armado). */
        val nextDue: Long? = null,
        val lastFired: Long? = null,
        /** Para gatilhos periódicos sem alarme próprio (poll/clássico): intervalo esperado. */
        val intervalMs: Long? = null,
        /** Escutador/loop rodando agora? */
        val alive: Boolean = true,
        /** Este gatilho aceita recuperar o disparo perdido? (agenda com política "pular" = false) */
        val catchUp: Boolean = true,
    )

    data class Verdict(val id: String, val kind: Kind, val fix: Fix, val reason: String)

    const val GRACE_MS = 3 * 60_000L
    const val MAX_CATCH_UP = 3

    fun check(list: List<Expect>, now: Long, graceMs: Long = GRACE_MS, maxCatchUp: Int = MAX_CATCH_UP): List<Verdict> {
        var budget = maxCatchUp
        val out = mutableListOf<Verdict>()
        // Mais atrasado primeiro: se o teto acabar, os mais antigos já foram recuperados.
        for (e in list.filter { it.enabled }.sortedBy { it.nextDue ?: Long.MIN_VALUE }) {
            when (e.kind) {
                Kind.LISTENER -> if (!e.alive) out += Verdict(e.id, e.kind, Fix.RESTART, "escutador parado")
                Kind.POLL -> {
                    val late = e.intervalMs != null && (e.nextDue ?: ((e.lastFired ?: 0) + e.intervalMs)) + e.intervalMs + graceMs < now
                    if (!e.alive || late) out += Verdict(e.id, e.kind, Fix.RESTART, if (!e.alive) "loop de poll parado" else "poll atrasado")
                }
                Kind.CLASSIC -> {
                    val iv = e.intervalMs ?: continue
                    val last = e.lastFired ?: continue  // ainda não rodou: o WorkManager cuida da 1ª vez
                    if (last + 2 * iv + graceMs < now) out += if (e.catchUp && budget-- > 0) Verdict(e.id, e.kind, Fix.CATCH_UP, "sem verificação há ${(now - last) / 60_000} min")
                        else Verdict(e.id, e.kind, Fix.REARM, "sem verificação; reagendado")
                }
                Kind.SCHEDULE, Kind.WORKFLOW -> {
                    val due = e.nextDue
                    when {
                        due == null -> out += Verdict(e.id, e.kind, Fix.REARM, "sem próximo disparo armado")
                        due < now - graceMs && (e.lastFired == null || e.lastFired < due) ->
                            out += if (e.catchUp && budget-- > 0) Verdict(e.id, e.kind, Fix.CATCH_UP, "disparo de ${(now - due) / 60_000} min atrás não aconteceu")
                                else Verdict(e.id, e.kind, Fix.REARM, "disparo perdido; reagendado sem recuperar")
                    }
                }
            }
        }
        return out
    }
}
