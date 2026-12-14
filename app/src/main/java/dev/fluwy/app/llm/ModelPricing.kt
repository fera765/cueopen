package dev.fluwy.app.llm

import dev.fluwy.app.data.ProviderModels
import dev.fluwy.app.data.Store

/**
 * Preço por modelo a partir do catálogo em cache do provedor (sem rede). Usado pelo RunTrace quando a execução
 * não registrou custo (run.costUsd == 0): com o id do modelo da execução, recupera o preço do catálogo e estima.
 *
 * O catálogo ([ProviderModels]) já guarda os preços em dólar por 1 milhão de tokens
 * (ProviderModels.Model.promptPrice/completionPrice), que é a mesma unidade esperada por RunTrace.fromRun.
 */
object ModelPricing {

    /**
     * (promptPrice, completionPrice) em US$/1M para [modelId], do catálogo em cache do provedor ativo do [store].
     * Devolve null quando o modelo não está no catálogo em cache ou o provedor não informou os dois preços.
     */
    fun priceFor(store: Store, modelId: String): Pair<Double, Double>? {
        val id = modelId.trim()
        if (id.isBlank()) return null
        val s = store.settings
        if (s.baseUrl.isBlank()) return null
        val catalog = ProviderModels.cached(s.baseUrl, s.apiKey, s.agentApiProxyId ?: "direct")
        val model = catalog.firstOrNull { it.id == id } ?: return null
        val prompt = model.promptPrice ?: return null
        val completion = model.completionPrice ?: return null
        return prompt to completion
    }
}
