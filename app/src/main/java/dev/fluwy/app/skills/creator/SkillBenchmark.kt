package dev.fluwy.app.skills.creator

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.sqrt

/**
 * Benchmark agregado (scripts/aggregate_benchmark.py da Anthropic): `with_skill` × `without_skill`, com
 * mean/stddev/min/max do pass_rate por configuração e o delta. A "nota" do Fluwy é o pass_rate de `with_skill`
 * (10/10 = 100% das assertions); não existe número livre.
 */
data class BenchmarkRun(val evalId: Int, val evalName: String, val configuration: String, val runNumber: Int, val assertions: List<AssertionResult>) {
    val summary get() = SkillGrading.summary(assertions)
}

data class Stats(val mean: Double, val stddev: Double, val min: Double, val max: Double) {
    companion object {
        val EMPTY = Stats(0.0, 0.0, 0.0, 0.0)
        /** Desvio padrão amostral (n-1), como o aggregate_benchmark.py. */
        fun of(v: List<Double>): Stats {
            if (v.isEmpty()) return EMPTY
            val m = v.average()
            val sd = if (v.size > 1) sqrt(v.sumOf { (it - m) * (it - m) } / (v.size - 1)) else 0.0
            return Stats(m, sd, v.min(), v.max())
        }
    }
}

data class Benchmark(val skillName: String, val runs: List<BenchmarkRun>, val notes: List<String> = emptyList()) {
    fun stats(config: String) = Stats.of(runs.filter { it.configuration == config }.map { it.summary.passRate })
    val withSkill get() = stats(WITH)
    val withoutSkill get() = stats(WITHOUT)
    val hasBaseline get() = runs.any { it.configuration == WITHOUT }
    val delta get() = withSkill.mean - withoutSkill.mean

    /** "pass rate 100% (linha de base 40%, +60 pp)". */
    val label: String get() = "pass rate ${pct(withSkill.mean)}" +
        (if (hasBaseline) " (linha de base ${pct(withoutSkill.mean)}, ${if (delta >= 0) "+" else ""}${Math.round(delta * 100)} pp)" else "")

    /** Nota 0–10 derivada do pass rate (só exibição). */
    val score10: Double get() = Math.round(withSkill.mean * 100) / 10.0

    fun encode(timestamp: String, runsPerConfiguration: Int = 1): String = buildJsonObject {
        put("metadata", buildJsonObject {
            put("skill_name", skillName); put("timestamp", timestamp); put("runs_per_configuration", runsPerConfiguration)
            put("evals_run", buildJsonArray { runs.map { it.evalId }.distinct().sorted().forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } })
        })
        put("runs", buildJsonArray {
            runs.forEach { r ->
                val s = r.summary
                add(buildJsonObject {
                    put("eval_id", r.evalId); put("eval_name", r.evalName); put("configuration", r.configuration); put("run_number", r.runNumber)
                    put("result", buildJsonObject { put("pass_rate", SkillGrading.round2(s.passRate)); put("passed", s.passed); put("failed", s.failed); put("total", s.total) })
                    put("expectations", buildJsonArray { r.assertions.forEach { a -> add(buildJsonObject { put("text", a.text); put("passed", a.passed); put("evidence", a.evidence) }) } })
                })
            }
        })
        put("run_summary", buildJsonObject {
            put(WITH, statsJson(withSkill))
            if (hasBaseline) put(WITHOUT, statsJson(withoutSkill))
            put("delta", buildJsonObject { put("pass_rate", (if (delta >= 0) "+" else "") + "%.2f".format(java.util.Locale.ROOT, delta)) })
        })
        put("notes", buildJsonArray { (notes + autoNotes()).forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } })
    }.toString()

    /** Observações do analyzer: assertions que passam nas duas configurações não diferenciam a skill. */
    fun autoNotes(): List<String> {
        if (!hasBaseline) return emptyList()
        fun rate(cfg: String, t: String): Double? = runs.filter { it.configuration == cfg }.flatMap { it.assertions }.filter { it.text == t }
            .takeIf { it.isNotEmpty() }?.let { l -> l.count { it.passed }.toDouble() / l.size }
        return runs.flatMap { it.assertions.map { a -> a.text } }.distinct().filter { rate(WITH, it) == 1.0 && rate(WITHOUT, it) == 1.0 }
            .map { "Assertion '$it' passa 100% nas duas configurações — pode não diferenciar o valor da skill" }
    }

    companion object {
        const val WITH = "with_skill"
        const val WITHOUT = "without_skill"
        private fun pct(d: Double) = "${Math.round(d * 100)}%"
        private fun statsJson(s: Stats): JsonObject = buildJsonObject {
            put("pass_rate", buildJsonObject {
                put("mean", SkillGrading.round2(s.mean)); put("stddev", SkillGrading.round2(s.stddev)); put("min", SkillGrading.round2(s.min)); put("max", SkillGrading.round2(s.max))
            })
        }
    }
}
