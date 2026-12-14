package dev.fluwy.app.skills.creator

import dev.fluwy.app.skills.SkillFrontmatter
import dev.fluwy.app.skills.SkillRepository
import java.io.File
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/** Andamento do fluxo, para o cartão de progresso no chat. */
sealed class CreatorProgress {
    object Planning : CreatorProgress()
    data class Planned(val name: String, val useCases: List<String>) : CreatorProgress()
    data class CasesReady(val positive: Int, val negative: Int) : CreatorProgress()
    data class Baseline(val score: RoundScore) : CreatorProgress()
    data class Generated(val round: Int, val files: List<String>) : CreatorProgress()
    data class Evaluating(val round: Int, val done: Int, val total: Int) : CreatorProgress()
    data class Scored(val score: RoundScore) : CreatorProgress()
    data class Revising(val round: Int, val descriptionOnly: Boolean) : CreatorProgress()
}

sealed class CreatorOutcome {
    abstract val rounds: List<RoundScore>
    /** Falta informação essencial: perguntar ao usuário (ask_question) antes de gerar. */
    data class NeedsInfo(val questions: List<String>) : CreatorOutcome() { override val rounds = emptyList<RoundScore>() }
    /** Passou em todos os casos e foi instalada (ativa). */
    data class Installed(val name: String, override val rounds: List<RoundScore>) : CreatorOutcome()
    /** Não passou no limite: salva como rascunho desativado. */
    data class Draft(val name: String?, override val rounds: List<RoundScore>, val failures: List<CaseResult>, val reason: String) : CreatorOutcome()
    data class Failed(val reason: String, override val rounds: List<RoundScore> = emptyList()) : CreatorOutcome()
}

/**
 * Processo do skill-creator da Anthropic, sem Android (testável com [CreatorModel] fake):
 * capturar a intenção (perguntas só se faltar o essencial) → evals primeiro (devem/não devem acionar) → linha de base
 * SEM a skill → skill mínima que resolve os evals → avaliar em contexto separado → iterar pelas falhas (corpo ou só a
 * description) → instalar com `evals/evals.json`. Para cedo ao passar em tudo; respeita [maxRounds] e o orçamento.
 */
