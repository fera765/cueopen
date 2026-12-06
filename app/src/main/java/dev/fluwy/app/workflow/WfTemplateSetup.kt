package dev.fluwy.app.workflow

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Dados que só o usuário sabe (e-mail de destino, site, grupo) num modelo de fluxo. O modelo marca o lugar com
 * um token; ao escolher o modelo, o app pergunta na hora. Antes vinham valores de exemplo (seu@email.com,
 * example.com) e o editor manual mostrava "pergunte ao usuário (ask_question)", que só existe no chat.
 */
object WfTemplateSetup {
    enum class Kind { EMAIL, URL, TEXT }
    data class Ask(val token: String, val label: String, val hint: String, val kind: Kind)

    val ASKS = listOf(
        Ask("⟪email⟫", "E-mail de destino", "voce@gmail.com", Kind.EMAIL),
        Ask("⟪url⟫", "Endereço do site", "https://www.exemplo.com.br", Kind.URL),
        Ask("⟪grupo⟫", "Nome do grupo do WhatsApp", "Família", Kind.TEXT),
    )

    fun needed(w: Workflow): List<Ask> = ASKS.filter { a -> w.nodes.any { n -> n.config.values.any { it.contains(a.token) } } }

    /** null = ok; senão a mensagem para mostrar no campo. */
    fun problem(a: Ask, value: String): String? {
        val v = value.trim()
        return when {
            v.isEmpty() -> "Preencha ${a.label.lowercase()}."
            a.kind == Kind.EMAIL && v.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }.any { !WfQuality.isEmail(it) || WfQuality.isPlaceholderEmail(it) } -> "Digite um e-mail real."
            a.kind == Kind.URL && !Regex("^https?://[^\\s/]+\\.[^\\s]+$", RegexOption.IGNORE_CASE).matches(normalizeUrl(v)) -> "Digite um endereço válido."
            else -> null
        }
    }

    fun normalizeUrl(v: String): String = v.trim().let { if (it.startsWith("http://", true) || it.startsWith("https://", true)) it else "https://$it" }

    fun fill(w: Workflow, values: Map<String, String>): Workflow {
        val clean = ASKS.associate { a ->
            val raw = values[a.token].orEmpty().trim()
            a.token to when (a.kind) {
                Kind.URL -> normalizeUrl(raw)
                // Vários e-mails viram itens da lista JSON: "a@x.com","b@y.com".
                Kind.EMAIL -> raw.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\",\"") { it.replace("\"", "") }
                Kind.TEXT -> raw.replace("\"", "'").replace("\\", "")
            }
        }
        return w.copy(nodes = w.nodes.map { n ->
            n.copy(config = n.config.mapValues { (_, v) -> clean.entries.fold(v) { acc, (t, x) -> if (t in values) acc.replace(t, x) else acc } })
        })
    }

    /** Nós de envio de e-mail sem destinatário válido (para o editor oferecer o campo direto). */
    fun nodesMissingRecipient(w: Workflow): List<WfNode> = w.nodes.filter { n ->
        WfQuality.isEmailSend(n) && WfQuality.recipients(n.config["campos"].orEmpty()).let { r ->
            r.isEmpty() || r.any { !it.contains("{{") && (WfQuality.isPlaceholderEmail(it) || !WfQuality.isEmail(it)) }
        }
    }

    /** Grava o destinatário em campos.receiver (lista), mantendo os demais campos. */
    fun setRecipient(n: WfNode, emails: String): WfNode {
        val list = emails.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }
        val o = runCatching { Json.parseToJsonElement(n.config["campos"].orEmpty().ifBlank { "{}" }) as JsonObject }.getOrNull() ?: JsonObject(emptyMap())
        val m = o.toMutableMap().apply { listOf("to", "para").forEach { remove(it) }; put("receiver", JsonArray(list.map { JsonPrimitive(it) })) }
        return n.copy(config = n.config + ("campos" to Json { prettyPrint = true }.encodeToString(JsonObject.serializer(), JsonObject(m))))
    }
}
