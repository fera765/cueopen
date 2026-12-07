package dev.fluwy.app.ui

import dev.fluwy.app.data.ChatItem
import dev.fluwy.app.data.StepStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StepGroupingTest {
    private fun step(id: String, st: StepStatus = StepStatus.OK, tool: String = "shell") = ChatItem.Step(id = id, tool = tool, title = id, args = "", status = st)
    private fun text(id: String) = ChatItem.Assistant(id = id, text = "oi")

    @Test fun agrupaTresOuMaisConsecutivos() {
        val g = StepGrouping.group(listOf(step("a"), step("b"), step("c"), text("t"), step("d"), step("e")))
        assertEquals(listOf("a", "b", "c"), g["a"]!!.ids)
        assertEquals("a", g["c"]!!.headId)
        assertNull(g["d"]); assertNull(g["t"])
    }

    @Test fun cardsEspeciaisQuebramOBloco() {
        val g = StepGrouping.group(listOf(step("a"), step("b"), step("x", tool = "page"), step("c"), step("d")))
        assertTrue(g.isEmpty())
    }

    @Test fun statusERotulo() {
        val g = StepGrouping.group(listOf(step("a"), step("b", StepStatus.ERROR), step("c")))["a"]!!
        assertEquals(StepStatus.ERROR, g.status)
        assertEquals("3 ações · 1 erro", g.label)
        assertTrue(StepGrouping.defaultExpanded(g))
        val r = StepGrouping.group(listOf(step("a"), step("b", StepStatus.ERROR), step("c", StepStatus.RUNNING)))["a"]!!
        assertEquals(StepStatus.RUNNING, r.status)
        val ok = StepGrouping.group(listOf(step("a"), step("b"), step("c")))["a"]!!
        assertFalse(StepGrouping.defaultExpanded(ok))
    }

    @Test fun visibilidade() {
        val g = StepGrouping.group(listOf(step("a"), step("b"), step("c")))["a"]!!
        assertEquals("a", g.headId); assertEquals("c", g.lastId)
        // Recolhido: só a ÚLTIMA ação aparece (o cabeçalho é desenhado à parte, na posição do headId).
        assertFalse(StepGrouping.visible("a", g, false))
        assertFalse(StepGrouping.visible("b", g, false))
        assertTrue(StepGrouping.visible("c", g, false))
        // Expandido: todas.
        assertTrue(StepGrouping.visible("a", g, true))
        assertTrue(StepGrouping.visible("b", g, true))
        assertTrue(StepGrouping.visible("z", null, false))
    }
}