class SkillCreatorLoop(
    private val model: CreatorModel,
    private val repo: SkillRepository,
    private val draftDir: File,
    private val agentSystem: String,
    private val sessionId: String? = null,
    private val maxRounds: Int = 3,
    tokenBudget: Long = 600_000,
    private val concurrency: Int = SkillEvaluator.CONCURRENCY,
    private val onProgress: (CreatorProgress) -> Unit = {},
) {
    private val meter = TokenMeter(tokenBudget)
    val tokensUsed get() = meter.used

    /**
     * [seed] = rascunho salvo numa pausa (retoma sem planejar/gerar; os evals vêm de `evals/evals.json`).
     * [allowQuestions] = pode parar com [CreatorOutcome.NeedsInfo] antes de gerar.
     */
    suspend fun run(request: String, seed: Map<String, String>? = null, allowQuestions: Boolean = false): CreatorOutcome {
        val others = repo.enabled().map { "${it.name}: ${it.description.take(160)}" }
        val gen = SkillGenerator(model, meter)
        val eval = SkillEvaluator(model, meter, agentSystem, others, concurrency)
        val seedName = seed?.get("SKILL.md")?.let { SkillFrontmatter.parse(it).name }?.takeIf { n -> SkillGenerator.validate(seed, n).isEmpty() }
        var files: Map<String, String>
        val name: String
        var cases: List<TestCase>
        var baseline: RoundScore? = null
        var needBaseline = false
        if (seed != null && seedName != null) {
            name = seedName
            files = seed
            cases = SkillEvals.decode(seed[SkillEvals.PATH])
            if (cases.none { it.shouldTrigger }) {
                val fm = SkillFrontmatter.parse(seed.getValue("SKILL.md"))
                cases = eval.cases(request, SkillPlan(name, fm.description, emptyList(), emptyList(), fm.body.take(3_000)))
            }
        } else {
            onProgress(CreatorProgress.Planning)
            val plan = SkillPlanner(model, meter).plan(request, repo.skills.value.map { it.name }, allowQuestions)
            if (plan.questions.isNotEmpty()) return CreatorOutcome.NeedsInfo(plan.questions)
            onProgress(CreatorProgress.Planned(plan.name, plan.useCases))
            name = plan.name
            // Evals primeiro: os casos existem antes da skill.
            cases = eval.cases(request, plan)
            if (cases.none { it.shouldTrigger }) return CreatorOutcome.Failed("Não consegui criar casos de teste válidos.")
            onProgress(CreatorProgress.CasesReady(cases.count { it.shouldTrigger }, cases.count { !it.shouldTrigger }))
            files = gen.generate(request, plan, cases)
            needBaseline = true
        }
        files = withEvals(files, name, cases)
        val invalid = SkillGenerator.validate(files, name)
        if (invalid.isNotEmpty()) return CreatorOutcome.Failed("A skill gerada não passou na validação: " + invalid.joinToString("; "))
        SkillGenerator.writeDraft(draftDir, files)
        onProgress(CreatorProgress.Generated(1, files.keys.sorted()))
        if (cases.none { it.shouldTrigger }) return saveDraft(files, emptyList(), emptyList(), "Não consegui criar casos de teste válidos.")

        val rounds = mutableListOf<RoundScore>()
        for (round in 1..maxRounds) {
            val current = files
            // Como na Anthropic: com skill e sem skill rodam em paralelo na mesma rodada.
            val score = coroutineScope {
                val base = if (needBaseline && baseline == null) async { eval.evaluate(0, null, cases) } else null
                val withSkill = async { eval.evaluate(round, current, cases) { d, t -> onProgress(CreatorProgress.Evaluating(round, d, t)) } }
                base?.await()?.let { baseline = it; onProgress(CreatorProgress.Baseline(it)) }
                withSkill.await().copy(baseline = baseline)
            }
            rounds += score
            SkillWorkspace.saveIteration(draftDir, round, name, score)
            onProgress(CreatorProgress.Scored(score))
            if (score.allPassed) {
                val installed = repo.installGenerated(files, enabled = true, sessionId = sessionId) ?: return CreatorOutcome.Failed("Não consegui gravar a skill na biblioteca.", rounds)
                return CreatorOutcome.Installed(installed, rounds)
            }
            if (round == maxRounds) break
            if (meter.exhausted) return saveDraft(files, rounds, score.results.filter { !it.pass }, "Orçamento de tokens esgotado.")
            files = withEvals(improve(gen, eval, request, name, files, score, cases, round), name, cases)
            SkillGenerator.writeDraft(draftDir, files)
            onProgress(CreatorProgress.Generated(round + 1, files.keys.sorted()))
        }
        return saveDraft(files, rounds, rounds.last().results.filter { !it.pass }, "Limite de $maxRounds rodadas sem passar em todos os casos.")
    }

    /** Só falhas de acionamento → otimiza a description; senão revisa o corpo a partir das falhas observadas. */
    private suspend fun improve(gen: SkillGenerator, eval: SkillEvaluator, request: String, name: String, files: Map<String, String>, score: RoundScore, cases: List<TestCase>, round: Int): Map<String, String> {
        val fails = score.results.filter { !it.pass }
        val descOnly = fails.isNotEmpty() && fails.all { it.triggerFailure }
        onProgress(CreatorProgress.Revising(round + 1, descOnly))
        return if (descOnly) optimizeDescription(gen, eval, name, files, cases)
        else gen.revise(request, name, SkillEvals.skillOnly(files), score.label, failureText(score))
    }

    /** Só falhas de acionamento → loop de otimização da description com trigger evals treino/teste (run_loop.py). */
    private suspend fun optimizeDescription(gen: SkillGenerator, eval: SkillEvaluator, name: String, files: Map<String, String>, cases: List<TestCase>): Map<String, String> =
        DescriptionOptimizer(
            trigger = { d, q -> !meter.exhausted && eval.triggers(name, d, q) },
            improve = { cur, fails, train -> gen.optimizeDescription(name, cur, fails, train) },
            concurrency = concurrency,
        ).run(files, cases).best.files

    private fun saveDraft(files: Map<String, String>, rounds: List<RoundScore>, failures: List<CaseResult>, reason: String): CreatorOutcome =
        CreatorOutcome.Draft(repo.installGenerated(files, enabled = false, sessionId = sessionId), rounds, failures, reason)

    companion object {
        fun withEvals(files: Map<String, String>, name: String, cases: List<TestCase>): Map<String, String> =
            if (cases.isEmpty()) files else SkillEvals.skillOnly(files) + (SkillEvals.PATH to SkillEvals.encode(name, cases))

        fun failureText(score: RoundScore): String = score.results.filter { !it.pass }.joinToString("\n\n") { r ->
            (if (r.case.shouldTrigger) (if (r.triggerFailure) "[não acionou] " else "[execução] ") else "[não devia acionar] ") + r.case.prompt.take(400) +
                (if (r.case.criteria.isEmpty()) "" else "\nCritérios: " + r.case.criteria.joinToString("; ")) + "\nMotivo: " + r.reason.take(300)
        }
    }
}
