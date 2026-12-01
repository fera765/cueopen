package dev.fluwy.app.scheduler

import dev.fluwy.app.data.ChatItem
import dev.fluwy.app.data.ChatVisibility
import dev.fluwy.app.data.ScheduledTask
import dev.fluwy.app.data.Session

/** Feed de resultados por tarefa agendada (estilo Grok): resumo da resposta final de cada execução. */
object ScheduleFeed {
    const val MAX = 1_500

    fun summary(s: Session?): String {
        val final = s?.items?.lastOrNull { it is ChatItem.Assistant } as? ChatItem.Assistant ?: return ""
        return ChatVisibility.clean(QuietRun.strip(final.text)).take(MAX)
    }

    /** Itens do feed (mais recente primeiro): só execuções com resultado. */
    fun items(t: ScheduledTask) = t.runs.filter { it.summary.isNotBlank() }
}
