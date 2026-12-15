package dev.fluwy.app.llm

import dev.fluwy.app.data.Settings

/**
 * Cadeia de provedores: o ativo é o principal; os de [Settings.fallbackProviders] entram em ordem, cada um com o modelo
 * que foi escolhido nele. Quando o principal volta a responder, ele reassume (ver ModelFallback).
 */
object ProviderChain {
    /** Modelo configurado num provedor (agente ou rápido), ou o padrão do preset. */
    fun modelOf(s: Settings, id: String, fast: Boolean = false): String {
        if (id == ProviderCatalog.activeId(s)) return if (fast) s.fastModel else s.model
        val saved = s.savedProviders[id].orEmpty()
        return (if (fast) saved.getOrNull(3) else saved.getOrNull(2))?.takeIf { it.isNotBlank() }
            ?: saved.getOrNull(2)?.takeIf { it.isNotBlank() } ?: ProviderCatalog.byId(id)?.defaultModel.orEmpty()
    }

    /**
     * Lista "id::modelo,..." usada como alternativos do ModelFallback (inclui alternativos antigos por modelo).
     *
     * Rede automática: quando o usuário não configurou nenhum alternativo (nem [Settings.fallbackProviders] nem
     * [Settings.fallbackModel]), a cadeia derivada fica VAZIA e o ModelFallback não tem para onde ir num 429. Nesse
     * caso incluímos automaticamente o [Settings.fastModel] SE ele não for vazio e for diferente de [Settings.model]
     * (mesmo provedor, outro modelo) — ajuda em sobrecarga/BURST sem exigir configuração manual. O primário nunca é
     * duplicado e os fallbacks por provedor já existentes continuam valendo quando há algum.
     */
    fun fallback(s: Settings, fast: Boolean = false): String {
        val active = ProviderCatalog.activeId(s)
        val fromProviders = s.fallbackProviders.filter { it != active }.mapNotNull { id ->
            modelOf(s, id, fast).takeIf { it.isNotBlank() }?.let { ProviderRoute.encode(id, it) }
        }
        val configured = (fromProviders + s.fallbackModel.split(',').map { it.trim() }.filter { it.isNotBlank() }).distinct()
        if (configured.isNotEmpty()) return configured.joinToString(",")
        // Cadeia vazia: usa o modelo rápido do mesmo provedor como alternativo automático, se for distinto do primário.
        val primary = if (fast) s.fastModel else s.model
        val auto = s.fastModel.trim()
        return if (auto.isNotBlank() && auto != primary) auto else ""
    }
}
