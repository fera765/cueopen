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
    private val CONDITION = listOf("condition", "condicao", "condição", "when", "quando", "filtro_texto", "criteria", "rule", "filter",
        "trigger_condition", "match", "regra", "condition_text")
    /** Condição implícita: campo solto com o contato/número/palavra (vira "chat é o telefone X" / "contém X"). */
    private val CONTACT = listOf("phone", "telefone", "numero", "número", "number", "contato", "contact", "chat", "from", "de", "remetente", "sender")
    private val KEYWORD = listOf("keyword", "palavra", "texto", "text", "contains", "contem", "contém")
    private val CONFIRM = listOf("confirmed", "confirm", "confirmado", "confirmar", "confirmation", "approved", "aprovado")
    private val YES = setOf("true", "1", "sim", "s", "yes", "y", "ok", "confirmado", "confirmar", "confirmo")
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

    /** Condição em texto. `filter` só conta quando veio como texto (objeto = filtro estruturado). */
    fun condition(a: JsonObject): String {
        CONDITION.firstNotNullOfOrNull { k -> a[k]?.takeIf { it is JsonPrimitive }?.let(::str)?.takeIf { it.isNotEmpty() } }?.let { return it }
        CONTACT.firstNotNullOfOrNull { k -> str(a[k]).takeIf { it.isNotEmpty() } }?.let { return "mensagem do contato $it" }
        return KEYWORD.firstNotNullOfOrNull { k -> str(a[k]).takeIf { it.isNotEmpty() } }?.let { "contém $it" }.orEmpty()
    }

    /** confirmed=true em qualquer grafia (true, "true", "sim", 1, confirm=true). */
    fun confirmed(a: JsonObject): Boolean = CONFIRM.any { k -> str(a[k]).lowercase() in YES }

    /**
     * Ação normalizada. Sinônimos (confirm/salvar/criar → create; mostrar/prévia → preview); sem ação, com webhook ou
     * condição → preview (ou create, se veio confirmed=true).
     */
    fun action(a: JsonObject): String {
        val raw = str(a["action"]).lowercase().trim()
        return when (raw) {
            "preview", "create", "list", "pause", "resume", "delete" -> raw
            "confirm", "confirmar", "save", "salvar", "criar", "add", "ativar", "set", "new" -> "create"
            "previa", "prévia", "mostrar", "show", "check", "validate", "validar" -> "preview"
            "listar" -> "list"; "pausar" -> "pause"; "retomar", "reativar" -> "resume"; "remover", "apagar", "excluir", "remove" -> "delete"
            "" -> if (confirmed(a)) "create" else "preview"
            else -> raw
        }
    }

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
