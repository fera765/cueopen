package dev.fluwy.app.ui

import dev.fluwy.app.agent.HumanVerifications

/** Mensagens da tela/card de verificação humana por estado (puro, testado). */
object HumanVerifyText {
    fun screenHint(p: HumanVerifications.Pending?, fallback: Boolean): String = when {
        p == null -> "Verificação encerrada."
        p.status == HumanVerifications.Status.CHECKING -> "Conferindo nesta página se a verificação saiu…"
        p.status == HumanVerifications.Status.RESOLVED -> "Verificação concluída. O agente continua."
        p.note.isNotBlank() -> p.note
        fallback -> "A aba original foi fechada; abrimos a mesma página no Browser do app (mesma sessão). Resolva a verificação e toque em Concluir."
        else -> "Resolva a verificação nesta página (só você faz isso) e toque em Concluir."
    }
}
