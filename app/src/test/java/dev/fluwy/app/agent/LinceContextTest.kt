package dev.fluwy.app.agent

import dev.fluwy.app.data.MemoryItem
import dev.fluwy.app.data.Session
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinceContextTest {
    @Test fun `recall only exposes global own agent and exact shared group`() {
        val memories = listOf(
            MemoryItem(id = "global", text = "Projeto usa Kotlin"),
            MemoryItem(id = "mine", text = "Projeto usa Kotlin", agentId = "agent-a"),
            MemoryItem(id = "other-agent", text = "Projeto usa Kotlin", agentId = "agent-b"),
            MemoryItem(id = "same-group", text = "Projeto usa Kotlin", shareGroupId = "section:one"),
            MemoryItem(id = "other-group", text = "Projeto usa Kotlin", shareGroupId = "section:two"),
        )

        val ids = MemoryRecallPolicy.select(memories, "Projeto Kotlin", "agent-a", sharedGroupId = "section:one")
            .map { it.id }.toSet()

        assertTrue(ids.containsAll(setOf("global", "mine", "same-group")))
        assertFalse(ids.contains("other-agent"))
        assertFalse(ids.contains("other-group"))
    }

    @Test fun `project group is derived only from explicit section or team linkage`() {
        val root = Session(id = "root", squadProject = "/work/project")
        val worker = Session(id = "worker", squadParentId = root.id)
        val unrelated = Session(id = "unrelated")
        val sessions = listOf(root, worker, unrelated)

        val rootGroup = LinceContext.sharedGroupId(root, sessions)
        assertNotNull(rootGroup)
        assertEquals(rootGroup, LinceContext.sharedGroupId(worker, sessions))
        assertNull(LinceContext.sharedGroupId(unrelated, sessions))
        assertEquals("section:design", LinceContext.sharedGroupId(Session(id = "member", sectionId = "design"), sessions))
    }

    @Test fun `Notes are bounded and secrets are rejected while personal contact data is masked`() {
        assertNotNull(LinceContext.notesWriteError("minha senha: abc123"))
        assertNotNull(LinceContext.notesWriteError("x".repeat(LinceContext.MAX_NOTES_CHARS + 1)))
        assertEquals("Contato: [e-mail]", LinceContext.sanitizeNotes("Contato: mateus@example.com"))
    }

    @Test fun `appending Notes sanitizes both existing and incoming content`() {
        val combined = LinceContext.notesForWrite("Senha: antiga123\nE-mail: mateus@example.com", "Próximo passo: testar", append = true)
        assertFalse(combined.contains("antiga123"))
        assertFalse(combined.contains("mateus@example.com"))
        assertTrue(combined.contains("[removido]"))
        assertTrue(combined.endsWith("Próximo passo: testar"))
    }

    @Test fun `legacy memory is scrubbed before entering context`() {
        val safe = LinceContext.sanitizeMemory(MemoryItem(text = "Token: abc123 e contato mateus@example.com", title = "senha: antiga123"))
        assertFalse(safe.text.contains("abc123"))
        assertFalse(safe.text.contains("mateus@example.com"))
        assertFalse(safe.title.contains("antiga123"))
    }

    @Test fun `notes for prompt keep goal at the top and latest state at the end`() {
        val notes = "# Objetivo: migrar o app\n" + (1..400).joinToString("\n") { "passo $it concluído" } + "\nPRÓXIMO: publicar"
        val out = LinceContext.notesForPrompt(notes, 1_000)
        assertTrue(out.length <= 1_000)
        assertTrue(out.startsWith("# Objetivo: migrar o app"))
        assertTrue(out.endsWith("PRÓXIMO: publicar"))
        assertTrue(out.contains("notes_read"))
        assertEquals("curto", LinceContext.notesForPrompt("curto", 1_000))
    }

    @Test fun `knowledge passage follows the query instead of the document start`() {
        val doc = (1..30).joinToString("\n\n") { "Parágrafo genérico número $it sobre outros assuntos." } +
            "\n\nA senha do wifi do escritório fica na recepção com o porteiro."
        val out = LinceContext.bestPassage(doc, "onde fica a senha do wifi", 300)
        assertTrue(out.length <= 300)
        assertTrue(out.contains("wifi do escritório"))
        assertEquals(doc.take(120), LinceContext.bestPassage(doc, "", 120))
    }
}

