package dev.fluwy.app.agent

import dev.fluwy.app.prompts.Prompts
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Aplica o [EditTargetGuard] às ferramentas de salvar/criar quando o chat é de edição de um único item. */
internal fun AgentRunner.editTargetDecision(sessionId: String, tool: String, a: JsonObject): EditTargetGuard.Decision {
    val target = store.session(sessionId)?.editTarget ?: return EditTargetGuard.Decision.Allow
    val args = a.mapValues { (it.value as? JsonPrimitive)?.contentOrNull ?: it.value.toString() }
    return EditTargetGuard.check(target, tool, args) { id ->
        when (target.kind) {
            EditTargetGuard.WEBAPI -> dev.fluwy.app.browser.WebApiHub.find(ctx, id) != null
            EditTargetGuard.WEBHOOK -> dev.fluwy.app.webhooks.WebhookHub.find(ctx, id) != null
            else -> false
        }
    }
}

internal fun editTargetRefusal(d: EditTargetGuard.Decision.Refuse): String = Prompts.render("edit_target.refused", mapOf(
    "kind" to EditTargetGuard.label(d.kind), "target" to d.target, "requested" to d.requested, "op" to d.op))

/** Renomeação do slug no chat de edição: o item novo já foi salvo; apaga o antigo e move o vínculo (sem duplicar). */
internal fun AgentRunner.applyEditRename(sessionId: String, d: EditTargetGuard.Decision.Rename, r: AgentRunner.ToolResult) {
    if (!r.output.startsWith("OK")) return
    store.deleteWebApi(d.from)
    store.editSession(sessionId) { s -> s.copy(editTarget = s.editTarget?.copy(id = d.to), title = "API: " + d.to) }
}
