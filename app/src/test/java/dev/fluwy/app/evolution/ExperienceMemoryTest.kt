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

