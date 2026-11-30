package dev.fluwy.app.triggers

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull

/** Regras puras do modal "Novo gatilho": origens, intervalos, campos da ação do conector e validação. Puro (JVM). */
object NewTriggerLogic {
    enum class Source(val label: String) { WEBHOOK("Webhook"), WEBAPI("Web API"), CONNECTOR("Conector"), SITE("Página web") }

    /** Intervalos do poll contínuo (segundos). Página web usa o agendador do Android (mínimo 15 min). */
    val POLL_INTERVALS = listOf(60 to "1 min", 300 to "5 min", 900 to "15 min", 3600 to "60 min")
    val SITE_INTERVALS = listOf(900 to "15 min", 1800 to "30 min", 3600 to "60 min")
    fun intervals(s: Source) = if (s == Source.SITE) SITE_INTERVALS else POLL_INTERVALS

    /** Campo gerado a partir do schema (props) de uma ação de conector. */
    data class Field(val key: String, val label: String, val type: String, val required: Boolean, val hint: String = "",
                     val options: List<Pair<String, String>> = emptyList())

    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()

    fun fields(action: JsonObject?): List<Field> = (action?.get("props") as? JsonObject).orEmpty().mapNotNull { (k, v) ->
        val o = v as? JsonObject ?: return@mapNotNull null
        val type = o.s("type").uppercase()
        if (type == "MARKDOWN" || k == "auth") return@mapNotNull null
        val opts = ((o["options"] as? JsonObject)?.get("options") as? JsonArray).orEmpty().mapNotNull { e ->
            (e as? JsonObject)?.let { op -> op.s("label").ifBlank { op.s("value") } to (op["value"] as? JsonPrimitive)?.contentOrNull.orEmpty() }
        }
        Field(k, o.s("displayName").ifBlank { k }, type, o.s("required") == "true", o.s("description").take(120), opts)
    }

    /** Monta o input da ação: campos do formulário + JSON avançado (que tem prioridade). null = JSON avançado inválido. */
    fun input(fields: List<Field>, values: Map<String, String>, advanced: String): JsonObject? {
        val adv = if (advanced.isBlank()) JsonObject(emptyMap()) else runCatching {
            kotlinx.serialization.json.Json.parseToJsonElement(advanced) as JsonObject }.getOrNull() ?: return null
        return buildJsonObject {
            fields.forEach { f ->
                val v = values[f.key].orEmpty().trim()
                if (v.isEmpty()) return@forEach
                when (f.type) {
                    "CHECKBOX" -> put(f.key, JsonPrimitive(v == "true"))
                    "NUMBER" -> put(f.key, v.toDoubleOrNull()?.let { if (it % 1.0 == 0.0) JsonPrimitive(it.toLong()) else JsonPrimitive(it) } ?: JsonPrimitive(v))
                    else -> put(f.key, JsonPrimitive(v))
                }
            }
            adv.forEach { (k, v) -> put(k, v) }
        }
    }

    data class Draft(
        val name: String = "", val source: Source = Source.WEBHOOK, val target: String = "", val action: String = "",
        val fields: List<Field> = emptyList(), val values: Map<String, String> = emptyMap(), val advanced: String = "",
        val url: String = "", val condition: String = "", val sessionId: String = "", val instruction: String = "", val intervalS: Int = 60,
    )

    /** Primeiro problema que impede criar (null = válido). */
    fun problem(d: Draft): String? = when {
        d.name.isBlank() -> "Dê um nome ao gatilho."
        d.source == Source.SITE && !Regex("^https?://\\S+\\.\\S+").containsMatchIn(d.url.trim()) -> "Informe um endereço http(s)."
        d.source != Source.SITE && d.target.isBlank() -> "Escolha a origem na lista."
        d.source == Source.CONNECTOR && d.action.isBlank() -> "Escolha a ação de leitura."
        d.source == Source.CONNECTOR && input(d.fields, d.values, d.advanced) == null -> "O JSON avançado precisa ser um objeto."
        d.source == Source.CONNECTOR && d.fields.filter { it.required }.any { !input(d.fields, d.values, d.advanced)!!.containsKey(it.key) } -> "Preencha os campos obrigatórios da ação."
        d.sessionId.isBlank() -> "Escolha a conversa que será acordada."
        d.instruction.isBlank() -> "Diga o que o agente deve fazer."
        d.intervalS !in intervals(d.source).map { it.first } -> "Escolha o intervalo."
        else -> null
    }

    /** Slug do webhook de poll criado para um gatilho (regex do Hub: ^[a-z][a-z0-9_]{2,39}$). */
    fun pollSlug(id: String) = "gat_" + id.lowercase().filter { it.isLetterOrDigit() }.take(30)

    /** Filtra itens da lista pela busca (nome ou descrição, sem acento). */
    fun <T> search(items: List<T>, q: String, text: (T) -> String): List<T> {
        val n = dev.fluwy.app.webhooks.WebhookFilterLogic.norm(q)
        return if (n.isBlank()) items else items.filter { dev.fluwy.app.webhooks.WebhookFilterLogic.norm(text(it)).contains(n) }
    }
}
