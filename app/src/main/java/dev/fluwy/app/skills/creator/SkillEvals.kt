package dev.fluwy.app.skills.creator

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Caso de avaliação: positivo (deve acionar a skill e cumprir as [criteria]) ou negativo (não deve acionar).
 * Formato salvo junto da skill em `evals/evals.json`, como o skill-creator da Anthropic sugere
 * (`prompt`, `expected_output`, `expectations`) + `should_trigger` para os testes de acionamento.
 */
data class TestCase(val prompt: String, val criteria: List<String>, val shouldTrigger: Boolean, val expected: String = "") {
    /** Chave estável do caso (cache de resultados entre rodadas). */
    val key get() = (if (shouldTrigger) "+" else "-") + prompt.trim() + "|" + criteria.joinToString("|")
}

object SkillEvals {
    const val PATH = "evals/evals.json"

    fun encode(skillName: String, cases: List<TestCase>): String = buildJsonObject {
        put("skill_name", skillName)
        put("evals", buildJsonArray {
            cases.forEachIndexed { i, c ->
                add(buildJsonObject {
                    put("id", i + 1)
                    put("prompt", c.prompt)
                    put("expected_output", c.expected)
                    put("expectations", JsonArray(c.criteria.map { JsonPrimitive(it) }))
                    put("should_trigger", c.shouldTrigger)
                })
            }
        })
    }.toString()

    /** Lê `evals/evals.json` (ou a resposta do modelo com `evals`/`cases`). Tolerante a texto em volta. */
    fun decode(text: String?): List<TestCase> {
        val o = CreatorJson.obj(text ?: return emptyList()) ?: return emptyList()
        val arr = (o["evals"] ?: o["cases"]) as? JsonArray ?: return emptyList()
        return arr.mapNotNull { e ->
            val c = e as? JsonObject ?: return@mapNotNull null
            val prompt = CreatorJson.str(c, "prompt").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val crit = CreatorJson.list(c, "expectations").ifEmpty { CreatorJson.list(c, "criteria") }
            TestCase(prompt, crit, CreatorJson.bool(c["should_trigger"]) ?: true, CreatorJson.str(c, "expected_output"))
        }
    }

    /** Positivos precisam de critérios; corta nos limites e remove repetidos. */
    fun clean(all: List<TestCase>, positive: Int, negative: Int): List<TestCase> {
        val uniq = all.distinctBy { it.key }
        return uniq.filter { it.shouldTrigger && it.criteria.isNotEmpty() }.take(positive) + uniq.filter { !it.shouldTrigger }.take(negative)
    }

    /** Arquivos que contam para a execução (os evals não entram no contexto do agente). */
    fun skillOnly(files: Map<String, String>) = files.filterKeys { !it.startsWith("evals/") }
}
