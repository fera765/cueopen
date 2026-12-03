package dev.fluwy.app.triggers

/**
 * Visão única de QUALQUER gatilho (webhook push/poll/WhatsApp, conector, Web API, página, agendamento) para a tela e
 * para o agente. Kotlin puro: o estado é derivado dos dados gravados, nunca adivinhado.
 */
data class TriggerView(
    val id: String, val kind: String, val name: String, val sessionId: String?,
    val enabled: Boolean, val lastEventAt: Long? = null, val lastFiredAt: Long? = null, val fired: Int = 0,
    val error: String? = null, val detail: String = "",
) {
    val state: String get() = when { !enabled -> "pausado"; !error.isNullOrBlank() -> "erro"; else -> "ativo" }
}

object TriggerStatus {
    private val fmt = java.time.format.DateTimeFormatter.ofPattern("dd/MM HH:mm")
    fun time(ms: Long?, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String =
        ms?.let { java.time.Instant.ofEpochMilli(it).atZone(zone).format(fmt) } ?: "nunca"

    /** Linha de diagnóstico (tela e ferramentas): estado, último evento, último disparo e erro. */
    fun line(v: TriggerView, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String =
        "- ${v.id} · ${v.kind} · ${v.name} · ${v.state} · último evento: ${time(v.lastEventAt, zone)} · último disparo: ${time(v.lastFiredAt, zone)} · disparos: ${v.fired}" +
            (if (v.detail.isNotBlank()) " · ${v.detail}" else "") + (v.error?.takeIf { it.isNotBlank() }?.let { " · erro: ${it.take(140)}" } ?: "")

    fun list(views: List<TriggerView>, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String =
        if (views.isEmpty()) "Nenhum gatilho nesta conversa." else views.joinToString("\n") { line(it, zone) }
}
