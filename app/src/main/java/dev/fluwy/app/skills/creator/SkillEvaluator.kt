package dev.fluwy.app.skills.creator

import dev.fluwy.app.prompts.Prompts
import dev.fluwy.app.skills.SkillFrontmatter
import dev.fluwy.app.skills.SkillPackage
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** [triggerFailure] = falhou no acionamento (corrige-se pela description, não pelo corpo). */
data class CaseResult(val case: TestCase, val pass: Boolean, val reason: String, val reused: Boolean = false, val triggerFailure: Boolean = false,
                      val assertions: List<AssertionResult> = emptyList())

/** Placar de uma rodada: positivos (execução + avaliador) e negativos (acionamento). */
data class RoundScore(val round: Int, val results: List<CaseResult>, val baseline: RoundScore? = null) {
    val positives get() = results.filter { it.case.shouldTrigger }
    val negatives get() = results.filter { !it.case.shouldTrigger }
    val passed get() = positives.count { it.pass }
    val triggerPassed get() = negatives.count { it.pass }
    val allPassed get() = results.isNotEmpty() && results.all { it.pass }
    val reusedCount get() = results.count { it.reused }
    /** Benchmark Anthropic: assertions dos positivos com a skill × linha de base (sem skill ou versão anterior). */
    fun benchmark(skillName: String = ""): Benchmark = Benchmark(skillName, runs(Benchmark.WITH) + (baseline?.runs(Benchmark.WITHOUT) ?: emptyList()))
    private fun runs(config: String) = positives.mapIndexed { i, r ->
        BenchmarkRun(i + 1, r.case.prompt.take(40), config, 1, r.assertions.ifEmpty { listOf(AssertionResult("Resposta atende ao pedido", r.pass, r.reason)) })
    }
    /** Pass rate das assertions com a skill (a "nota" é derivada dele: 100% = 10/10). */
    val passRate get() = benchmark().withSkill.mean
    val label get() = "pass rate ${Math.round(passRate * 100)}% ($passed/${positives.size} casos) · não acionar ${triggerPassed}/${negatives.size}"
    /** "pass rate 100% (linha de base 40%, +60 pp)". */
    val comparison get() = benchmark().label
}

/**
 * Avaliação em CONTEXTO SEPARADO (padrão do skill-creator da Anthropic): cada caso roda numa chamada isolada, sem o
 * histórico do chat, com o system do agente geral + a skill como `skill_load` devolveria; outra chamada (avaliador)
 * julga com rubrica objetiva. Acionamento: só name + description. Linha de base: o mesmo caso SEM a skill (ou com a
 * versão anterior, no modo edição).
 *
 * Rápido: casos em paralelo com no máximo [concurrency] chamadas; um caso que passou não roda de novo enquanto a parte
 * que ele testa não mudar (acionamento → name+description; execução → arquivos da skill sem evals/).
 */
