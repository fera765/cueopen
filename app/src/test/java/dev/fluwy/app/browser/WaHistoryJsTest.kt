package dev.fluwy.app.browser

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File

/** Roda o JS real de whatsapp_history (helpers.js + wa-history.js) em node contra payloads reais do WA-JS. */
class WaHistoryJsTest {
    companion object {
        private var out: JsonObject? = null
        private fun res(n: String) = File(WaHistoryJsTest::class.java.getResource("/wa/$n")!!.toURI()).path

        @BeforeClass @JvmStatic fun run() {
            val assets = listOf("src/main/assets/webapi", "app/src/main/assets/webapi").map(::File).firstOrNull { File(it, "wa-history.js").exists() } ?: return
            val p = runCatching {
                ProcessBuilder("node", res("history_harness.js"), File(assets, "helpers.js").path, File(assets, "wa-history.js").path, res("history_fixture.json"))
                    .redirectErrorStream(true).start()
            }.getOrNull() ?: return
            val text = p.inputStream.bufferedReader().readText(); p.waitFor()
            assertEquals(text, 0, p.exitValue())
            out = Json.parseToJsonElement(text.trim().lines().last()).jsonObject
        }
    }

    private fun o(): JsonObject { assumeTrue("node ausente", out != null); return out!! }
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.content
    private fun ids(k: String) = o()["filters"]!!.jsonObject[k]!!.jsonArray.map { it.jsonPrimitive.content }

    @Test fun resolvesChatsByPhoneLidGroupAndName() {
        val m = o()["match"]!!.jsonObject
        listOf("11987654321", "+55 (11) 98765-4321", "551187654321", "5511987654321@c.us", "187654321098765@lid")
            .forEach { assertEquals(it, "187654321098765@lid", m.s(it)) }
        assertEquals("5521912345678@c.us", m.s("joão pedro"))
        assertEquals("120363041234567890@g.us", m.s("120363041234567890"))
        assertEquals("120363041234567890@g.us", m.s("Família"))
        assertTrue(m.s("maria")!!.startsWith("AMB:"))
        assertEquals("FB:", m.s("fulano"))
        assertEquals("FB:5531900001111@c.us", m.s("5531900001111"))
    }

    @Test fun normalizesGroupMessages() {
        val n = o()["norm"]!!.jsonArray.map { it.jsonObject }
        assertEquals("5511987654321", n[0].s("author_phone"))
        assertEquals("Maria Silva", n[0].s("author_name"))
        assertTrue(n[0].s("text")!!.endsWith("…"))
        assertEquals("2025-11-29T07:08:20.000Z", n[0].s("ts"))
        val img = n[1]
        assertEquals("Achei aqui", img.s("text"))
        assertEquals("image/jpeg", img["media"]!!.jsonObject.s("mime"))
        assertEquals("3EB0A1", img["quoted"]!!.jsonObject.s("id"))
        assertFalse(img.toString().contains("/9j/"))
        assertEquals("boleto-dezembro.pdf", n[3]["media"]!!.jsonObject.s("filename"))
        assertEquals("true", n[3].s("from_me"))
        assertEquals("7", n[4]["media"]!!.jsonObject.s("duration"))
    }

    @Test fun cursorPagesWithoutGapsOrDuplicates() {
        val pages = o()["pages"]!!.jsonArray.map { it.jsonObject }
        val all = pages.flatMap { p -> p["ids"]!!.jsonArray.map { it.jsonPrimitive.content } }
        assertEquals(listOf("3EB0A6", "3EB0A5", "3EB0A4", "3EB0A2", "3EB0A1"), all)
        assertEquals("null", pages[2]["cursor"].toString())
    }

    @Test fun filters() {
        assertEquals(listOf("3EB0A5", "3EB0A4", "3EB0A2"), ids("media"))
        assertEquals(listOf("3EB0A4"), ids("mine"))
        assertEquals(listOf("3EB0A6", "3EB0A1"), ids("search"))
        assertFalse(ids("after").contains("3EB0A1"))
        assertEquals(listOf("3EB0A2", "3EB0A1"), ids("beforeDate"))
    }

    @Test fun boundsCompactAndPolicy() {
        val b = o()["bounds"]!!.jsonArray
        assertEquals("1764400100", b[1].jsonObject.s("t"))
        assertEquals("false_x@g.us_1", b[2].jsonObject.s("id"))
        assertEquals("true_5511@c.us_ABC", b[3].jsonObject.s("id"))
        val c = o()["compact"]!!.jsonObject
        assertEquals("true", c.s("shrunk"))
        assertTrue(c.s("size")!!.toInt() <= 24000)
        assertEquals("eu: 30", c["summary"]!!.jsonObject["authors"]!!.jsonArray[0].jsonPrimitive.content)
        val p = o()["policy"]!!.jsonObject
        assertEquals("true", p.s("lidPhoneBlocked")); assertEquals("true", p.s("other"))
    }
}
