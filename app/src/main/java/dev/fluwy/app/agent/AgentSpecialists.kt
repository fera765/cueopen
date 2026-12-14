package dev.fluwy.app.agent

import dev.fluwy.app.data.ChatItem
import dev.fluwy.app.data.StepStatus
import dev.fluwy.app.skills.creator.OpenRouterCreatorModel
import dev.fluwy.app.skills.creator.QuickSkillFactory
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.withPermit

/**
 * "Exército de especialistas" e seções: para cada papel, reaproveita uma skill instalada que sirva ou cria a skill
 * completa no modo rápido do skill-creator ([QuickSkillFactory]). Cada papel vira uma pílula no chat com o resultado.
 * Devolve papel → nome da skill (null quando não deu para obter).
 */
internal suspend fun AgentRunner.ensureSpecialistSkills(sessionId: String, roles: List<Pair<String, String>>, maxNew: Int? = null): Map<String, String?> {
    if (roles.isEmpty()) return emptyMap()
    val app = dev.fluwy.app.FluwyApp.instance
    val cfg = store.settings
    val factory = QuickSkillFactory(OpenRouterCreatorModel(app.llm, sessionId), app.skills, tokenBudget = 120_000L * SpecialistScope.concurrency(cfg.armyConcurrency), sessionId = sessionId)
    val cap = maxNew ?: SpecialistScope.maxNewSkills(cfg.armyMaxNewSkills)
    val created = java.util.concurrent.atomic.AtomicInteger(0)
    val unique = roles.filter { it.first.isNotBlank() }.distinctBy { it.first }
    // Fila com concorrência limitada (padrão 3 no celular): dezenas de papéis sem perder nenhum; ordem do resultado = ordem pedida.
    val sem = kotlinx.coroutines.sync.Semaphore(SpecialistScope.concurrency(cfg.armyConcurrency))
    val steps = unique.map { (role, _) -> ChatItem.Step(tool = "skill_create", title = "Especialista · $role", args = "na fila", status = StepStatus.RUNNING).also { store.addItem(sessionId, it) } }
    val results = kotlinx.coroutines.coroutineScope {
        unique.mapIndexed { i, (role, task) -> async {
            sem.withPermit {
                store.replaceItem(sessionId, steps[i].copy(args = "preparando skill"))
                val r = runCatching { factory.ensure(role, task, reserve = { created.incrementAndGet() <= cap }) }
                    .getOrElse { QuickSkillFactory.Result.Failed(it.message ?: "falha") }
                store.replaceItem(sessionId, stepFor(steps[i], role, r))
                role to r.name
            }
        } }.awaitAll()
    }
    return LinkedHashMap<String, String?>().apply { results.forEach { (k, v) -> put(k, v) } }
}

private fun AgentRunner.stepFor(step: ChatItem.Step, role: String, r: QuickSkillFactory.Result): ChatItem.Step = when (r) {
    is QuickSkillFactory.Result.Reused -> step.copy(title = "Especialista · $role → skill ${r.name} (reutilizada)", args = r.name,
        result = "Skill instalada reaproveitada: ${r.name}", status = StepStatus.OK)
    is QuickSkillFactory.Result.Created -> step.copy(title = "Especialista · $role → skill ${r.name} (criada)", args = r.name,
        result = "Skill criada e instalada (modo rápido, estrutura validada):\n" + r.files.joinToString("\n") { "- /root/skills/${r.name}/$it" }, status = StepStatus.OK)
    is QuickSkillFactory.Result.Failed -> step.copy(title = "Especialista · $role — sem skill", args = role, result = r.reason, status = StepStatus.ERROR)
        .also { runCatching { dev.fluwy.app.diag.ErrorLog.log("especialistas", "$role: ${r.reason}", null, "skill_create") } }
}

/**
 * Escopo de ferramentas do especialista desta sessão (null no chat comum): derivado da skill dele
 * (`allowed-tools` declarado ou categoria) + núcleo + controle, com concessões já aprovadas pelo
 * pai/usuário. Quem monta o catálogo do passo deve intersectar os grupos disponíveis com
 * [SpecialistScope.ToolScope.groups] e filtrar o catálogo final com [SpecialistScope.visibleTools],
 * para a ferramenta fora do escopo nem aparecer (inclusive no tools_search).
 */
internal fun AgentRunner.specialistToolScope(
    session: dev.fluwy.app.data.Session,
    grantedGroups: Set<String> = session.grantedGroups.toSet(),
    grantedTools: Set<String> = session.grantedTools.toSet(),
): SpecialistScope.ToolScope? {
    if (!SpecialistScope.isSpecialist(session)) return null
    val pkg = SpecialistScope.skillOf(session)
        ?.let { dev.fluwy.app.FluwyApp.instance.skills.find(it) }
        ?.takeIf { it.enabled && it.valid }
    return SpecialistScope.toolScope(
        session,
        skillAllowedTools = pkg?.allowedTools.orEmpty(),
        skillCategory = pkg?.metadata?.get("categoria") ?: pkg?.metadata?.get("category"),
        grantedGroups = grantedGroups,
        grantedTools = grantedTools,
    )
}

/** Instruções da skill pré-carregadas no 1º pedido do especialista (contexto próprio, divulgação progressiva). */
internal fun AgentRunner.specialistPreamble(skill: String): String {
    val pkg = dev.fluwy.app.FluwyApp.instance.skills.find(skill)?.takeIf { it.enabled && it.valid } ?: return ""
    return dev.fluwy.app.prompts.Prompts.render("army.specialist", mapOf("skill" to skill)) + "\n\n" +
        dev.fluwy.app.prompts.Prompts.render("skills.load", dev.fluwy.app.skills.SkillLoader.vars(pkg))
}
