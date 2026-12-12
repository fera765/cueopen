package dev.fluwy.app.evolution

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExperienceMemoryTest {
    @Test fun `same error with other path or number has the same signature`() {
        val a = ExperienceMemory.signature("shell", "/root/workspace/run_1.sh: line 2: python3: command not found")
        val b = ExperienceMemory.signature("shell", "/root/workspace/run_99.sh: line 7: python3: command not found")
        assertEquals(a, b)
    }

    @Test fun `learns the fix after failure then success and recalls it next time`() {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        val m = ExperienceMemory(java.io.File(dir, "exp.json"))
        assertNull(m.onFailure("s1", "shell", "python3: command not found"))
        m.onSuccess("s1", "shell", """{"command":"apk add python3 && python3 x.py"}""")
        // Persistido: outra instância (app reiniciado) lembra.
        val again = ExperienceMemory(java.io.File(dir, "exp.json"))
        val hint = again.onFailure("s2", "shell", "python3: command not found")
        assertNotNull(hint)
        assertTrue(hint!!.contains("apk add python3"))
        again.onSuccess("s2", "shell", "{}")
        assertEquals(1, again.all().single().recallWins)
    }

    @Test fun `recalls a fix for a similar error of the same tool`() {
        val m = ExperienceMemory(null)
        assertNull(m.onFailure("s1", "shell", "connection refused to host"))
        m.onSuccess("s1", "shell", """{"command":"retry with backoff"}""")
        // Erro parecido (assinatura diferente) da mesma ferramenta recebe a mesma dica.
        val hint = m.onFailure("s2", "shell", "connection refused reaching host")
        assertNotNull(hint)
        assertTrue(hint!!.contains("retry with backoff"))
    }

    @Test fun `unlearns a fix that fails instead of helping`() {
        val m = ExperienceMemory(null)
        m.onFailure("s1", "shell", "boom error here")
        m.onSuccess("s1", "shell", """{"command":"do X"}""")   // aprende a correção
        assertNotNull(m.onFailure("s2", "shell", "boom error here"))  // lembra a correção…
        m.endTask("s2")                                         // …mas a tarefa terminou sem sucesso → falha de recall
        val e = m.all().single()
        assertEquals("", e.fix)                                 // desaprendeu para reaprender
        assertEquals(1, e.recallLosses)
    }

    @Test fun `jaccard and tokens compare normalized messages`() {
        val a = ExperienceMemory.msgTokens("shell|connection refused host")
        val b = ExperienceMemory.msgTokens("shell|connection refused server")
        assertTrue(ExperienceMemory.jaccard(a, b) in 0.3..0.6)
    }

    @Test fun `success without previous failure learns nothing and secrets are masked`() {
        val m = ExperienceMemory(null)
        m.onSuccess("s", "web_fetch", "{}")
        assertTrue(m.all().isEmpty())
        assertEquals("""{"token":"***"}""", ExperienceMemory.summarizeArgs("""{"token": "abc123"}"""))
    }

    @Test fun `diary records learning and consolidation forgets rare old errors`() {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        val m = ExperienceMemory(java.io.File(dir, "exp.json"))
        m.onFailure("s", "shell", "erro raro", now = 0)
        m.onFailure("s2", "web_fetch", "timeout", now = 0)
        m.onSuccess("s2", "web_fetch", "{}", now = 1)
        assertTrue(m.diary().single().text.contains("Aprendi"))
        assertEquals(1, m.consolidate(now = ExperienceMemory.FORGET_MS + 10))
        assertEquals(listOf("web_fetch"), m.all().map { it.tool })
    }
}

