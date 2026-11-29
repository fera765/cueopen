package dev.fluwy.app.agent

import dev.fluwy.app.data.ChatItem
import dev.fluwy.app.data.StepStatus
import dev.fluwy.app.skills.creator.OpenRouterCreatorModel
import dev.fluwy.app.skills.creator.QuickSkillFactory

/**
 * "Exército de especialistas" e seções: para cada papel, reaproveita uma skill instalada que sirva ou cria a skill
 * completa no modo rápido do skill-creator ([QuickSkillFactory]). Cada papel vira uma pílula no chat com o resultado.
 * Devolve papel → nome da skill (null quando não deu para obter).
 */
internal suspend fun AgentRunner.ensureSpecialistSkills(sessionId: String, roles: List<Pair<String, String>>, maxNew: Int = 4): Map<String, String?> {
    if (roles.isEmpty()) return emptyMap()
    val app = dev.fluwy.app.FluwyApp.instance
    val factory = QuickSkillFactory(OpenRouterCreatorModel(app.llm, sessionId), app.skills)
    var createdCount = 0
    val out = LinkedHashMap<String, String?>()
    for ((role, task) in roles) {
        if (role.isBlank() || out.containsKey(role)) continue
        var step = ChatItem.Step(tool = "skill_create", title = "Especialista · $role", args = "preparando skill", status = StepStatus.RUNNING)
        store.addItem(sessionId, step)
        val r = factory.ensure(role, task, allowCreate = createdCount < maxNew)
        if (r is QuickSkillFactory.Result.Created) createdCount++
        out[role] = r.name
        step = when (r) {
            is QuickSkillFactory.Result.Reused -> step.copy(title = "Especialista · $role → skill ${r.name} (reutilizada)", args = r.name,
                result = "Skill instalada reaproveitada: ${r.name}", status = StepStatus.OK)
            is QuickSkillFactory.Result.Created -> step.copy(title = "Especialista · $role → skill ${r.name} (criada)", args = r.name,
                result = "Skill criada e instalada (modo rápido, validada):\n" + r.files.joinToString("\n") { "- /root/skills/${r.name}/$it" }, status = StepStatus.OK)
            is QuickSkillFactory.Result.Failed -> step.copy(title = "Especialista · $role — sem skill", args = role,
                result = r.reason, status = StepStatus.ERROR).also { runCatching { dev.fluwy.app.diag.ErrorLog.log("especialistas", "$role: ${r.reason}", sessionId, "skill_create") } }
        }
        store.replaceItem(sessionId, step)
    }
    return out
}

/** Instruções da skill pré-carregadas no 1º pedido do especialista (contexto próprio, divulgação progressiva). */
internal fun AgentRunner.specialistPreamble(skill: String): String {
    val pkg = dev.fluwy.app.FluwyApp.instance.skills.find(skill)?.takeIf { it.enabled && it.valid } ?: return ""
    return dev.fluwy.app.prompts.Prompts.render("army.specialist", mapOf("skill" to skill)) + "\n\n" +
        dev.fluwy.app.prompts.Prompts.render("skills.load", dev.fluwy.app.skills.SkillLoader.vars(pkg))
}
