package dev.fluwy.app.agent

import dev.fluwy.app.prompts.Prompts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentWorkLoopPromptTest {
    @Test fun systemPromptCarriesWorkLoop() {
        val loop = Prompts.render("agent_system.work_loop")
        val sys = Prompts.render("agent_system", mapOf("work_loop" to loop, "fluwy" to "Fluwy"))
        for (k in listOf("reunir contexto", "agir", "verificar", "Critérios de parada", "Auto-checagem antes de finish", "MESMA resposta", "skill_load", "tools_load", "notes_write"))
            assertTrue("faltou '$k'", sys.contains(k, ignoreCase = true))
        assertFalse(sys.contains("{{work_loop}}"))
    }

    @Test fun coreToolDescriptionsHaveExamples() {
        for (id in listOf("tool.finish", "tool.tools_load", "tool.update_plan")) assertTrue(id, Prompts.render(id).contains("Ex.:"))
    }

    @Test fun unknownToolErrorSaysHowToFix() {
        val known = setOf("file_read", "file_write", "web_search", "tools_load")
        val e = ToolErrorHints.unknownTool("file_raed", known)
        assertTrue(e, e.contains("Como corrigir") && e.contains("file_read"))
        val e2 = ToolErrorHints.unknownTool("xyzzy_qwerty", known)
        assertTrue(e2, e2.contains("tools_load"))
        assertEquals(1, ToolErrorHints.dist("abc", "abd"))
    }
}
