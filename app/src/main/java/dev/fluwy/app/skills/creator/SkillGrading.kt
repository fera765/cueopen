package dev.fluwy.app.skills.creator

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Uma assertion (expectation) avaliada, como em `grading.json` do skill-creator da Anthropic. */
data class AssertionResult(val text: String, val passed: Boolean, val evidence: String)

/**
 * Grading por assertion (agents/grader.md da Anthropic): cada expectation recebe passed + evidence; o resumo é
 * passed/failed/total/pass_rate. Uma expectation que o avaliador não devolveu conta como falha (na dúvida, falha).
 */
object SkillGrading {
    data class Summary(val passed: Int, val failed: Int, val total: Int) {
        val passRate: Double get() = if (total == 0) 0.0 else passed.toDouble() / total
    }

    fun summary(list: List<AssertionResult>) = list.count { it.passed }.let { Summary(it, list.size - it, list.size) }

    /** Lê `{"expectations":[{text, passed, evidence}]}` e alinha às [expected] (por posição ou texto). */
    fun parse(text: String, expected: List<String>): List<AssertionResult> {
        val arr = CreatorJson.obj(text)?.get("expectations") as? JsonArray
        val got = arr?.mapNotNull { it as? JsonObject }.orEmpty()
        if (expected.isEmpty() || arr == null) {
            // Sem lista por assertion: o veredito geral (pass/motivo) vale para todas (ou para uma assertion única).
            val v = CreatorJson.verdict(text)
            return expected.ifEmpty { listOf("Resposta atende ao pedido") }.map { AssertionResult(it, v.pass, v.reason) }
        }
        return expected.mapIndexed { i, exp ->
            val o = got.firstOrNull { CreatorJson.str(it, "text").trim().equals(exp.trim(), true) } ?: got.getOrNull(i)
            if (o == null) AssertionResult(exp, false, "O avaliador não julgou esta expectation.")
            else AssertionResult(exp, CreatorJson.bool(o["passed"] ?: o["pass"]) ?: false, CreatorJson.str(o, "evidence", "motivo", "reason"))
        }
    }

    /** `grading.json` no schema da Anthropic (expectations + summary). */
    fun encode(list: List<AssertionResult>): String {
        val s = summary(list)
        return buildJsonObject {
            put("expectations", buildJsonArray {
                list.forEach { a -> add(buildJsonObject { put("text", a.text); put("passed", a.passed); put("evidence", a.evidence) }) }
            })
            put("summary", buildJsonObject {
                put("passed", s.passed); put("failed", s.failed); put("total", s.total); put("pass_rate", JsonPrimitive(round2(s.passRate)))
            })
        }.toString()
    }

    fun round2(d: Double) = Math.round(d * 100) / 100.0
}
