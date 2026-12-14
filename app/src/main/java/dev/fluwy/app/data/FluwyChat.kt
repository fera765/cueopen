package dev.fluwy.app.data

import java.text.Normalizer

/**
 * Chat fixo do Fluwy, o assistente do próprio app: id estável, criado sozinho, nunca excluído
 * (nem na exclusão em lote). Só pode ter a conversa limpa. Regras puras (testadas na JVM).
 */
object FluwyChat {
    const val ID = "fluwy-app"
    const val TITLE = "Fluwy"

    fun isFluwy(id: String?): Boolean = id == ID

    /** Ids que podem ser excluídos: o chat do Fluwy nunca entra. */
    fun deletable(ids: Collection<String>): List<String> = ids.filterNot { it == ID }.distinct()

    /** Garante que o chat existe (idempotente). */
    fun ensure(state: AppState): AppState =
        if (state.sessions.any { it.id == ID }) state
        else state.copy(sessions = listOf(Session(id = ID, title = TITLE)) + state.sessions)

    /** Conversa limpa: mensagens, contexto do modelo, resumo, plano (itens) e memória de curto prazo do chat. */
    fun cleared(s: Session): Session = s.copy(
        title = TITLE, items = emptyList(), llm = emptyList(), summary = "", compactions = 0, status = SessionStatus.IDLE,
        wakeAt = null, wakeReason = "", continuous = false, toolLedger = ToolLedger(), squadProject = null,
    )

    private fun norm(s: String) = Normalizer.normalize(s.trim().lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

    /**
     * Resolve um chat por id (exato) ou título: igual (sem acento/caixa) primeiro, depois "contém" só se for único.
     * Ambíguo ou inexistente → null.
     */
    fun resolve(sessions: List<Session>, ref: String): Session? {
        val r = ref.trim().removePrefix("#")
        if (r.isEmpty()) return null
        sessions.firstOrNull { it.id == r }?.let { return it }
        val n = norm(r)
        sessions.filter { norm(it.title) == n }.let { if (it.size == 1) return it[0] else if (it.size > 1) return it.maxByOrNull { s -> s.updatedAt } }
        return sessions.filter { norm(it.title).contains(n) }.singleOrNull()
    }
}
