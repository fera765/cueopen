package dev.fluwy.app.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceOrderTest {
    private val gmail = SourceOrder.Src("Gmail", "e-mails", "ferramentas mcp_gmail__*") to setOf("gmail", "email", "mensagens", "caixa")
    private val notion = SourceOrder.Src("Notion", "páginas", "ferramentas mcp_notion__*") to setOf("notion", "paginas", "banco")

    @Test fun relevantConnectorsByKeywords() {
        assertEquals(listOf("Gmail"), SourceOrder.relevantConnectors("procure no meu email a fatura", listOf(gmail, notion)).map { it.name })
        assertTrue(SourceOrder.relevantConnectors("buscar uma empresa no mapa", listOf(gmail, notion)).isEmpty())
        assertTrue(SourceOrder.Src("Gmail", "e-mails", "mcp").line().contains("→ mcp"))
    }

    @Test fun nudgeOncePerTurnWhenApiUntried() {
        var t = SourceOrder.nextTurn(null, 1, listOf("google_maps_scraper"))
        assertNull(SourceOrder.nudge(t, "file_read"))
        assertEquals(listOf("google_maps_scraper"), SourceOrder.nudge(t, "web_search"))
        t = t.copy(nudged = true)
        assertNull(SourceOrder.nudge(t, "browser_navigate"))
        // Novo pedido zera; mesmo pedido mantém.
        assertEquals(true, SourceOrder.nextTurn(t, 1, listOf("google_maps_scraper")).nudged)
        val fresh = SourceOrder.nextTurn(t, 2, listOf("google_maps_scraper"))
        assertEquals(false, fresh.nudged)
    }

    @Test fun noNudgeAfterApiTried() {
        var t = SourceOrder.nextTurn(null, 1, listOf("google_maps_scraper"))
        t = SourceOrder.recordCall(t, "webapi_call", "google_maps_scraper")
        assertNull(SourceOrder.nudge(t, "web_fetch"))
        assertNull(SourceOrder.nudge(SourceOrder.nextTurn(null, 3, emptyList()), "web_search"))
    }
}
