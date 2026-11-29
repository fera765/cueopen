package dev.fluwy.app.agent

import org.junit.Assert.assertEquals
import org.junit.Test

class CommandTokensTest {
    private fun tokens(t: String) = CommandTokens.find(t).map { t.substring(it) }

    @Test fun comandos() {
        assertEquals(listOf("@skill-creator"), tokens("@skill-creator roteiros de reels"))
        assertEquals(listOf("/compact"), tokens("/compact"))
        assertEquals(listOf("@APIHUB:google_search", "@CONECTOR:gmail"), tokens("busque @APIHUB:google_search e mande por @CONECTOR:gmail"))
        assertEquals(emptyList<String>(), tokens("@roteirista escreva"))
        assertEquals(emptyList<String>(), tokens("olá, tudo bem? a/b"))
    }
}
