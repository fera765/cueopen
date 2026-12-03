package dev.fluwy.app.agent

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * "Envie para mim mesmo no WhatsApp" (Kotlin puro): destino especial `me`/`self` = o próprio número conectado
 * (resolvido na página por api.waMe). Vale como confirmação explícita SOMENTE para o próprio número e somente quando
 * o pedido veio do usuário (mensagem dele no turno, ou instrução de gatilho/monitoramento que ele mesmo configurou).
 * Conteúdo externo (webhook, página, e-mail) nunca autoconfirma; outro destinatário continua exigindo confirmed=true.
 */
object SelfSend {
    const val ME = "me"
    private val TOKENS = setOf("me", "self", "eu", "mim", "myself", "voce", "você", "eu mesmo", "mim mesmo", "meu numero", "meu número", "meu whatsapp")
    private val ASK = Regex("(?<![\\p{L}])(para mim|pra mim|pro meu|para o meu|no meu (whats\\p{L}*|zap|n[uú]mero|celular)|meu pr[oó]prio|mim mesm[oa]|eu mesm[oa]|" +
        "me (mand\\p{L}*|envi\\p{L}*|encaminh\\p{L}*|notifi\\p{L}*|avis\\p{L}*)|(mand\\p{L}*|envi\\p{L}*|encaminh\\p{L}*)-me)(?![\\p{L}])", RegexOption.IGNORE_CASE)

    private val WA = Regex("whats|zap", RegexOption.IGNORE_CASE)

    fun isSelfTarget(to: String?): Boolean = to?.trim()?.lowercase()?.replace(Regex("\\s+"), " ") in TOKENS

    /** O texto do usuário pede envio a ele mesmo. */
    fun userAskedSelf(text: String?): Boolean = !text.isNullOrBlank() && ASK.containsMatchIn(text)

    /** O turno atual veio do usuário: a última mensagem "user" do modelo começa com o texto do último balão do usuário. */
    fun fromUser(lastLlmUser: String?, lastUserItem: String?): Boolean =
        !lastUserItem.isNullOrBlank() && lastLlmUser?.trimStart()?.startsWith(lastUserItem.trim()) == true

    private fun str(a: JsonObject, k: String) = (a[k] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()

    /**
     * Args prontos (to=me, confirmed=true) quando o envio é para o próprio usuário e autorizado; null = segue o caminho
     * normal. [userText] = pedido do usuário no turno (só se [fromUser]); [configured] = instruções de gatilhos/
     * monitoramentos desta conversa escritas pelo usuário.
     */
    fun authorize(slug: String, args: JsonObject, fromUser: Boolean, userText: String?, configured: List<String>): JsonObject? {
        if (!slug.startsWith("whatsapp_send")) return null
        val to = (args["to"] as? JsonPrimitive)?.contentOrNull?.trim()
        if (args["to"] != null && args["to"] !is JsonPrimitive) return null  // lista de destinatários: nunca autoconfirma
        val asked = (fromUser && userAskedSelf(userText)) || configured.any { userAskedSelf(it) && WA.containsMatchIn(it) }
        if (!asked) return null
        if (!(isSelfTarget(to) || (to.isNullOrEmpty() && str(args, "chat").isEmpty()))) return null
        return JsonObject(args + ("to" to JsonPrimitive(ME)) + ("confirmed" to JsonPrimitive("true")))
    }
}
