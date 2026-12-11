package dev.fluwy.app.data

/**
 * Chat fixo do estúdio de vídeo (HyperFrames): id estável, criado sozinho, nunca excluído em lote — só pode ter a
 * conversa limpa. O agente neste chat recebe a persona HyperFrames (foco 100% em criar vídeo) e todas as ferramentas.
 * Regras puras (testáveis na JVM).
 */
object VideoChat {
    const val ID = "hyperframes-video"
    const val TITLE = "Fluwy Video"

    fun isVideo(id: String?): Boolean = id == ID

    /** Nomes antigos do chat de vídeo, migrados para o título atual ao abrir o app. */
    private val LEGACY_TITLES = setOf("HyperFrames", "Vídeo", "Video")

    /** Garante que o chat existe (idempotente) e migra o título antigo ("HyperFrames") para o atual. */
    fun ensure(state: AppState): AppState {
        val existing = state.sessions.firstOrNull { it.id == ID }
            ?: return state.copy(sessions = listOf(Session(id = ID, title = TITLE)) + state.sessions)
        return if (existing.title in LEGACY_TITLES)
            state.copy(sessions = state.sessions.map { if (it.id == ID) it.copy(title = TITLE) else it })
        else state
    }

    /** Conversa limpa: mensagens, contexto do modelo, resumo, itens e memória de curto prazo do chat. */
    fun cleared(s: Session): Session = s.copy(
        title = TITLE, items = emptyList(), llm = emptyList(), summary = "", compactions = 0, status = SessionStatus.IDLE,
        wakeAt = null, wakeReason = "", continuous = false, toolLedger = ToolLedger(), squadProject = null,
    )
}
