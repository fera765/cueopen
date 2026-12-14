package dev.fluwy.app.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class ToolCategoryCoverageTest {
    @Test fun todaToolTemGrupoECategoria() {
        // Algumas tools aparecem em mais de um grupo (ex.: chat_webhook_trigger em schedule e webhooks);
        // GROUP_OF mantém um deles. Aqui garantimos COBERTURA: toda tool resolve para algum grupo e categoria.
        for ((_, tools) in ToolContextPlanner.GROUPS) {
            for (tool in tools) {
                assertNotNull("grupo de $tool", ToolContextPlanner.groupOf(tool))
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
