package dev.fluwy.app.agent

import dev.fluwy.app.triggers.guided.GuidedSetup
import dev.fluwy.app.workflow.WfCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceOrderToolsTest {
    @Test fun hubDepoisConectoresDepoisWeb() {
        val tools = listOf("web_search", "shell", "browser_navigate", "conector_executar", "webapi_call", "web_fetch", "uic_gmail_send", "webapi_list", "notes_read")
        val out = SourceOrder.sortTools(tools, { it })
        assertEquals(listOf("webapi_call", "webapi_list", "conector_executar", "uic_gmail_send", "shell", "notes_read", "web_search", "browser_navigate", "web_fetch"), out)
    }

    @Test fun ajusteAprendidoSoDentroDaCamada() {
        val out = SourceOrder.sortTools(listOf("web_search", "webapi_list", "webapi_call"), { it }) { if (it == "web_search") 5.0 else if (it == "webapi_call") 0.5 else 0.0 }
        assertEquals(listOf("webapi_call", "webapi_list", "web_search"), out)
    }

    @Test fun assistenteEFluxosComHubPrimeiro() {
        assertEquals(GuidedSetup.Src.WEBAPI.name, GuidedSetup.sources().first().value)
        assertEquals(GuidedSetup.Src.CONNECTOR.name, GuidedSetup.sources()[3].value)
        val ids = WfCatalog.TYPES.map { it.type }
        assertTrue(ids.indexOf("webapi") < ids.indexOf("connector") && ids.indexOf("connector") < ids.indexOf("http"))
    }
}