class SkillEvaluator(
    private val model: CreatorModel,
    private val meter: TokenMeter,
    private val agentSystem: String,
    private val otherSkills: List<String> = emptyList(),
    private val concurrency: Int = CONCURRENCY,
) {
    private val passedTrigger = ConcurrentHashMap<String, CaseResult>()
    private val passedRun = ConcurrentHashMap<String, CaseResult>()
    /** Um limite só para todas as avaliações (com e sem skill rodam em paralelo e dividem as vagas). */
    private val sem = Semaphore(concurrency.coerceAtLeast(1))

    /** Evals ANTES da skill: casos a partir do pedido e do plano (inclui casos que não devem acionar). */
    suspend fun cases(request: String, plan: SkillPlan, positive: Int = POSITIVE, negative: Int = NEGATIVE): List<TestCase> {
        val r = model.complete(null, Prompts.render("skill_creator.cases", mapOf("name" to plan.name, "description" to plan.description, "request" to request,
            "plan" to plan.raw.take(4_000), "positive" to positive, "negative" to negative)), 6_000, json = true)
        meter.add(r.tokens)
        return SkillEvals.clean(SkillEvals.decode(r.text), positive, negative)
    }

    /** Modo edição: casos novos que cobrem o pedido de mudança (somam-se aos evals salvos da skill). */
    suspend fun editCases(request: String, files: Map<String, String>, existing: List<TestCase>, positive: Int = EDIT_POSITIVE, negative: Int = 1): List<TestCase> {
        val fm = SkillFrontmatter.parse(files["SKILL.md"].orEmpty())
        val r = model.complete(null, Prompts.render("skill_creator.edit_cases", mapOf("name" to fm.name, "description" to fm.description, "request" to request,
            "existing" to existing.joinToString("\n") { "- " + it.prompt.take(160) }.ifBlank { "(nenhum)" }, "positive" to positive, "negative" to negative)), 4_000, json = true)
        meter.add(r.tokens)
        return SkillEvals.clean(SkillEvals.decode(r.text), positive, negative)
    }

    /** [files] = null → linha de base sem skill (só os positivos, sem teste de acionamento). */
    suspend fun evaluate(round: Int, files: Map<String, String>?, cases: List<TestCase>, onCase: (Int, Int) -> Unit = { _, _ -> }): RoundScore = coroutineScope {
        val list = if (files == null) cases.filter { it.shouldTrigger } else cases
        val fm = files?.let { SkillFrontmatter.parse(it["SKILL.md"].orEmpty()) }
        val trigKey = fm?.let { "${it.name}\n${it.description}" }.orEmpty()
        // Execução depende do corpo e dos arquivos complementares, não da description (essa só afeta o acionamento).
        val runKey = files?.let { f -> (fm!!.name + "\n" + fm.body + "\n" + SkillEvals.skillOnly(f).minus("SKILL.md").toSortedMap()).let(::sha) }.orEmpty()
        val done = AtomicInteger(0)
        val results = list.map { c ->
            async {
                sem.withPermit {
                    val res = if (meter.exhausted) CaseResult(c, false, "Orçamento de tokens esgotado.") else runCase(fm, files, c, trigKey, runKey)
                    onCase(done.incrementAndGet(), list.size)
                    res
                }
            }
        }.awaitAll()
        RoundScore(round, results)
    }

    private suspend fun runCase(fm: SkillFrontmatter.Parsed?, files: Map<String, String>?, c: TestCase, trigKey: String, runKey: String): CaseResult {
        if (fm == null || files == null) return execute(null, c)
        val tk = c.key + "#" + trigKey
        if (!passedTrigger.containsKey(tk)) {
            val used = triggers(fm, c.prompt)
            val ok = used == c.shouldTrigger
            if (ok) passedTrigger[tk] = CaseResult(c, true, "")
            if (!c.shouldTrigger) return CaseResult(c, ok, if (used) "Acionou a skill num pedido que não devia." else "Não acionou (correto).", triggerFailure = !ok)
            if (!ok) return CaseResult(c, false, "A description não fez o modelo usar a skill neste pedido.", triggerFailure = true)
        } else if (!c.shouldTrigger) return CaseResult(c, true, "Não acionou (correto).", reused = true)
        val rk = c.key + "#" + runKey
        passedRun[rk]?.let { return it.copy(reused = true) }
        return execute(systemFor(fm, files), c).also { if (it.pass) passedRun[rk] = it }
    }

    private suspend fun triggers(fm: SkillFrontmatter.Parsed, prompt: String): Boolean = triggers(fm.name, fm.description, prompt)

    /** Uma tentativa de acionamento só com name + description (usada também pelo [DescriptionOptimizer]). */
    suspend fun triggers(name: String, description: String, prompt: String): Boolean {
        val trig = model.complete(null, Prompts.render("skill_creator.trigger", mapOf("name" to name, "description" to description,
            "others" to otherSkills.take(30).joinToString("\n") { "- $it" }, "prompt" to prompt)), 400, json = true)
        meter.add(trig.tokens)
        return CreatorJson.bool(CreatorJson.obj(trig.text)?.get("use"))
            ?: Regex("\"?use\"?\\s*:\\s*(true|false)", RegexOption.IGNORE_CASE).find(trig.text)?.groupValues?.get(1)?.equals("true", true) ?: false
    }

    /** Execução isolada + avaliador. [system] null = linha de base (agente geral sem a skill). */
    private suspend fun execute(system: String?, c: TestCase): CaseResult {
        val sys = system ?: Prompts.render("skill_creator.baseline_run", mapOf("agent" to agentSystem))
        val answer = model.complete(sys, c.prompt, 4_000)
        meter.add(answer.tokens)
        val judge = model.complete(null, Prompts.render("skill_creator.judge", mapOf("prompt" to c.prompt, "expected" to c.expected.ifBlank { "(não informado)" },
            "criteria" to c.criteria.joinToString("\n") { "- $it" }, "answer" to answer.text.take(MAX_ANSWER))), 1_200, json = true)
        meter.add(judge.tokens)
        val graded = SkillGrading.parse(judge.text, c.criteria)
        val pass = graded.isNotEmpty() && graded.all { it.passed }
        val reason = graded.filter { !it.passed }.joinToString("; ") { "${it.text}: ${it.evidence}" }.ifBlank { "Todas as expectations atendidas." }
        return CaseResult(c, pass, reason.take(600), assertions = graded)
    }

    /** System do agente geral + o que `skill_load` devolveria + o conteúdo dos arquivos complementares. */
    fun systemFor(fm: SkillFrontmatter.Parsed, files: Map<String, String>): String {
        val skill = SkillEvals.skillOnly(files)
        val path = "${SkillPackage.GUEST_ROOT}/${fm.name}"
        val loaded = Prompts.render("skills.load", mapOf("name" to fm.name, "path" to path,
            "tree" to skill.keys.sorted().joinToString("\n") { "- $path/$it" }, "body" to fm.body))
        val extra = skill.filterKeys { it != "SKILL.md" }.entries.joinToString("\n\n") { (p, t) -> "### $path/$p\n${t.take(MAX_EXTRA_FILE)}" }.ifBlank { "(nenhum)" }
        return Prompts.render("skill_creator.run", mapOf("agent" to agentSystem, "skill" to loaded, "files" to extra.take(MAX_EXTRA_TOTAL)))
    }

    companion object {
        fun sha(s: String): String = java.security.MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
        // Conjunto de validação enxuto mas real: 6 casos que DEVEM acionar + 3 que NÃO devem. Antes eram 10+3 (13),
        // o que, com várias rodadas, gastava muitos tokens. 6+3 ainda valida acionamento e execução com folga, e o
        // early-stop instala assim que passa em tudo.
        const val POSITIVE = 6
        const val NEGATIVE = 3
        const val EDIT_POSITIVE = 3
        const val CONCURRENCY = 4
        const val MAX_ANSWER = 12_000
        const val MAX_EXTRA_FILE = 8_000
        const val MAX_EXTRA_TOTAL = 30_000
    }
}
