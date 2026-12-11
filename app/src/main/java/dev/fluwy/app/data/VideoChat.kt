package dev.fluwy.app.data

/**
 * Chat fixo do estúdio de vídeo (HyperFrames): id estável, criado sozinho, nunca excluído em lote — só pode ter a
 * conversa limpa. O agente neste chat recebe a persona HyperFrames (foco 100% em criar vídeo) e todas as ferramentas.
 * Regras puras (testáveis na JVM).
 */
object VideoChat {
    const val ID = "hyperframes-video"
    const val TITLE = "HyperFrames"

    fun isVideo(id: String?): Boolean = id == ID

    /** Garante que o chat existe (idempotente). */
    fun ensure(state: AppState): AppState =
        if (state.sessions.any { it.id == ID }) state
        else state.copy(sessions = listOf(Session(id = ID, title = TITLE)) + state.sessions)

    /** Conversa limpa: mensagens, contexto do modelo, resumo, itens e memória de curto prazo do chat. */
    fun cleared(s: Session): Session = s.copy(
        title = TITLE, items = emptyList(), llm = emptyList(), summary = "", compactions = 0, status = SessionStatus.IDLE,
        wakeAt = null, wakeReason = "", continuous = false, toolLedger = ToolLedger(), squadProject = null,
    )
}
