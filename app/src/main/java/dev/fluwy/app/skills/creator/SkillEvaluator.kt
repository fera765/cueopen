package dev.fluwy.app.skills.creator

import dev.fluwy.app.prompts.Prompts
import dev.fluwy.app.skills.SkillFrontmatter
import dev.fluwy.app.skills.SkillPackage

/** Caso de teste: positivo (deve usar a skill e cumprir os critérios) ou negativo (não deve acionar). */
data class TestCase(val prompt: String, val criteria: List<String>, val shouldTrigger: Boolean)

data class CaseResult(val case: TestCase, val pass: Boolean, val reason: String)

/** Placar de uma rodada: positivos (execução + avaliador) e negativos (acionamento). */
data class RoundScore(val round: Int, val results: List<CaseResult>) {
    val positives get() = results.filter { it.case.shouldTrigger }
    val negatives get() = results.filter { !it.case.shouldTrigger }
    val passed get() = positives.count { it.pass }
    val triggerPassed get() = negatives.count { it.pass }
    val allPassed get() = results.isNotEmpty() && results.all { it.pass }
    val label get() = "$passed/${positives.size} · não acionar ${triggerPassed}/${negatives.size}"
}

/**
 * Etapa 3, em CONTEXTO SEPARADO: cada caso roda numa chamada isolada (sem histórico do chat) com o system do agente
 * geral + a skill carregada como `skill_load` faria; outra chamada (avaliador) julga com rubrica objetiva.
 * O acionamento é testado em todos os casos só com name + description.
 */
class SkillEvaluator(private val model: CreatorModel, private val meter: TokenMeter, private val agentSystem: String, private val otherSkills: List<String> = emptyList()) {

    suspend fun cases(request: String, files: Map<String, String>, positive: Int = POSITIVE, negative: Int = NEGATIVE): List<TestCase> {
        val fm = SkillFrontmatter.parse(files["SKILL.md"].orEmpty())
        val r = model.complete(null, Prompts.render("skill_creator.cases", mapOf("name" to fm.name, "description" to fm.description, "request" to request,
            "positive" to positive, "negative" to negative)), 6_000, json = true)
        meter.add(r.tokens)
        val arr = CreatorJson.obj(r.text)?.get("cases") as? kotlinx.serialization.json.JsonArray ?: return emptyList()
        val all = arr.mapNotNull { e ->
            val o = e as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
            val prompt = CreatorJson.str(o, "prompt").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            TestCase(prompt, CreatorJson.list(o, "criteria"), CreatorJson.bool(o["should_trigger"]) ?: true)
        }
        return all.filter { it.shouldTrigger && it.criteria.isNotEmpty() }.take(positive) + all.filter { !it.shouldTrigger }.take(negative)
    }

    suspend fun evaluate(round: Int, files: Map<String, String>, cases: List<TestCase>, onCase: (Int, Int) -> Unit = { _, _ -> }): RoundScore {
        val fm = SkillFrontmatter.parse(files["SKILL.md"].orEmpty())
        val results = cases.mapIndexed { i, c ->
            val res = if (meter.exhausted) CaseResult(c, false, "Orçamento de tokens esgotado.") else runCase(fm, files, c)
            onCase(i + 1, cases.size)
            res
        }
        return RoundScore(round, results)
    }

    private suspend fun runCase(fm: SkillFrontmatter.Parsed, files: Map<String, String>, c: TestCase): CaseResult {
        val trig = model.complete(null, Prompts.render("skill_creator.trigger", mapOf("name" to fm.name, "description" to fm.description,
            "others" to otherSkills.take(30).joinToString("\n") { "- $it" }, "prompt" to c.prompt)), 400, json = true)
        meter.add(trig.tokens)
        val used = CreatorJson.bool(CreatorJson.obj(trig.text)?.get("use"))
            ?: Regex("\"?use\"?\\s*:\\s*(true|false)", RegexOption.IGNORE_CASE).find(trig.text)?.groupValues?.get(1)?.equals("true", true) ?: false
        if (!c.shouldTrigger) return CaseResult(c, !used, if (used) "Acionou a skill num pedido que não devia." else "Não acionou (correto).")
        if (!used) return CaseResult(c, false, "A description não fez o modelo usar a skill neste pedido.")
        val answer = model.complete(systemFor(fm, files), c.prompt, 4_000)
        meter.add(answer.tokens)
        val judge = model.complete(null, Prompts.render("skill_creator.judge", mapOf("prompt" to c.prompt,
            "criteria" to c.criteria.joinToString("\n") { "- $it" }, "answer" to answer.text.take(MAX_ANSWER))), 400, json = true)
        meter.add(judge.tokens)
        val v = CreatorJson.verdict(judge.text)
        return CaseResult(c, v.pass, v.reason)
    }

    /** System do agente geral + o que `skill_load` devolveria + o conteúdo dos arquivos complementares. */
    fun systemFor(fm: SkillFrontmatter.Parsed, files: Map<String, String>): String {
        val path = "${SkillPackage.GUEST_ROOT}/${fm.name}"
        val loaded = Prompts.render("skills.load", mapOf("name" to fm.name, "path" to path,
            "tree" to files.keys.sorted().joinToString("\n") { "- $path/$it" }, "body" to fm.body))
        val extra = files.filterKeys { it != "SKILL.md" }.entries.joinToString("\n\n") { (p, t) -> "### $path/$p\n${t.take(MAX_EXTRA_FILE)}" }.ifBlank { "(nenhum)" }
        return Prompts.render("skill_creator.run", mapOf("agent" to agentSystem, "skill" to loaded, "files" to extra.take(MAX_EXTRA_TOTAL)))
    }

    companion object {
        const val POSITIVE = 10
        const val NEGATIVE = 3
        const val MAX_ANSWER = 12_000
        const val MAX_EXTRA_FILE = 8_000
        const val MAX_EXTRA_TOTAL = 30_000
    }
}
