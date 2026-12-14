package dev.fluwy.app.agent.learning

import java.util.concurrent.ConcurrentHashMap

/**
 * Verificação antes de concluir (CRITIC/validação externa): a literatura mostra que o modelo sozinho muitas vezes não
 * enxerga o próprio erro sutil, e uma checagem com ferramenta antes de entregar reduz entregas erradas. Quando a tarefa
 * fez trabalho verificável (rodou código, gerou arquivo, buscou dados) e o agente tenta concluir sem ter verificado,
 * pedimos UMA vez que ele confira o resultado com uma ferramenta; na 2ª chamada de finish ele conclui normalmente.
 *
 * Nudge único por sessão, para não travar conclusões legítimas nem virar loop. Puro/determinístico (testável).
 */
object PreFinishVerify {
    /** Ferramentas cujo uso indica trabalho cujo resultado pode estar errado e vale conferir. */
    val WORK_TOOLS = setOf(
        "shell", "webapi_call", "webapi_get", "web_fetch", "browser_js", "browser_navigate",
        "file_write", "connector_executar")

    private val nudged = ConcurrentHashMap.newKeySet<String>()

    /**
     * Decide se deve pedir verificação antes de concluir. [usedTools] são os nomes de ferramentas já usadas na tarefa.
     * Marca a sessão como avisada quando retorna true, então só pede uma vez.
     */
    fun shouldNudge(sessionId: String, usedTools: Collection<String>): Boolean {
        if (sessionId in nudged) return false
        val didWork = usedTools.any { it in WORK_TOOLS }
        if (!didWork) return false
        nudged.add(sessionId)
        return true
    }

    /** Limpa o estado da sessão (fim de tarefa), para a próxima tarefa poder pedir de novo. */
    fun clear(sessionId: String) { nudged.remove(sessionId) }
}
