package dev.fluwy.app.vault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EnvRulesTest {
    @Test fun parsesCommonForms() {
        val p = EnvRules.parse("""
            # comentário
            OPENAI_API_KEY=sk-123
            export DB_URL = "postgres://u:p@h/db"
            NAME='a # b'
            PLAIN=abc # fim
            MULTI="linha1\nlinha2"
            bad line
            9X=1
        """.trimIndent())
        val m = p.entries.associate { it.key to it.value }
        assertEquals("sk-123", m["OPENAI_API_KEY"])
        assertEquals("postgres://u:p@h/db", m["DB_URL"])
        assertEquals("a # b", m["NAME"])
        assertEquals("abc", m["PLAIN"])
        assertEquals("linha1\nlinha2", m["MULTI"])
        assertEquals(listOf(7, 8), p.skipped)
    }

    @Test fun multilineQuoted() {
        val p = EnvRules.parse("KEY=\"-----BEGIN\nabc\n-----END\"\nNEXT=1")
        assertEquals("-----BEGIN\nabc\n-----END", p.entries[0].value)
        assertEquals("NEXT", p.entries[1].key)
    }

    @Test fun lastDuplicateWins() {
        assertEquals("2", EnvRules.parse("A=1\nA=2").entries.single().value)
    }

    @Test fun secretNames() {
        assertEquals("openai_api_key", EnvRules.secretName("OPENAI_API_KEY"))
        assertEquals("next_public_url", EnvRules.secretName("NEXT.PUBLIC-URL"))
        assertNull(EnvRules.secretName("A".repeat(40)))
    }

    @Test fun maskAndRoundTrip() {
        assertEquals("••••••3456", EnvRules.mask("abcdef123456"))
        val e = listOf(EnvRules.Entry("A", "x y"), EnvRules.Entry("B", "plain"))
        assertEquals(e, EnvRules.parse(EnvRules.render(e)).entries)
    }
}
