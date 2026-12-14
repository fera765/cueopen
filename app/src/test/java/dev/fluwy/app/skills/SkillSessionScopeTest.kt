package dev.fluwy.app.skills

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SkillSessionScopeTest {
    private fun repo(): SkillRepository {
        val base = Files.createTempDirectory("skillscope").toFile()
        return SkillRepository(File(base, "skills"), File(base, "state.json"))
    }

    private fun files(n: String) = mapOf(
        "SKILL.md" to "---\nname: $n\ndescription: Faz $n. Use quando pedirem $n.\n---\n# $n\nInstruções do $n.",
    )

    @Test fun sessionSkillIsScopedAndHiddenFromApp() {
        val repo = repo()
        val name = repo.installGenerated(files("alfa"), enabled = true, sessionId = "sess-1")
        assertNotNull(name)
        val sk = repo.find(name!!)!!
        assertTrue(sk.sessionScoped)
        assertEquals("sess-1", sk.sessionId)
        assertTrue(sk.valid)
        // Continua habilitada (utilizável pelo agente), mas é "de sessão".
        assertTrue(repo.enabled().any { it.name == name })
        // Filtro da página de Skills: skills de sessão não entram.
        assertFalse(repo.skills.value.filter { !it.sessionScoped }.any { it.name == name })
    }

    @Test fun appSkillHasNoSessionMark() {
        val repo = repo()
        val name = repo.installGenerated(files("beta"), enabled = true)!!
        val sk = repo.find(name)!!
        assertFalse(sk.sessionScoped)
        assertNull(sk.sessionId)
    }

    @Test fun sessionSkillsReturnsOnlyMatchingIds() {
        val repo = repo()
        val a = repo.installGenerated(files("alfa"), enabled = true, sessionId = "sess-1")!!
        val b = repo.installGenerated(files("beta"), enabled = true, sessionId = "sess-2")!!
        repo.installGenerated(files("gama"), enabled = true)!! // skill do app
        val s1 = repo.sessionSkills(setOf("sess-1")).map { it.name }
        assertEquals(listOf(a), s1)
        val s12 = repo.sessionSkills(setOf("sess-1", "sess-2")).map { it.name }.sorted()
        assertEquals(listOf(a, b).sorted(), s12)
        assertTrue(repo.sessionSkills(setOf("outra")).isEmpty())
    }

    @Test fun promoteRemovesSessionMark() {
        val repo = repo()
        val name = repo.installGenerated(files("alfa"), enabled = true, sessionId = "sess-1")!!
        assertTrue(repo.find(name)!!.sessionScoped)
        repo.promote(name)
        val sk = repo.find(name)!!
        assertFalse(sk.sessionScoped)
        assertNull(sk.sessionId)
        assertTrue(sk.valid)
        // Agora aparece como skill do app (passa pelo filtro).
        assertTrue(repo.skills.value.filter { !it.sessionScoped }.any { it.name == name })
        assertTrue(repo.sessionSkills(setOf("sess-1")).isEmpty())
    }

    @Test fun deleteSessionSkillsKeepsPromoted() {
        val repo = repo()
        val a = repo.installGenerated(files("alfa"), enabled = true, sessionId = "sess-1")!!
        val b = repo.installGenerated(files("beta"), enabled = true, sessionId = "sess-1")!!
        val other = repo.installGenerated(files("gama"), enabled = true, sessionId = "sess-2")!!
        repo.promote(a) // promovida: não deve ser apagada
        repo.deleteSessionSkills(setOf("sess-1"))
        assertNotNull(repo.find(a))          // promovida permanece
        assertNull(repo.find(b))             // de sessão não promovida: apagada
        assertNotNull(repo.find(other))      // de outro chat: intacta
    }
}
