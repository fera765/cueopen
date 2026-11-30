package dev.fluwy.app.agent

import kotlinx.serialization.json.JsonObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Última prévia de gatilho de chat por conversa (memória, Kotlin puro). O diagnóstico mostrou o modelo chamando
 * chat_webhook_trigger 7-8 vezes: depois da prévia ele mandava só {action:create, confirmed:true, webhook} sem a
 * condição e recebia "falta a condição" em loop. Agora a confirmação reaproveita a prévia guardada.
 */
object ChatTriggerPending {
    private val map = ConcurrentHashMap<String, JsonObject>()
    /** Assinatura da prévia cujo cartão de confirmação já foi mostrado (não repete o cartão). */
    private val shown = ConcurrentHashMap<String, String>()

    fun put(sessionId: String, args: JsonObject) { map[sessionId] = args }
    fun get(sessionId: String): JsonObject? = map[sessionId]
    fun clear(sessionId: String) { map.remove(sessionId); shown.remove(sessionId) }

    /** true se é a 1ª vez que esta prévia ([sig]) é mostrada nesta conversa. */
    fun markShown(sessionId: String, sig: String): Boolean = shown.put(sessionId, sig) != sig

    /** Args da confirmação completados com a prévia guardada (o que veio agora tem prioridade, exceto vazios). */
    fun merge(pending: JsonObject?, now: JsonObject): JsonObject {
        if (pending == null) return now
        val m = LinkedHashMap(pending)
        now.forEach { (k, v) -> if (v.toString().trim('"').isNotBlank()) m[k] = v }
        return JsonObject(m)
    }
}
