package dev.fluwy.app.llm

import java.util.concurrent.ConcurrentHashMap

/**
 * Modelos realmente disponíveis por credencial (lista de /v1/models ou model/list do Codex). Se o modelo pedido
 * não está na lista conhecida, troca pelo primeiro disponível e avisa uma vez — em vez de falhar repetidamente.
 * Sem lista conhecida, não interfere. Puro (JVM).
 */
object ModelAvailability {
    private val lists = ConcurrentHashMap<String, List<String>>()
    private val warned = ConcurrentHashMap.newKeySet<String>()

    private fun k(baseUrl: String, apiKey: String) = baseUrl.trimEnd('/') + "|" + CredentialGate.key(apiKey)

    fun record(baseUrl: String, apiKey: String, ids: List<String>) { if (ids.isNotEmpty()) lists[k(baseUrl, apiKey)] = ids }

    fun known(baseUrl: String, apiKey: String): List<String>? = lists[k(baseUrl, apiKey)]

    /** Modelo a usar: o pedido, se disponível (ou lista desconhecida); senão o primeiro da lista. */
    fun pick(baseUrl: String, apiKey: String, model: String, warn: (String) -> Unit = {}): String {
        val ids = lists[k(baseUrl, apiKey)] ?: return model
        if (model in ids) return model
        val sub = ids.first()
        if (warned.add("$model>$sub")) warn("O modelo $model não está disponível para esta conta; usando $sub. Troque em Configurações › Modelos.")
        return sub
    }

    fun reset() { lists.clear(); warned.clear() }
}
