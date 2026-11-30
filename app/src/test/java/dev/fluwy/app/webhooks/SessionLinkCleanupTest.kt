package dev.fluwy.app.webhooks

import dev.fluwy.app.webhooks.SessionLinkCleanup.Link
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionLinkCleanupTest {
    @Test fun removeTudoLigadoAoChatApagado() {
        val p = SessionLinkCleanup.plan({ it == "dead" },
            chatTriggers = listOf(Link("c1", "dead", "gat_abc"), Link("c2", "live", "whatsapp"), Link("c3", "dead", "gat_shared"), Link("c4", "live", "gat_shared")),
            pollTriggers = listOf(Link("p1", "dead"), Link("p2", "live"), Link("p3", "")),
            scheduled = listOf(Link("s1", "dead"), Link("s2", null), Link("s3", "live")),
            hooks = listOf("whatsapp", "gat_abc", "gat_shared", "gat_flow", "gmail_novos"), flowSlugs = setOf("gat_flow"))
        assertEquals(setOf("c1", "c3"), p.chatTriggerIds)
        assertEquals(setOf("p1"), p.pollTriggerIds)
        assertEquals(setOf("s1"), p.scheduledIds)
        assertEquals(setOf("gat_abc"), p.hookSlugs)
    }

    @Test fun nadaParaLimpar() {
        assertTrue(SessionLinkCleanup.plan({ false }, listOf(Link("c", "a", "whatsapp")), emptyList(), emptyList(), listOf("whatsapp"), emptySet()).empty)
    }
}
