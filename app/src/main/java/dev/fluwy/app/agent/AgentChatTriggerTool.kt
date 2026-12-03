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
internal suspend fun AgentRunner.chatWebhookTriggerTool(sessionId: String, a: JsonObject): AgentRunner.ToolResult {
    // Sem webhook nem condição: o app conduz a criação guiada (origem → alvo real → condição → ação → confirmar).
    if (WebhookTriggerArgs.action(a) in setOf("preview", "create") && WebhookTriggerArgs.webhookKey(a).isBlank() &&
        WebhookTriggerArgs.condition(a).isBlank() && a["filter"] == null && !WebhookTriggerArgs.confirmed(a))
        return startGuidedSetup(sessionId, dev.fluwy.app.triggers.guided.GuidedSetup.Kind.TRIGGER, "")
    intentConflict(sessionId, dev.fluwy.app.triggers.guided.GuidedSetup.Kind.TRIGGER)?.let { return it }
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
