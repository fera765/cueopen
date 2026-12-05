package dev.fluwy.app.notify

/**
 * Decisão pura (testável) das preferências de notificação: o histórico sempre registra; isto decide se a
 * notificação aparece no Android. Críticas (pagamento, segurança grave) furam o horário silencioso.
 */
object NotifyRules {
    /** Tipos que o usuário liga/desliga. As chaves batem com NotificationCenter.Category + extras do app. */
    enum class Kind(val key: String, val label: String, val sub: String) {
        APPROVAL("APPROVAL", "Aprovações", "Pagamento, compra, envio e outras ações que esperam você"),
        QUESTION("QUESTION", "Perguntas do agente", "Quando o agente precisa de uma resposta para continuar"),
        SECURITY("SECURITY", "Login e verificação", "Captcha, login necessário e permissões de sites"),
        FAILURE("FAILURE", "Falhas", "Tarefas que pararam por erro"),
        DONE("DONE", "Tarefas concluídas", "Resultado de tarefas e agendas"),
        MONITOR("MONITOR", "Monitoramentos", "Novidades de monitoramentos e autonomia"),
        TRIGGER("TRIGGER", "Gatilhos e fluxos", "Webhooks, fluxos e e-mails recebidos"),
        DOWNLOAD("DOWNLOAD", "Downloads", "Progresso e fim dos downloads do browser"),
        ;
        companion object { fun of(key: String): Kind? = entries.firstOrNull { it.key == key } }
    }

    data class Prefs(
        val disabled: Set<String> = emptySet(),
        val quietEnabled: Boolean = false,
        val quietFrom: Int = 22,
        val quietTo: Int = 7,
        val inAppBanner: Boolean = true,
    )

    fun inQuiet(p: Prefs, hour: Int): Boolean {
        if (!p.quietEnabled || p.quietFrom == p.quietTo) return false
        return if (p.quietFrom < p.quietTo) hour in p.quietFrom until p.quietTo else hour >= p.quietFrom || hour < p.quietTo
    }

    /** Mostrar no sistema? [critical] = prioridade CRITICAL (fura o silêncio, nunca o desligamento do tipo de segurança). */
    fun allowSystem(p: Prefs, kind: String, critical: Boolean, hour: Int): Boolean {
        if (kind in p.disabled && !(critical && kind == Kind.APPROVAL.key)) return false
        if (inQuiet(p, hour) && !critical) return false
        return true
    }
}
