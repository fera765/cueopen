package dev.fluwy.app.agent

import dev.fluwy.app.data.ChatItem
import dev.fluwy.app.data.QuestionOption
import dev.fluwy.app.data.QuestionSpec
import dev.fluwy.app.data.SessionStatus
import dev.fluwy.app.prompts.Prompts
import kotlinx.serialization.json.JsonObject

/**
 * chat_webhook_trigger no chat: escolha do webhook (cartão), prévia com cartão Confirmar/Cancelar e pausa até o
 * usuário responder. Sem a pausa o modelo repetia a prévia sozinho (diag3: 7-8 chamadas seguidas).
 */
internal fun AgentRunner.chatWebhookTriggerTool(sessionId: String, a: JsonObject): AgentRunner.ToolResult {
    chatWebhookAskCard(sessionId, a)?.let { return it }
    val out = chatWebhookTrigger(sessionId, a)
    if (!out.preview) return AgentRunner.ToolResult(out.text)
    if (ChatTriggerPending.markShown(sessionId, out.summary)) {
        val q = QuestionSpec(Prompts.render("webhook.trigger_confirm_question", mapOf("summary" to out.summary)), "Gatilho", listOf(
            QuestionOption("Confirmar", Prompts.render("webhook.trigger_confirm_yes")),
            QuestionOption("Ajustar", Prompts.render("webhook.trigger_confirm_edit")),
            QuestionOption("Cancelar", Prompts.render("webhook.trigger_confirm_no"))))
        store.addItem(sessionId, ChatItem.Question(questions = listOf(q)))
    }
    return AgentRunner.ToolResult(out.text, SessionStatus.WAITING_USER)
}
