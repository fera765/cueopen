package dev.fluwy.app.agent

import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.ConcurrentHashMap

/**
 * Aprovações pedidas por workers vão para o orquestrador (chat do usuário): o card aparece na conversa principal e a
 * decisão volta ao worker, que espera parado (sem estourar a inatividade). A regra é a mesma do agente geral: ação
 * externa/irreversível só com o "sim" do usuário. Puro (JVM).
 */
object WorkerApprovals {
    data class Relay(val approvalId: String, val workerId: String, val parentId: String)

    private val parents = ConcurrentHashMap<String, String>()
    private val relays = ConcurrentHashMap<String, Relay>()
    private val waits = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()

    fun register(workerId: String, parentId: String) { parents[workerId] = parentId }
    fun unregister(workerId: String) { parents.remove(workerId); relays.values.removeIf { it.workerId == workerId } }
    fun parentOf(sessionId: String): String? = parents[sessionId]
    fun isWorker(sessionId: String): Boolean = parents.containsKey(sessionId)

    /** Card criado no worker: espelha no orquestrador. Devolve o relay (ou null se não é worker). */
    fun relay(workerId: String, approvalId: String): Relay? {
        val p = parents[workerId] ?: return null
        return Relay(approvalId, workerId, p).also { relays[approvalId] = it; waits[approvalId] = CompletableDeferred() }
    }

    fun relayOf(approvalId: String): Relay? = relays[approvalId]
    fun pendingFor(workerId: String): Relay? = relays.values.firstOrNull { it.workerId == workerId && waits[it.approvalId]?.isCompleted == false }

    /** Decisão do usuário no card do orquestrador. true = era de um worker (não retoma o orquestrador). */
    fun decide(approvalId: String, approve: Boolean): Relay? {
        val r = relays[approvalId] ?: return null
        waits[approvalId]?.complete(approve)
        return r
    }

    suspend fun await(approvalId: String): Boolean = (waits[approvalId] ?: return false).await().also { relays.remove(approvalId); waits.remove(approvalId) }

    fun resetForTests() { parents.clear(); relays.clear(); waits.clear() }
}
