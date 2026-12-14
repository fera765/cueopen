package dev.fluwy.app.agent

import dev.fluwy.app.data.ChatItem
import dev.fluwy.app.data.ScopeGrant
import dev.fluwy.app.data.now

/**
 * Concessões de escopo do especialista/worker: o worker PEDE (request_tools → [requestExpansion]) e o
 * pai/usuário DECIDE no card. A concessão só é aplicada com aprovação humana ([approveExpansion] chama
 * SpecialistScope.grant com humanApproved=true); o modelo nunca se auto-concede. Tudo fica auditado em
 * [dev.fluwy.app.data.Session.scopeGrants] e persistido em grantedGroups/grantedTools.
 */

/** Cria o card de pedido de ampliação de escopo (ExpansionRequest) no chat do worker e espelha no orquestrador. */
internal fun AgentRunner.requestExpansion(sessionId: String, group: String?, tool: String?, reason: String): String {
    val g = group?.trim()?.ifBlank { null }
    val t = tool?.trim()?.ifBlank { null }
    if (g == null && t == null)
        return "Informe ao menos um grupo (group) ou uma ferramenta (tool) para pedir a ampliação de escopo."
    if (g != null && g.lowercase() in SpecialistScope.NEVER_GROUPS)
        return "O grupo \"$g\" nunca pode ser concedido a um especialista (gerar agentes, auto-modificação, criar skills, app). Siga sem ele."
    val req = ChatItem.ExpansionRequest(sessionId = sessionId, group = g, tool = t, reason = reason.trim())
    store.addItem(sessionId, req)
    // Worker: o card vai também para o orquestrador (a conversa do usuário), que decide.
    WorkerApprovals.parentOf(sessionId)?.let { parent -> store.addItem(parent, req) }
    runCatching {
        dev.fluwy.app.diag.ActivityLog.write("escopo", "Pedido de ampliação: " + listOfNotNull(g?.let { "grupo $it" }, t?.let { "ferramenta $it" }).joinToString(", "), sessionId)
    }
    return "Pedido de ampliação de escopo registrado para o usuário decidir. Nada foi concedido ainda: continue com as ferramentas que você já tem."
}

/**
 * Aplica uma concessão de escopo com aprovação HUMANA (vinda do card). Grava grantedGroups/grantedTools e
 * um registro de auditoria em scopeGrants na sessão, marca o pedido como aprovado e ignora grupos proibidos
 * (NEVER_GROUPS). O modelo nunca chega aqui sozinho: [approvedBy] identifica a pessoa que aprovou.
 */
internal fun AgentRunner.approveExpansion(sessionId: String, requestId: String, approvedBy: String): String {
    val session = store.session(sessionId) ?: return "Sessão não encontrada."
    val req = session.items.filterIsInstance<ChatItem.ExpansionRequest>().firstOrNull { it.id == requestId }
        ?: return "Pedido de ampliação não encontrado."
    // Valida o grupo exatamente como SpecialistScope.grant: fora de NEVER_GROUPS e dentro dos grupos conhecidos.
    val g = req.group?.trim()?.lowercase()?.takeIf { it.isNotEmpty() && it !in SpecialistScope.NEVER_GROUPS && it in ToolContextPlanner.GROUPS }
    val t = req.tool?.trim()?.takeIf { it.isNotEmpty() }
    // Honra a regra pura: concessão só com aprovação humana registrada (não altera nada se nada for concedível).
    val scope = specialistToolScope(session)
    if (scope != null) SpecialistScope.grant(scope, SpecialistScope.ExpansionRequest(req.group, req.tool, req.reason), humanApproved = true)
    if (g == null && t == null) {
        store.replaceItem(sessionId, req.copy(state = "approved"))
        return "Nada a conceder (grupo proibido ou vazio): o escopo do especialista permanece o mesmo."
    }
    store.editSession(sessionId) { s ->
        s.copy(
            grantedGroups = if (g != null && g !in s.grantedGroups) s.grantedGroups + g else s.grantedGroups,
            grantedTools = if (t != null && t !in s.grantedTools) s.grantedTools + t else s.grantedTools,
            scopeGrants = s.scopeGrants + ScopeGrant(at = now(), by = approvedBy, group = g, tool = t, reason = req.reason),
        )
    }
    store.replaceItem(sessionId, req.copy(state = "approved"))
    runCatching {
        dev.fluwy.app.diag.ActivityLog.write("escopo", "Escopo ampliado por $approvedBy: " + listOfNotNull(g?.let { "grupo $it" }, t?.let { "ferramenta $it" }).joinToString(", "), sessionId)
        dev.fluwy.app.diag.ErrorLog.log("escopo", "Concessão aprovada por $approvedBy em $sessionId: grupo=$g tool=$t", sessionId, "request_tools")
    }
    return "Escopo ampliado: " + listOfNotNull(g?.let { "grupo \"$it\"" }, t?.let { "ferramenta \"$it\"" }).joinToString(" e ") + " agora disponível para o especialista."
}
