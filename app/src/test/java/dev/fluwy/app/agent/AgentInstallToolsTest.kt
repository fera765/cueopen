package dev.fluwy.app.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentInstallToolsTest {
    @Test fun detectaEndpointMcp() {
        assertTrue(looksLikeMcp("https://mcp.monid.ai/v1"))
        assertTrue(looksLikeMcp("https://api.exemplo.com/mcp"))
        assertTrue(looksLikeMcp("https://foo.mcp.bar.com/x"))
        assertFalse(looksLikeMcp("https://monid.ai/SKILL.md"))
        assertFalse(looksLikeMcp("https://site.com/docs"))
    }

    @Test fun achaMcpDentroDoSkillMd() {
        val md = """
            ---
            name: monid
            ---
            Conecte via MCP em https://mcp.monid.ai/v1 (OAuth no navegador).
            Docs: https://monid.ai/docs
        """.trimIndent()
        assertEquals("https://mcp.monid.ai/v1", findMcpUrl(md))
    }

    @Test fun semMcpRetornaNull() {
        assertEquals(null, findMcpUrl("Só um texto com https://exemplo.com/guia aqui."))
    }
}
