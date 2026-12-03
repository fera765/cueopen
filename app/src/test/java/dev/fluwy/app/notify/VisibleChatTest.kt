package dev.fluwy.app.notify

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VisibleChatTest {
    @Test fun regra() {
        assertTrue(VisibleChat.suppress(true, "s1", "s1", null))
        assertTrue(VisibleChat.suppress(true, "s1", null, "chat/s1"))
        assertFalse(VisibleChat.suppress(true, "s1", "s2", null))          // outro chat
        assertFalse(VisibleChat.suppress(true, "s1", null, "flows"))       // outro tipo
        assertFalse(VisibleChat.suppress(false, "s1", "s1", null))         // segundo plano / tela bloqueada
        assertFalse(VisibleChat.suppress(true, null, "s1", null))          // nenhum chat aberto
    }
}
