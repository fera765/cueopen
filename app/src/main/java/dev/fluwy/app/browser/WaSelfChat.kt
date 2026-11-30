package dev.fluwy.app.browser

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * Conversa consigo mesmo ("Você"): o WhatsApp marca tudo como from_me e o JID pode ser @lid (sem número).
 * O script da página já envia `self_chat`/`my_phone`; aqui normalizamos e evitamos loop com o que o próprio agente enviou.
 */
object WaSelfChat {
    private const val MAX = 300
    private val sent = LinkedHashSet<String>()

    /** Ids de mensagens enviadas pelo agente (whatsapp_send_*) — não devem acordar o gatilho. */
    fun rememberSent(id: String?) { if (id.isNullOrBlank()) return; synchronized(sent) { sent += id; while (sent.size > MAX) sent.remove(sent.first()) } }
    fun wasSentByAgent(id: String?): Boolean = !id.isNullOrBlank() && synchronized(sent) { id in sent }

    /** Extrai os ids do resultado de um envio do hub ({"results":[{"id":...}]}). */
    fun rememberFromResult(out: String) {
        Regex("\"id\":\"((?:true|false)_[^\"]+)\"").findAll(out).forEach { rememberSent(it.groupValues[1]) }
    }

    private fun s(o: JsonObject, k: String) = o[k]?.jsonPrimitive?.contentOrNull.orEmpty()

    /** Completa a mensagem do chat próprio: self_chat=true, from_me=true, phone/from = número conectado. */
    fun normalize(m: JsonObject): JsonObject {
        val myPhone = s(m, "my_phone").filter { it.isDigit() }
        val chat = s(m, "chat")
        val self = s(m, "self_chat") == "true" || (myPhone.length >= 6 && chat.substringBefore('@').filter { it.isDigit() } == myPhone && chat.endsWith("@c.us"))
        if (!self) return m
        val extra = mutableMapOf<String, kotlinx.serialization.json.JsonElement>(
            "self_chat" to JsonPrimitive(true), "from_me" to JsonPrimitive(true))
        if (myPhone.isNotEmpty()) { extra["phone"] = JsonPrimitive(myPhone); extra["from"] = JsonPrimitive("$myPhone@c.us") }
        if (s(m, "chat_name").isBlank()) extra["chat_name"] = JsonPrimitive("Você")
        return JsonObject(m + extra)
    }

    fun isSelf(m: JsonObject) = s(m, "self_chat") == "true"
}
