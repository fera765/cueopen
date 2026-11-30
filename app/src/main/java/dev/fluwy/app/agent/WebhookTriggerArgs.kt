package dev.fluwy.app.agent

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Leitura tolerante dos argumentos de chat_webhook_trigger: modelos pequenos mandam o webhook com nomes variados
 * (webhook, slug, webhook_id, id, name, hook, source…) ou aninhado ({"webhook":{"slug":"x"}}). Puro (JVM).
 */
object WebhookTriggerArgs {
    /** Ordem de preferência dos nomes do webhook. `id` só vale fora de pause/resume/delete (lá é o id do gatilho). */
    val ALIASES = listOf("webhook", "slug", "webhook_slug", "webhook_id", "webhookId", "hook", "hook_slug", "source", "origem", "name", "nome", "id")
    private val CONDITION = listOf("condition", "condicao", "condição", "when", "quando", "filtro_texto", "criteria", "rule")
    private val NESTED = listOf("slug", "id", "name", "nome", "webhook")

    private fun str(e: JsonElement?): String = when (e) {
        is JsonPrimitive -> e.contentOrNull.orEmpty().trim()
        is JsonObject -> NESTED.firstNotNullOfOrNull { k -> str(e[k]).takeIf { it.isNotEmpty() } }.orEmpty()
        is JsonArray -> e.firstNotNullOfOrNull { str(it).takeIf { s -> s.isNotEmpty() } }.orEmpty()
        else -> ""
    }

    /** Identificador do webhook (vazio se não veio). [known] = slugs/nomes existentes, para achar o valor em chaves inesperadas. */
    fun webhookKey(a: JsonObject, known: List<String> = emptyList()): String {
        val action = str(a["action"])
        val aliases = if (action in setOf("pause", "resume", "delete")) ALIASES - "id" else ALIASES
        aliases.firstNotNullOfOrNull { k -> str(a[k]).takeIf { it.isNotEmpty() } }?.let { return it }
        // Chave inesperada que contenha "webhook"/"hook"/"slug".
        a.entries.firstOrNull { (k, v) -> k != "action" && listOf("webhook", "hook", "slug").any { k.contains(it, true) } && str(v).isNotEmpty() }
            ?.let { return str(it.value) }
        // Último recurso: qualquer valor de texto igual a um webhook existente.
        val kn = known.map { it.lowercase() }.toSet()
        return a.entries.filter { it.key != "action" }.map { str(it.value) }.firstOrNull { it.lowercase() in kn }.orEmpty()
    }

    fun condition(a: JsonObject): String = CONDITION.firstNotNullOfOrNull { k -> str(a[k]).takeIf { it.isNotEmpty() } }.orEmpty()

    sealed interface Pick {
        data class Use(val slug: String) : Pick
        /** Vários webhooks e nenhum indicado: mostrar cartão de escolha. */
        data class Ask(val options: List<Pair<String, String>>) : Pick
        data object None : Pick
        data class Unknown(val key: String) : Pick
    }

    /**
     * Decide qual webhook usar. [hooks] = (slug, nome). [resolved] = slug achado pelo resolvedor do Hub para a chave (ou null).
     */
    fun pick(key: String, hooks: List<Pair<String, String>>, resolved: String?): Pick = when {
        resolved != null -> Pick.Use(resolved)
        hooks.isEmpty() -> Pick.None
        key.isBlank() && hooks.size == 1 -> Pick.Use(hooks[0].first)
        key.isBlank() -> Pick.Ask(hooks)
        hooks.size == 1 -> Pick.Use(hooks[0].first)
        else -> Pick.Unknown(key)
    }

    /** Até 4 opções para o cartão (ask_question aceita 2 a 4). */
    fun options(hooks: List<Pair<String, String>>): List<Pair<String, String>> = hooks.take(4)
}
