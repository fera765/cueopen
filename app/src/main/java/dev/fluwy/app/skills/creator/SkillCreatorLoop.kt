package dev.fluwy.app.skills.creator

import dev.fluwy.app.skills.SkillRepository
import java.io.File

/** Andamento do fluxo, para o cartão de progresso no chat. */
sealed class CreatorProgress {
    object Planning : CreatorProgress()
    data class Planned(val name: String, val useCases: List<String>) : CreatorProgress()
    data class Generated(val round: Int, val files: List<String>) : CreatorProgress()
    data class CasesReady(val positive: Int, val negative: Int) : CreatorProgress()
    data class Evaluating(val round: Int, val done: Int, val total: Int) : CreatorProgress()
    data class Scored(val score: RoundScore) : CreatorProgress()
    data class Revising(val round: Int) : CreatorProgress()
}

sealed class CreatorOutcome {
    abstract val rounds: List<RoundScore>
    /** Passou em todos os casos e foi instalada (ativa). */
    data class Installed(val name: String, override val rounds: List<RoundScore>) : CreatorOutcome()
    /** Não passou no limite: salva como rascunho desativado. */
    data class Draft(val name: String?, override val rounds: List<RoundScore>, val failures: List<CaseResult>, val reason: String) : CreatorOutcome()
    data class Failed(val reason: String, override val rounds: List<RoundScore> = emptyList()) : CreatorOutcome()
}

/**
 * Orquestra planejar → gerar → avaliar (contexto separado) → revisar, até passar em tudo, [maxRounds] ou o orçamento de
 * tokens. Sem Android: testável com um [CreatorModel] fake.
 */
class SkillCreatorLoop(
    private val model: CreatorModel,
    private val repo: SkillRepository,
    private val draftDir: File,
    private val agentSystem: String,
    private val maxRounds: Int = 5,
    tokenBudget: Long = 600_000,
    private val onProgress: (CreatorProgress) -> Unit = {},
) {
    private val meter = TokenMeter(tokenBudget)
    val tokensUsed get() = meter.used

    /** [seed] = rascunho salvo numa pausa: retoma a partir dele (sem planejar/gerar de novo) quando é válido. */
    suspend fun run(request: String, seed: Map<String, String>? = null): CreatorOutcome {
        val others = repo.enabled().map { "${it.name}: ${it.description.take(160)}" }
        val gen = SkillGenerator(model, meter)
        val seedName = seed?.get("SKILL.md")?.let { dev.fluwy.app.skills.SkillFrontmatter.parse(it).name }?.takeIf { n -> SkillGenerator.validate(seed, n).isEmpty() }
        val plan: SkillPlan
        var files: Map<String, String>
        if (seed != null && seedName != null) {
            plan = SkillPlan(seedName, "", emptyList(), emptyList(), "")
            files = seed
        } else {
            onProgress(CreatorProgress.Planning)
            plan = SkillPlanner(model, meter).plan(request, repo.skills.value.map { it.name })
            onProgress(CreatorProgress.Planned(plan.name, plan.useCases))
            files = gen.generate(request, plan)
        }
        val invalid = SkillGenerator.validate(files, plan.name)
        if (invalid.isNotEmpty()) return CreatorOutcome.Failed("A skill gerada não passou na validação: " + invalid.joinToString("; "))
        SkillGenerator.writeDraft(draftDir, files)
        onProgress(CreatorProgress.Generated(1, files.keys.sorted()))

        val eval = SkillEvaluator(model, meter, agentSystem, others)
        val cases = eval.cases(request, files)
        if (cases.count { it.shouldTrigger } == 0) return saveDraft(files, emptyList(), emptyList(), "Não consegui criar casos de teste válidos.")
        onProgress(CreatorProgress.CasesReady(cases.count { it.shouldTrigger }, cases.count { !it.shouldTrigger }))

        val rounds = mutableListOf<RoundScore>()
        for (round in 1..maxRounds) {
            val score = eval.evaluate(round, files, cases) { d, t -> onProgress(CreatorProgress.Evaluating(round, d, t)) }
            rounds += score
            onProgress(CreatorProgress.Scored(score))
            if (score.allPassed) {
                val name = repo.installGenerated(files, enabled = true) ?: return CreatorOutcome.Failed("Não consegui gravar a skill na biblioteca.", rounds)
                return CreatorOutcome.Installed(name, rounds)
            }
            if (round == maxRounds) break
            if (meter.exhausted) return saveDraft(files, rounds, score.results.filter { !it.pass }, "Orçamento de tokens esgotado.")
            onProgress(CreatorProgress.Revising(round + 1))
            files = gen.revise(request, plan.name, files, score.label, failureText(score))
            SkillGenerator.writeDraft(draftDir, files)
            onProgress(CreatorProgress.Generated(round + 1, files.keys.sorted()))
        }
        return saveDraft(files, rounds, rounds.last().results.filter { !it.pass }, "Limite de $maxRounds rodadas sem passar em todos os casos.")
    }

    private fun saveDraft(files: Map<String, String>, rounds: List<RoundScore>, failures: List<CaseResult>, reason: String): CreatorOutcome =
        CreatorOutcome.Draft(repo.installGenerated(files, enabled = false), rounds, failures, reason)

    companion object {
        fun failureText(score: RoundScore): String = score.results.filter { !it.pass }.joinToString("\n\n") { r ->
            (if (r.case.shouldTrigger) "[execução] " else "[não devia acionar] ") + r.case.prompt.take(400) +
                (if (r.case.criteria.isEmpty()) "" else "\nCritérios: " + r.case.criteria.joinToString("; ")) + "\nMotivo: " + r.reason.take(300)
        }
    }
}
