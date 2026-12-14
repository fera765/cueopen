package dev.fluwy.app.agent

import dev.fluwy.app.data.ScopeGrant
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Item 4 — concessões de escopo do especialista: serialização do registro e regras puras de concessão. */
class SpecialistGrantsTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test fun `round trip de serializacao de ScopeGrant`() {
        val g = ScopeGrant(at = 1_700_000_000_000L, by = "usuario", group = "channels", tool = "send_file", reason = "enviar relatório")
        val back = json.decodeFromString(ScopeGrant.serializer(), json.encodeToString(ScopeGrant.serializer(), g))
        assertEquals(g, back)
    }

    @Test fun `ScopeGrant antigo desserializa com defaults`() {
        // Só os campos obrigatórios: group/tool/reason assumem o default.
        val back = json.decodeFromString(ScopeGrant.serializer(), "{\"at\":1,\"by\":\"usuario\"}")
        assertEquals(1L, back.at)
        assertEquals("usuario", back.by)
        assertEquals(null, back.group)
        assertEquals("", back.reason)
    }

    @Test fun `grant humano persiste grupo valido`() {
        val scope = SpecialistScope.ToolScope(groups = SpecialistScope.DEFAULT_GROUPS)
        val out = SpecialistScope.grant(scope, SpecialistScope.ExpansionRequest(group = "channels"), humanApproved = true)
        assertTrue("channels" in out.groups)
        // Grupo concedido entra ferramenta a ferramenta nas extraTools.
        assertTrue("send_file" in out.extraTools)
        assertTrue(out.allows("send_file"))
    }

    @Test fun `grant ignora NEVER_GROUPS mesmo com aprovacao humana`() {
        val scope = SpecialistScope.ToolScope(groups = SpecialistScope.DEFAULT_GROUPS)
        SpecialistScope.NEVER_GROUPS.forEach { never ->
            val out = SpecialistScope.grant(scope, SpecialistScope.ExpansionRequest(group = never), humanApproved = true)
            assertFalse("$never não deve ser concedido", never in out.groups)
        }
    }

    @Test fun `grant sem aprovacao humana nao altera nada`() {
        val scope = SpecialistScope.ToolScope(groups = SpecialistScope.DEFAULT_GROUPS)
        val out = SpecialistScope.grant(scope, SpecialistScope.ExpansionRequest(group = "channels"), humanApproved = false)
        assertEquals(scope, out)
    }
}
