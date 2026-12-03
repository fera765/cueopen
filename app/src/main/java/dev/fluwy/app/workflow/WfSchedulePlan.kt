package dev.fluwy.app.workflow

/**
 * Próximo horário de um gatilho de horário/webhook do fluxo ao (re)agendar — abrir o app, boot, reinício do processo,
 * edição. Puro (JVM). Regra: horário pendente no futuro com a mesma config é mantido; horário que PASSOU sem disparar
 * (processo morto/aparelho desligado no alarme) dispara UMA vez agora, em vez de sumir até o dia seguinte.
 */
object WfSchedulePlan {
    /** Janela para recuperar um disparo perdido (mais velho que isso é descartado). */
    const val CATCH_UP_MS = 12 * 3_600_000L

    fun next(config: Map<String, String>, sig: String, st: WfScheduleState.St, now: Long, keepPending: Boolean, tz: java.util.TimeZone = java.util.TimeZone.getDefault()): Long? {
        val same = st.sig == sig
        if (keepPending && same && st.next != null) {
            if (st.next > now) return st.next
            val missed = st.last == null || st.last < st.next - 30_000L
            if (missed && now - st.next <= CATCH_UP_MS) return now + 1_000L
        }
        return WfLogic.nextFire(config, now, tz, lastFire = st.last.takeIf { same })
    }
}
