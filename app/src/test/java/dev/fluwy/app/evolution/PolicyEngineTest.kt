package dev.fluwy.app.evolution

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class PolicyEngineTest {
    private val mod = """{"params":{"order:web_search":1,"model":"a"},"rules":[{"when":{"type":"pesquisa","tool":"web_search"},"set":{"order:web_search":3}},{"when":{"type":"pesquisa"},"set":{"model":"b"}}]}"""

    @After fun tearDown() { Evolution.attach(null) }

    @Test fun rulesThenParamsAndClamp() {
        val e = PolicyEngine(); val m = e.parse("policy/a.json", mod)
        assertEquals(3.0, e.number(m, "order:web_search", PolicyEngine.Ctx("pesquisa", "web_search"))!!, 0.0)
        assertEquals(1.0, e.number(m, "order:web_search", PolicyEngine.Ctx("outro", "web_search"))!!, 0.0)
        assertEquals("b", e.value(m, "model", PolicyEngine.Ctx("pesquisa"))!!.content)
        assertNull(e.number(m, "order:outra", PolicyEngine.Ctx()))
        val wild = e.parse("policy/b.json", """{"params":{"timeout:webapi:x":99}}""")
        assertEquals(2.5, e.number(wild, "timeout:webapi:x", PolicyEngine.Ctx())!!, 0.0)
    }

    @Test fun failRateCanBeScopedToTaskType() {
        val content = """{"rules":[{"when":{"type":"pesquisa","tool":"web_search","failRateByTypeAbove":0.3},"set":{"order:web_search":-1}}]}"""
        assertTrue(EvolutionGuard.check("policy/typed.json", content).ok)
        val engine = PolicyEngine()
        val module = engine.parse("policy/typed.json", content)
        val rate = { type: String, tool: String -> if (type == "pesquisa" && tool == "web_search") 0.6 else 0.1 }
        assertEquals(-1.0, engine.number(module, "order:web_search", PolicyEngine.Ctx("pesquisa", "web_search", failRateByType = rate))!!, 0.0)
        assertNull(engine.number(module, "order:web_search", PolicyEngine.Ctx("compras", "web_search", failRateByType = rate)))
    }

    @Test(expected = PolicyEngine.SandboxError::class) fun sandboxTimeout() {
        var t = 0L
        val e = PolicyEngine(budgetNanos = 10, clock = { t += 100; t })
        e.value(e.parse("policy/a.json", mod), "order:web_search", PolicyEngine.Ctx())
    }

    @Test fun ctxCarriesNoSecretsOnlyNamesAndNumbers() {
        val fields = PolicyEngine.Ctx::class.java.declaredFields.map { it.name }.filterNot { it.startsWith("$") }.toSet()
        assertEquals(setOf("type", "tool", "failRate", "failRateByType"), fields)
    }

    @Test fun hookErrorDisablesModuleAndFallsBack() {
        val r = EvolutionRepo(Files.createTempDirectory("evo").toFile())
        Evolution.attach(r); Evolution.setEnabled(true)
        assertTrue(Evolution.evolve("ordem", "falhas", listOf(EvolutionRepo.Change("policy/a.json", mod))).ok)
        assertEquals(1.0, Evolution.param("order:web_search")!!, 0.0)
        assertEquals("a", Evolution.model(listOf("a", "x")))
        assertNull(Evolution.model(listOf("x")))
        // Módulo corrompido no disco → desativado e volta ao padrão.
        r.moduleFile("policy/a.json").writeText("{quebrado")
        Evolution.reload()
        assertNull(Evolution.param("order:web_search"))
        assertTrue("policy/a.json" in r.state().disabled)
        Evolution.setEnabled(false)
        assertNull(Evolution.param("order:web_search"))
        Evolution.reset()
        assertTrue(r.history().isEmpty())
    }
}
