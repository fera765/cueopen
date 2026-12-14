package dev.fluwy.app.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class ToolCategoryCoverageTest {
    @Test fun todaToolTemGrupoECategoria() {
        for ((grupo, tools) in ToolContextPlanner.GROUPS) {
            for (tool in tools) {
                assertEquals("grupo de $tool", grupo, ToolContextPlanner.groupOf(tool))
                assertNotNull("categoria de $tool", ToolContextPlanner.categoryOf(tool))
            }
        }
    }

    @Test fun todoGrupoTemCategoria() {
        // CATEGORY cobre exatamente as 27 chaves de GROUPS (nenhuma a mais, nenhuma a menos).
        assertEquals(ToolContextPlanner.GROUPS.keys, ToolContextPlanner.CATEGORY.keys)
        assertEquals(27, ToolContextPlanner.GROUPS.size)
    }
}
