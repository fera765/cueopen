package dev.fluwy.app.evolution

import dev.fluwy.app.ui.theme.EvolvedShapes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class EvolutionExtrasTest {
    private fun repo() = EvolutionRepo(Files.createTempDirectory("evo").toFile())
    @After fun tearDown() { Evolution.attach(null) }

    private class FakePort(val data: MutableMap<String, String> = linkedMapOf()) : EvolutionRepo.ExtrasPort {
        override fun snapshot() = data.toMap()
        override fun restore(path: String, content: String?) { if (content == null) data.remove(path) else data[path] = content }
    }

    @Test fun `extras changes are versioned reverted and reset`() {
        val r = repo(); val port = FakePort(linkedMapOf("extras/webapi/clima.json" to "v1"))
        r.extras = port
        assertTrue(r.trackExtras(1).isEmpty()) // primeira foto
        port.data["extras/webapi/clima.json"] = "v2"; port.data["extras/skill/x/SKILL.md"] = "s"
        val made = r.trackExtras(2)
        assertEquals(2, made.size)
        assertTrue(made.first { it.path.contains("webapi") }.diff.contains("+v2"))
        val web = made.first { it.path.contains("webapi") }
        assertTrue(r.revert(web.id, "teste", 3).ok)
        assertEquals("v1", port.data["extras/webapi/clima.json"])
        port.data["extras/webapi/clima.json"] = "v3"; r.trackExtras(4)
        r.reset()
        assertEquals("v1", port.data["extras/webapi/clima.json"])
        assertNull(port.data["extras/skill/x/SKILL.md"])
    }

    @Test fun `reverting an old change keeps later changes or blocks on conflict`() {
        val r = repo()
        val v1 = "{\"params\":{\n\"order:a\":1,\n\"order:b\":1\n}}"
        val v2 = "{\"params\":{\n\"order:a\":2,\n\"order:b\":1\n}}"
        val v3 = "{\"params\":{\n\"order:a\":2,\n\"order:b\":3\n}}"
        r.apply("1", "e", listOf(EvolutionRepo.Change("policy/p.json", v1)), 1)
        val c2 = r.apply("2", "e", listOf(EvolutionRepo.Change("policy/p.json", v2)), 2).commits.single()
        r.apply("3", "e", listOf(EvolutionRepo.Change("policy/p.json", v3)), 3)
        assertTrue(r.revert(c2.id, "x", 4).ok)
        assertEquals("{\"params\":{\n\"order:a\":1,\n\"order:b\":3\n}}", r.read("policy/p.json"))
        val c5 = r.apply("5", "e", listOf(EvolutionRepo.Change("policy/p.json", "{\"params\":{\n\"order:a\":4,\n\"order:b\":3\n}}")), 5).commits.single()
        r.apply("6", "e", listOf(EvolutionRepo.Change("policy/p.json", "{\"params\":{\n\"order:a\":5,\n\"order:b\":3\n}}")), 6)
        val res = r.revert(c5.id, "x", 7)
        assertFalse(res.ok); assertTrue(res.message.startsWith("BLOQUEADO"))
    }

    @Test fun `three way merge`() {
        assertEquals("a\nB\nc", ThreeWayMerge.merge("a\nb\nc", "a\nB\nc", "a\nb\nc").content)
        assertEquals("A\nb\nC", ThreeWayMerge.merge("a\nb\nc", "A\nb\nc", "a\nb\nC").content)
        assertFalse(ThreeWayMerge.merge("a\nb\nc", "a\nX\nc", "a\nY\nc").ok)
    }

    @Test fun `task type is per session`() {
        Evolution.onTaskBegin("s1", "codigo", 0, 0)
        Evolution.onTaskBegin("s2", "pesquisa", 0, 0)
        assertEquals("codigo", Evolution.typeFor("s1")); assertEquals("pesquisa", Evolution.typeFor("s2"))
        assertEquals("", Evolution.typeFor(null))
        Evolution.onTaskEnd("s1", true, 0); Evolution.onTaskEnd("s2", true, 0)
    }

    @Test fun `auto proposal at most once a day and only with recurring failures`() {
        val st = EvoState(enabled = true)
        val fails = (1..10).map { EvoMetric(it.toLong(), it % 2 == 0, 1, 1, if (it <= 4) mapOf("browser_js" to 1) else emptyMap()) }
        val p = AutoProposal.propose(fails, st, AutoProposal.DAY_MS)!!
        assertTrue(EvolutionGuard.check(p.change.path, p.change.content).ok)
        assertTrue(p.change.content!!.contains("order:browser_js"))
        assertNull(AutoProposal.propose(fails, st.copy(lastAuto = AutoProposal.DAY_MS), AutoProposal.DAY_MS + 1))
        assertNull(AutoProposal.propose(fails.map { it.copy(toolFails = emptyMap()) }, st, AutoProposal.DAY_MS))
        assertNull(AutoProposal.propose(fails.map { it.copy(toolFails = mapOf("shell" to 1)) }, st, AutoProposal.DAY_MS))
        assertNull(AutoProposal.propose(fails, st, AutoProposal.DAY_MS, p.change.content))
        assertNull(AutoProposal.propose(fails, EvoState(), AutoProposal.DAY_MS))
    }

    @Test fun `theme radius spacing and components are read`() {
        val s = EvolvedShapes.parse("""{"radius":8,"spacing":12}""", """{"chip":{"radius":6},"button":{"height":40,"radius":10}}""")
        assertEquals(8f, s.cardRadius); assertEquals(12f, s.cardPadding); assertEquals(6f, s.chipRadius)
        assertEquals(40f, s.buttonHeight); assertEquals(10f, s.buttonRadius)
        assertNull(EvolvedShapes.parse(null, null).chipRadius)
        assertFalse(EvolutionGuard.check("ui/components.json", """{"card":{"color":"#fff"}}""").ok)
        assertFalse(EvolutionGuard.check("ui/components.json", """{"modal":{"radius":4}}""").ok)
        assertNotNull(EvolutionGuard.check("ui/components.json", """{"card":{"radius":4,"padding":10}}""").takeIf { it.ok })
    }
}
