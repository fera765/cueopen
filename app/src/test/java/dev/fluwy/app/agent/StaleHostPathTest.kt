package dev.fluwy.app.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StaleHostPathTest {
    @Test fun `old environment path maps back to the guest workspace`() {
        assertEquals("/root/workspace/page_camisas.html",
            StaleHostPath.toGuest("/data/user/0/com.fluwy.bot/files/chat-environments/f7943075-5a5/public/workspace/page_camisas.html"))
        assertNull(StaleHostPath.toGuest("/root/workspace/a.html"))
    }
}
