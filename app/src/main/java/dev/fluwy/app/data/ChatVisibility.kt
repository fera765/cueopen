package dev.fluwy.app.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Filtro central do que o usuário vê de uma mensagem "do usuário" (que pode ter sido montada pelo app para o modelo):
 * seleção de card → chip; acordar por webhook/gatilho → card do evento (remetente + texto); cabeçalhos/diretivas internas,
 * blocos não confiáveis e lembretes do sistema somem. O texto completo continua só no contexto do modelo.
 * Usado no chat, na lista/histórico, na exportação e nas notificações.
 */
object ChatVisibility {
    sealed class View {
        data class Text(val text: String) : View()
        data class Chip(val label: String) : View()
        data class Event(val source: String, val sender: String, val text: String) : View() {
            fun line() = source + (if (sender.isNotBlank()) " · $sender" else "") + (if (text.isNotBlank()) ": $text" else "")
        }
        object Hidden : View()
    }

    const val COMPACT_NOTE = "Conversa resumida para o agente continuar com menos contexto."

    private val SELECTION = Regex("^\\[(Seleção|Selecao|SELECAO|SELEÇÃO)[^\\]]*\\]")
    private val WEBHOOK = Regex("^\\[Gatilho de webhook · ([^\\]]+?)(?: \\(([^)]*)\\))?\\]")
    private val TRIGGER = Regex("^\\[Gatilho · ([^\\]]+)\\] ?([^\\n]*)")
    private val WA_FLOW = Regex("^\\[WhatsApp · ([^\\]]+)\\] ?([\\s\\S]*)")
    private val BLOCK = Regex("<(system-reminder|system_reminder|untrusted[a-z0-9_-]*|[a-z][a-z0-9]*_[a-z0-9_]+)>[\\s\\S]*?</\\1>")
    private val INTERNAL_LINE = Regex("^\\[(Execução agendada|Se não houver nada novo|ORDEM DO USUÁRIO|Nova mensagem do usuário recebida|Arquivos anexados|O usuário respondia|Edite esta MESMA página|Se for para mudar a página|Contexto interno|Lembrete do sistema)[^\\n]*$", RegexOption.MULTILINE)
    private val SENDER_KEYS = listOf("pushName", "senderName", "sender_name", "notifyName", "author", "name", "sender", "from", "phone")
    private val TEXT_KEYS = listOf("conversation", "text", "body", "message", "caption", "content")

    fun view(item: ChatItem.User): View = view(item.text)

    fun view(raw: String): View {
        val t = raw.trimStart()
        SELECTION.find(t)?.let { return View.Chip("Selecionado: " + selectionTitle(t)) }
        WEBHOOK.find(t)?.let { m -> return webhookEvent(m.groupValues[1], m.groupValues[2], t) }
        TRIGGER.find(t)?.let { m -> return View.Event("⚡ " + m.groupValues[1].trim(), "", m.groupValues[2].trim().removeSuffix(".")) }
        WA_FLOW.find(t)?.let { m -> return View.Event("WhatsApp", m.groupValues[1].trim(), m.groupValues[2].lineSequence().first().trim().take(300)) }
        val clean = clean(t)
        return if (clean.isBlank()) View.Hidden else View.Text(clean)
    }

    /** Texto visível (para prévias, exportação e notificações). null = mensagem só interna. */
    fun visibleText(raw: String): String? = when (val v = view(raw)) {
        is View.Text -> v.text
        is View.Chip -> v.label
        is View.Event -> v.line()
        View.Hidden -> null
    }

    /** Resultado de passo visível (o resumo cru da compactação não aparece). */
    fun stepResult(tool: String, result: String): String = if (tool == "compact") COMPACT_NOTE else clean(result)

    fun clean(text: String): String = text.replace(BLOCK, "").replace(INTERNAL_LINE, "").replace(Regex("\\n{3,}"), "\n\n").trim()

    private fun selectionTitle(t: String): String {
        val first = t.lineSequence().first()
        val q = first.indexOf("\": ")
        val after = if (q >= 0) first.substring(q + 3) else first.substringAfter("]").substringAfter(":", first.substringAfter("]"))
        return after.substringBefore(" — ").trim().ifBlank { "item" }.take(120)
    }

    private fun webhookEvent(name: String, slug: String, t: String): View.Event {
        val source = if ((name + slug).contains("whats", true)) "WhatsApp" else name.trim()
        val payloads = Regex("<webhook_events>([\\s\\S]*?)</webhook_events>").find(t)?.groupValues?.get(1).orEmpty()
            .replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")
            .lines().mapNotNull { l -> runCatching { Json.parseToJsonElement(l.trim()) as? JsonObject }.getOrNull() }
        val last = payloads.lastOrNull()?.let { it["payload"] ?: it }
        val sender = last?.let { find(it, SENDER_KEYS) }.orEmpty().take(60)
        val text = last?.let { find(it, TEXT_KEYS) }.orEmpty().take(300)
        val more = if (payloads.size > 1) " (+${payloads.size - 1})" else ""
        return View.Event(source, sender, (text.ifBlank { "novo evento" }) + more)
    }

    /** Primeiro valor de texto com uma das chaves, em largura (pula ids/números puros quando procura texto). */
    private fun find(el: JsonElement, keys: List<String>): String? {
        var level = listOf(el)
        repeat(5) {
            for (k in keys) level.forEach { e ->
                ((e as? JsonObject)?.get(k) as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.trim()?.takeIf { it.isNotBlank() }?.let { return it }
            }
            level = level.flatMap { e -> when (e) { is JsonObject -> e.values.toList(); is JsonArray -> e.toList(); else -> emptyList() } }
            if (level.isEmpty()) return null
        }
        return null
    }
}
