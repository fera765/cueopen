package dev.fluwy.app.browser

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WaSelfChatTest {
    private fun msg(vararg p: Pair<String, Any>) = JsonObject(p.associate { (k, v) -> k to when (v) { is Boolean -> JsonPrimitive(v); else -> JsonPrimitive(v.toString()) } })

    @Test fun selfChatViaLidGetsPhoneAndMatchesFilter() {
        val m = WaSelfChat.normalize(msg("id" to "true_123@lid_A", "chat" to "123@lid", "from_me" to true, "self_chat" to true, "my_phone" to "5511987573572", "text" to "oi"))
        assertEquals("5511987573572", m["phone"]!!.jsonPrimitive.content)
        assertEquals("5511987573572@c.us", m["from"]!!.jsonPrimitive.content)
        assertTrue(WhatsAppHub.nodeMatches(mapOf("chat" to "11987573572"), m))
        assertTrue(WhatsAppHub.nodeMatches(emptyMap(), m))
    }

    @Test fun selfChatDetectedByPhoneWhenScriptDidNotMark() {
        val m = WaSelfChat.normalize(msg("chat" to "5511987573572@c.us", "from_me" to true, "my_phone" to "5511987573572"))
        assertTrue(WaSelfChat.isSelf(m))
        assertEquals("Você", m["chat_name"]!!.jsonPrimitive.content)
    }

    @Test fun ordinaryFromMeStillFiltered() {
        val m = WaSelfChat.normalize(msg("chat" to "5511999999999@c.us", "from_me" to true, "my_phone" to "5511987573572"))
        assertFalse(WaSelfChat.isSelf(m))
        assertFalse(WhatsAppHub.nodeMatches(emptyMap(), m))
    }

    @Test fun agentSentIdsAreRemembered() {
        WaSelfChat.rememberFromResult("""{"chat":"x","results":[{"ok":true,"id":"true_123@lid_ABC","chat":"x"}]}""")
        assertTrue(WaSelfChat.wasSentByAgent("true_123@lid_ABC"))
        assertFalse(WaSelfChat.wasSentByAgent("true_123@lid_OTHER"))
    }
}
