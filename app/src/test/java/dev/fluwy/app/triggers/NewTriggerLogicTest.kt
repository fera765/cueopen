package dev.fluwy.app.triggers

import dev.fluwy.app.triggers.NewTriggerLogic.Draft
import dev.fluwy.app.triggers.NewTriggerLogic.Source
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NewTriggerLogicTest {
    private val action = Json.parseToJsonElement("""{"name":"list","props":{"auth":{"type":"OAUTH2"},"note":{"type":"MARKDOWN"},
        "q":{"type":"SHORT_TEXT","displayName":"Busca","required":"true"},"max":{"type":"NUMBER","displayName":"Máx."},
        "unread":{"type":"CHECKBOX","displayName":"Só não lidos"},"box":{"type":"STATIC_DROPDOWN","displayName":"Caixa","options":{"options":[{"label":"Entrada","value":"INBOX"}]}}}}""").jsonObject

    @Test fun camposDoSchema() {
        val f = NewTriggerLogic.fields(action)
        assertEquals(listOf("q", "max", "unread", "box"), f.map { it.key })
        assertEquals("INBOX", f.last().options.single().second)
        val inp = NewTriggerLogic.input(f, mapOf("q" to "from:x", "max" to "10", "unread" to "true"), """{"extra":1}""")!!
        assertEquals(JsonPrimitive(10L), inp["max"]); assertEquals(JsonPrimitive(true), inp["unread"]); assertTrue("extra" in inp)
        assertNull(NewTriggerLogic.input(f, emptyMap(), "[1]"))
    }

    @Test fun validacao() {
        val ok = Draft(name = "x", source = Source.WEBHOOK, target = "whatsapp", sessionId = "s", instruction = "faça", intervalS = 60)
        assertNull(NewTriggerLogic.problem(ok))
        assertNotNull(NewTriggerLogic.problem(ok.copy(target = "")))
        val conn = ok.copy(source = Source.CONNECTOR, target = "gmail|c1", action = "list", fields = NewTriggerLogic.fields(action))
        assertNotNull(NewTriggerLogic.problem(conn))
        assertNull(NewTriggerLogic.problem(conn.copy(values = mapOf("q" to "a"))))
        assertNotNull(NewTriggerLogic.problem(ok.copy(source = Source.SITE, url = "https://a.com", intervalS = 60)))
        assertNull(NewTriggerLogic.problem(ok.copy(source = Source.SITE, url = "https://a.com", intervalS = 900)))
    }

    @Test fun slugEIntervalos() {
        assertTrue(Regex("^[a-z][a-z0-9_]{2,39}$").matches(NewTriggerLogic.pollSlug("AB12-cd34-ef56")))
        assertEquals(60, NewTriggerLogic.POLL_INTERVALS.first().first)
    }
}
