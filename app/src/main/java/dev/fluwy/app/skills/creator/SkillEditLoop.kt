package dev.fluwy.app.skills.creator

import dev.fluwy.app.skills.SkillFrontmatter
import dev.fluwy.app.skills.SkillRepository

sealed class EditOutcome {
    abstract val rounds: List<RoundScore>
    /** Passou nos evals: a skill instalada foi substituída. */
    data class Replaced(val name: String, override val rounds: List<RoundScore>, val diff: String, val summary: String) : EditOutcome()
    /** Não passou: a versão anterior continua instalada. */
    data class Kept(val name: String, override val rounds: List<RoundScore>, val failures: List<CaseResult>, val reason: String, val diff: String) : EditOutcome()
    data class Failed(val reason: String, override val rounds: List<RoundScore> = emptyList()) : EditOutcome()
}

/**
 * Skill-creator em modo edição (sem Android): carrega a skill instalada, junta os evals salvos (`evals/evals.json`)
 * com casos novos do pedido, mede a versão ATUAL como linha de base, aplica mudanças mínimas, revalida, avalia em
 * contexto separado e só substitui a instalada se passar em tudo; senão mantém a anterior.
 */
class SkillEditLoop(
    private val model: CreatorModel,
    private val repo: SkillRepository,
    private val agentSystem: String,
    private val maxRounds: Int = 3,
    tokenBudget: Long = 400_000,
    private val concurrency: Int = SkillEvaluator.CONCURRENCY,
    private val onProgress: (CreatorProgress) -> Unit = {},
) {
    private val meter = TokenMeter(tokenBudget)
    val tokensUsed get() = meter.used

    suspend fun run(skillName: String, request: String): EditOutcome {
        val pkg = repo.find(skillName) ?: return EditOutcome.Failed("A skill \"$skillName\" não existe.")
        val name = pkg.name
        val original = repo.readFiles(name)?.filterKeys { SkillGenerator.safePath(it) }?.takeIf { "SKILL.md" in it } ?: return EditOutcome.Failed("Não consegui ler o SKILL.md de \"$name\".")
        val others = repo.enabled().filter { it.name != name }.map { "${it.name}: ${it.description.take(160)}" }
        val gen = SkillGenerator(model, meter)
        val eval = SkillEvaluator(model, meter, agentSystem, others, concurrency)

        onProgress(CreatorProgress.Planning)
        var existing = SkillEvals.decode(original[SkillEvals.PATH])
        if (existing.none { it.shouldTrigger }) {
            val fm = SkillFrontmatter.parse(original.getValue("SKILL.md"))
            existing = eval.cases(fm.description, SkillPlan(name, fm.description, emptyList(), emptyList(), fm.body.take(3_000)), positive = 5, negative = 2)
        }
        val cases = SkillEvals.clean(existing + eval.editCases(request, original, existing), MAX_POSITIVE, MAX_NEGATIVE)
        if (cases.none { it.shouldTrigger }) return EditOutcome.Failed("Não consegui montar os casos de teste da edição.")
        onProgress(CreatorProgress.CasesReady(cases.count { it.shouldTrigger }, cases.count { !it.shouldTrigger }))
        // Linha de base = versão instalada (com skill anterior x com skill editada).
        val baseline = eval.evaluate(0, original, cases) { _, _ -> }.also { onProgress(CreatorProgress.Baseline(it)) }

        var (files, summary) = gen.edit(request, name, original)
        if (SkillEvals.skillOnly(files) == SkillEvals.skillOnly(original)) return EditOutcome.Failed("O modelo não propôs nenhuma mudança para esse pedido.")
        val rounds = mutableListOf<RoundScore>()
        for (round in 1..maxRounds) {
            files = SkillCreatorLoop.withEvals(files, name, cases)
            val errs = SkillGenerator.validate(files, name)
            if (errs.isNotEmpty()) return EditOutcome.Kept(name, rounds, emptyList(), "A versão editada não passou na validação: " + errs.take(3).joinToString("; "), LineDiff.markdown(original, files))
            onProgress(CreatorProgress.Generated(round, files.keys.sorted()))
            val score = eval.evaluate(round, files, cases) { d, t -> onProgress(CreatorProgress.Evaluating(round, d, t)) }.copy(baseline = baseline)
            rounds += score
            onProgress(CreatorProgress.Scored(score))
            if (score.allPassed) {
                val diff = LineDiff.markdown(original, files)
                if (!repo.replaceFiles(name, files, original.keys - files.keys)) return EditOutcome.Failed("Não consegui gravar a skill editada; a anterior foi mantida.", rounds)
                return EditOutcome.Replaced(name, rounds, diff, summary)
            }
            if (round == maxRounds || meter.exhausted) break
            val fails = score.results.filter { !it.pass }
            val descOnly = fails.all { it.triggerFailure }
            onProgress(CreatorProgress.Revising(round + 1, descOnly))
            files = if (descOnly) gen.optimizeDescription(name, files, SkillCreatorLoop.failureText(score), cases)
            else gen.edit(request, name, files, SkillCreatorLoop.failureText(score)).let { (f, s) -> if (s.isNotBlank()) summary = s; f }
        }
        val reason = if (meter.exhausted) "Orçamento de tokens esgotado." else "Limite de $maxRounds rodadas sem passar em todos os casos."
        return EditOutcome.Kept(name, rounds, rounds.lastOrNull()?.results?.filter { !it.pass }.orEmpty(), reason, LineDiff.markdown(original, files))
    }

    companion object {
        const val MAX_POSITIVE = 12
        const val MAX_NEGATIVE = 4
    }
}
