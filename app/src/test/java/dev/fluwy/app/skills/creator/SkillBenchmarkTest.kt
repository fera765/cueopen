package dev.fluwy.app.skills.creator

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SkillBenchmarkTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun a(t: String, p: Boolean) = AssertionResult(t, p, "ev")

    @Test fun `grading por assertion alinha por texto e conta faltantes como falha`() {
        val txt = """{"expectations":[{"text":"B","passed":true,"evidence":"achei"},{"text":"A","passed":false,"evidence":"faltou"}]}"""
        val g = SkillGrading.parse(txt, listOf("A", "B", "C"))
        assertEquals(listOf(false, true, false), g.map { it.passed })
        assertEquals("achei", g[1].evidence)
        val s = SkillGrading.summary(g)
        assertEquals(1, s.passed); assertEquals(3, s.total); assertEquals(1.0 / 3, s.passRate, 1e-9)
        // Veredito geral (sem lista) vale para todas.
        assertTrue(SkillGrading.parse("""{"pass": true}""", listOf("A", "B")).all { it.passed })
        val enc = Json.parseToJsonElement(SkillGrading.encode(g)).jsonObject
        assertEquals("0.33", enc["summary"]!!.jsonObject["pass_rate"]!!.jsonPrimitive.content)
        assertEquals(3, enc["expectations"]!!.jsonArray.size)
    }

    @Test fun `benchmark agrega with e without skill no schema da Anthropic`() {
        val b = Benchmark("x", listOf(
            BenchmarkRun(1, "e1", Benchmark.WITH, 1, listOf(a("A", true), a("B", true))),
            BenchmarkRun(2, "e2", Benchmark.WITH, 1, listOf(a("A", true), a("B", false))),
            BenchmarkRun(1, "e1", Benchmark.WITHOUT, 1, listOf(a("A", true), a("B", false))),
            BenchmarkRun(2, "e2", Benchmark.WITHOUT, 1, listOf(a("A", true), a("B", false))),
        ))
        assertEquals(0.75, b.withSkill.mean, 1e-9)
        assertEquals(0.5, b.withSkill.min, 1e-9); assertEquals(1.0, b.withSkill.max, 1e-9)
        assertEquals(0.3536, b.withSkill.stddev, 1e-3)
        assertEquals(0.25, b.delta, 1e-9)
        assertEquals(7.5, b.score10, 1e-9)
        assertEquals("pass rate 75% (linha de base 50%, +25 pp)", b.label)
        val o = Json.parseToJsonElement(b.encode("2026-01-01T00:00:00Z")).jsonObject
        val run0 = o["runs"]!!.jsonArray[0].jsonObject
        assertEquals("with_skill", run0["configuration"]!!.jsonPrimitive.content)
        assertEquals("1.0", run0["result"]!!.jsonObject["pass_rate"]!!.jsonPrimitive.content)
        val rs = o["run_summary"]!!.jsonObject
        assertEquals("0.75", rs["with_skill"]!!.jsonObject["pass_rate"]!!.jsonObject["mean"]!!.jsonPrimitive.content)
        assertEquals("+0.25", rs["delta"]!!.jsonObject["pass_rate"]!!.jsonPrimitive.content)
        // Assertion A passa 100% nos dois lados → nota de "não diferencia".
        assertTrue(o["notes"]!!.jsonArray.any { "'A'" in it.jsonPrimitive.content })
    }

    @Test fun `history json marca melhor versao e resultado`() {
        val h = Json.parseToJsonElement(SkillWorkspace.historyJson("x", listOf(0.5, 0.8, 0.7), "t")).jsonObject
        assertEquals("v1", h["current_best"]!!.jsonPrimitive.content)
        assertEquals(listOf("baseline", "won", "lost"), h["iterations"]!!.jsonArray.map { it.jsonObject["grading_result"]!!.jsonPrimitive.content })
    }

    @Test fun `split treino teste estratificado e deterministico`() {
        val cases = (1..10).map { TestCase("p$it", listOf("c"), true) } + (1..5).map { TestCase("n$it", emptyList(), false) }
        val (train, test) = DescriptionOptimizer.split(cases)
        assertEquals(4, test.count { it.shouldTrigger }); assertEquals(2, test.count { !it.shouldTrigger })
        assertEquals(15, train.size + test.size)
        assertEquals(test, DescriptionOptimizer.split(cases).second)
        assertTrue(DescriptionOptimizer.passes(0.67, true)); assertFalse(DescriptionOptimizer.passes(0.33, true))
        assertTrue(DescriptionOptimizer.passes(0.33, false)); assertFalse(DescriptionOptimizer.passes(0.5, false))
    }

    @Test fun `otimizador melhora so com falhas de treino e escolhe pelo teste`() = runBlocking {
        val md = { d: String -> mapOf("SKILL.md" to "---\nname: x\ndescription: $d\n---\n\ncorpo") }
        val cases = (1..5).map { TestCase("sim $it", listOf("c"), true) } + (1..5).map { TestCase("nao $it", emptyList(), false) }
        var sawTest = false
        val (_, test) = DescriptionOptimizer.split(cases)
        val r = DescriptionOptimizer(
            trigger = { d, q -> q.startsWith("sim") || !d.contains("BOA") },
            improve = { _, fails, train -> if (test.any { t -> fails.contains(t.prompt) || t in train }) sawTest = true; md("BOA desc") },
        ).run(md("ruim"), cases)
        assertFalse(sawTest)
        assertEquals(2, r.history.size)
        assertEquals("BOA desc", r.best.description)
        assertEquals("${test.size}/${test.size}", r.bestScore)
    }
}
