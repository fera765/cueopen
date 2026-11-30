package dev.fluwy.app.skills.creator

import dev.fluwy.app.FluwyApp
import dev.fluwy.app.data.ChatItem
import dev.fluwy.app.data.Session
import dev.fluwy.app.data.StepStatus
import dev.fluwy.app.prompts.Prompts

/**
 * "Editar com IA" e ferramenta `skill_edit`: roda o [SkillEditLoop] no chat (mesma infra de pausa do
 * [SkillCreatorRunner]) e mostra o diff/resumo. O chat de edição é uma [Session] com `skillEditName`.
 */
object SkillEditRunner {
    /** Cria o chat focado na skill: só a mensagem de boas-vindas, nada vai ao modelo até o usuário pedir. */
    fun openChat(skillName: String): String? {
        val app = FluwyApp.instance
        val pkg = app.skills.find(skillName) ?: return null
        val sess = Session(title = "Editar skill: ${pkg.name}", skillEditName = pkg.name, editTarget = dev.fluwy.app.data.EditTarget("skill", pkg.name))
        app.store.upsertSession(sess)
        app.store.addItem(sess.id, ChatItem.Assistant(final = true, text = Prompts.render("skill_editor.welcome",
            mapOf("name" to pkg.name, "description" to pkg.description.take(300)))))
        return sess.id
    }

    fun start(sessionId: String, skillName: String, request: String): Boolean {
        val restart = { start(sessionId, skillName, request) }
        return SkillCreatorRunner.launch(sessionId, "Skill-editor · $skillName", request, restart) { card -> run(sessionId, skillName, request, card) }
    }

    private suspend fun run(sessionId: String, skillName: String, request: String, card: SkillCreatorRunner.ProgressCard) {
        val app = FluwyApp.instance
        val store = app.store
        val loop = SkillEditLoop(OpenRouterCreatorModel(app.llm, sessionId), app.skills, SkillCreatorRunner.agentSystem()) { card.onProgress(it, "") }
        when (val out = loop.run(skillName, request)) {
            is EditOutcome.Replaced -> {
                card.update("substituída", "Substituída: ${out.name}", StepStatus.OK)
                store.addItem(sessionId, ChatItem.Assistant(final = true, text = buildString {
                    append("Skill **${out.name}** atualizada (${out.rounds.last().comparison}; ${out.rounds.last().label}).")
                    if (out.summary.isNotBlank()) append("\n\n").append(out.summary)
                    append("\n\nMudanças:\n").append(out.diff)
                    append("\n\n[Abrir a skill](${SkillCreatorRunner.LINK_PREFIX}${out.name})")
                }))
            }
            is EditOutcome.Kept -> {
                card.update("mantida a anterior", out.reason, StepStatus.ERROR)
                val fails = out.failures.take(6).joinToString("\n") { "- ${it.case.prompt.take(90)} — ${it.reason.take(160)}" }
                store.addItem(sessionId, ChatItem.Assistant(final = true, text = buildString {
                    append("Não substituí a skill **${out.name}**: ${out.reason} A versão anterior continua instalada.")
                    out.rounds.lastOrNull()?.let { append(" Último placar: ${it.label}.") }
                    if (fails.isNotBlank()) append("\n\nFalhas:\n").append(fails)
                    append("\n\nMudanças tentadas:\n").append(out.diff)
                }))
            }
            is EditOutcome.Failed -> {
                card.update("falhou", out.reason, StepStatus.ERROR)
                store.addItem(sessionId, ChatItem.Assistant(final = true, text = "Não editei a skill: ${out.reason}"))
            }
        }
    }
}
