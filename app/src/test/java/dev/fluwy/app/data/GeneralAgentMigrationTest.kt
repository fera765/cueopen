package dev.fluwy.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GeneralAgentMigrationTest {
    private fun legacy(): AppState {
        val a1 = AgentProfile(id = "a1", name = "Radar", homeSessionId = "home1")
        val coord = AgentProfile(id = "c1", name = "Coordenador · X")
        val sec = Section(id = "s1", name = "X", coordinatorAgentId = "c1", agentIds = listOf("a1"), sessionId = "secchat")
        return AppState(
            agents = listOf(a1, coord),
            sections = listOf(sec),
            sessions = listOf(
                Session(id = "plain"),
                Session(id = "home1", agentId = "a1"),
                Session(id = "secchat", agentId = "c1", sectionId = "s1"),
                Session(id = "member", agentId = "a1", sectionId = "s1"),
            ),
            scheduled = listOf(ScheduledTask(title = "t", prompt = "p", agentId = "a1")),
            memories = listOf(MemoryItem(text = "m", agentId = "a1"), MemoryItem(text = "g")),
            browserLogins = listOf(BrowserLogin(name = "x", url = "https://x.com", domain = "x.com", allowedAgentIds = listOf("a1"))),
        )
    }

    @Test fun deletesOldAgentsAndSectionsAndKeepsChats() {
        val m = GeneralAgent.migrate(legacy())
        assertEquals(listOf(GeneralAgent.ID), m.agents.map { it.id })
        assertTrue(m.sections.isEmpty())
        assertEquals(listOf("plain", "home1"), m.sessions.map { it.id })
        assertTrue(m.sessions.all { it.agentId == null })
        assertNull(m.scheduled.single().agentId)
        assertTrue(m.memories.all { it.agentId == null })
        assertTrue(m.browserLogins.single().allowedAgentIds.isEmpty())
        assertTrue(m.settings.generalAgentMigrated)
    }

    @Test fun runsOnlyOnce() {
        val once = GeneralAgent.migrate(legacy())
        val withNewSection = once.copy(
            sections = listOf(Section(id = "s2", name = "Nova", coordinatorAgentId = GeneralAgent.ID, agentIds = listOf("skill:roteirista"), sessionId = "c2")),
            sessions = once.sessions + Session(id = "c2", agentId = GeneralAgent.ID, sectionId = "s2"),
        )
        val twice = GeneralAgent.migrate(withNewSection)
        assertEquals(withNewSection, twice)
    }

    @Test fun keepsExistingGeneralConfig() {
        val st = legacy().copy(agents = legacy().agents + AgentProfile(id = GeneralAgent.ID, name = "Meu agente", instructions = "seja breve"))
        val m = GeneralAgent.migrate(st)
        assertEquals("Meu agente", m.agents.single().name)
        assertEquals("seja breve", m.agents.single().instructions)
    }

    @Test fun resolveVirtualMember() {
        val st = GeneralAgent.migrate(legacy())
        val member = GeneralAgent.resolve(st, "skill:roteirista")
        assertEquals("roteirista", member.name)
        assertEquals("skill:roteirista", member.id)
        assertEquals(GeneralAgent.ID, GeneralAgent.resolve(st, null).id)
        assertEquals(GeneralAgent.ID, GeneralAgent.resolve(st, "a1").id)
        assertEquals("roteirista", GeneralAgent.skillOf("skill:roteirista"))
        assertNull(GeneralAgent.skillOf(GeneralAgent.ID))
    }
}
