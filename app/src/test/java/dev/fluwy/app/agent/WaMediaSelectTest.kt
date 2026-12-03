package dev.fluwy.app.agent

import dev.fluwy.app.browser.WebApiSchema
import dev.fluwy.app.data.SelectOption
import dev.fluwy.app.data.WebApi
import dev.fluwy.app.data.WebApiParam
import dev.fluwy.app.vault.PixAttach
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WaMediaSelectTest {
    private fun o(s: String) = Json.parseToJsonElement(s).jsonObject

    @Test fun attachWorkspacePathBecomesFilePath() {
        val n = WaMediaArgs.normalize("whatsapp_send_file", o("""{"to":"55119","attach":"img/foto.png"}"""))
        assertNull(n.error); assertEquals("img/foto.png", n.args["file_path"]!!.jsonPrimitive.content); assertTrue("attach" !in n.args)
    }

    @Test fun attachUrlAndDataUrlBecomeFile() {
        assertEquals("https://x.com/a.mp4", WaMediaArgs.normalize("whatsapp_send_file", o("""{"to":"1","attach":"https://x.com/a.mp4"}""")).args["file"]!!.jsonPrimitive.content)
        assertTrue(WaMediaArgs.normalize("whatsapp_send_file", o("""{"to":"1","image":"data:image/png;base64,AAA"}""")).args["file"]!!.jsonPrimitive.content.startsWith("data:"))
    }

    @Test fun missingFileGivesExactFieldError() {
        // Caso real do diag8: o modelo mandou só to/caption/type/confirmed.
        val n = WaMediaArgs.normalize("whatsapp_send_file", o("""{"to":"5511987573572","caption":"Pix de R$ 100,00","type":"image","confirmed":true}"""))
        assertTrue(n.error!!.contains("attach")); assertTrue(n.error!!.contains("file_path"))
    }

    @Test fun unresolvedPixHandleIsNotDroppedSilently() {
        assertTrue(WaMediaArgs.normalize("whatsapp_send_file", o("""{"to":"1","attach":"pix:abcdefghij"}""")).error!!.contains("pix:abcdefghij"))
    }

    @Test fun attachAndAsAcceptedByHubValidation() {
        val api = WebApi(slug = "whatsapp_send_file", name = "x", urlTemplate = "https://web.whatsapp.com/", code = "",
            params = listOf(WebApiParam("to", "string", "", true), WebApiParam("file", "string", "", false)))
        val (args, err) = WebApiSchema.check(api, o("""{"to":"1","attach":"pix:abcdefghij","as":"image"}"""))
        assertNull(err); assertEquals("pix:abcdefghij", args["attach"]!!.jsonPrimitive.content)
    }

    @Test fun pixCodeOnlyRoutesToSendText() {
        val a = o("""{"api":"whatsapp_send_file","args":{"to":"1","caption":"Cobrança","type":"image","attach":"pix:abcdefghij","as":"code"}}""")
        val f = PixAttach.find(a)!!
        val r = PixAttach.rewrite("webapi_call", a, f, "000201CODE", { ByteArray(0) }, { error("sem arquivo") })
        assertEquals("whatsapp_send_text", r.args["api"]!!.jsonPrimitive.content)
        val inner = r.args["args"]!!.jsonObject
        assertTrue(inner["text"]!!.jsonPrimitive.content.contains("000201CODE")); assertTrue("file" !in inner && "type" !in inner)
    }

    @Test fun pixImageGoesAsDataUrlFile() {
        val a = o("""{"api":"whatsapp_send_file","args":{"to":"1","attach":"pix:abcdefghij","as":"image"}}""")
        val r = PixAttach.rewrite("webapi_call", a, PixAttach.find(a)!!, "000201CODE", { byteArrayOf(1, 2, 3) }, { error("x") })
        assertTrue(r.args["args"]!!.jsonObject["file"]!!.jsonPrimitive.content.startsWith("data:image/png;base64,"))
    }

    @Test fun audioConversionDecidedByType() {
        assertEquals(WaMediaArgs.Audio.CONVERT_TO_OPUS, WaMediaArgs.audioPlan(WaMediaArgs.mimeOf("a.mp3"), voice = true))
        assertEquals(WaMediaArgs.Audio.AS_IS, WaMediaArgs.audioPlan(WaMediaArgs.mimeOf("a.mp3"), voice = false))
        assertEquals(WaMediaArgs.Audio.AS_IS, WaMediaArgs.audioPlan(WaMediaArgs.mimeOf("a.ogg"), voice = true))
        assertEquals(WaMediaArgs.Audio.AS_IS, WaMediaArgs.audioPlan(WaMediaArgs.mimeOf("v.mp4"), voice = true))
        assertEquals("image/webp", WaMediaArgs.mimeOf("s.webp")); assertEquals("audio/mpeg", WaMediaArgs.mimeOfDataUrl("data:audio/mpeg;base64,AA"))
    }

    @Test fun sizeLimits() {
        assertNull(WaMediaArgs.sizeError(1000, "image"))
        assertNotNull(WaMediaArgs.sizeError(2L * 1024 * 1024, "sticker"))
        assertNotNull(WaMediaArgs.sizeError(17L * 1024 * 1024, "video"))
    }

    @Test fun multipleRecipientsWithCap() {
        assertEquals(listOf("a", "b"), WaMediaArgs.recipients(o("""{"to":["a","b","a"]}""")))
        assertEquals(listOf("a", "b"), WaMediaArgs.recipients(o("""{"to":"a, b;\n"}""")))
        assertEquals(listOf("a", "b"), WaMediaArgs.recipients(o("""{"to":"[\"a\",\"b\"]"}""")))
        assertNull(WaMediaArgs.recipientsError(List(20) { "n$it" }))
        assertNotNull(WaMediaArgs.recipientsError(List(21) { "n$it" }))
        assertTrue(WaMediaArgs.multiSummary("whatsapp_send_file", List(8) { "n$it" }).contains("8 destinatários"))
    }

    @Test fun selectModelParsesFiltersAndAnswers() {
        val items = SelectModel.fromResult("""{"ok":true,"results":[{"id":"1@c.us","name":"Ana"},{"id":"2@c.us","name":"Bruno"},{"id":"1@c.us","name":"Ana"}]}""")
        assertEquals(2, items.size)
        assertEquals(listOf("Bruno"), SelectModel.filter(items, "bru").map { it.label })
        val all = SelectModel.toggleAll(emptySet(), items); assertEquals(2, all.size)
        assertEquals(0, SelectModel.toggleAll(all, items).size)
        assertEquals(listOf("1@c.us", "2@c.us"), SelectModel.answer(items, setOf("2@c.us", "1@c.us", "inventado"), multi = true))
        assertEquals(1, SelectModel.answer(items, setOf("2@c.us", "1@c.us"), multi = false).size)
        assertEquals(SelectOption("x", "x"), SelectModel.parseItems(Json.parseToJsonElement("""["x"]""").jsonArray).first())
        assertTrue(SelectModel.validSource("webapi:whatsapp_groups")); assertTrue(!SelectModel.validSource("rm -rf"))
    }
}

class WaMediaOtherApisTest {
    @Test fun locationUrlIsKept() {
        val a = Json.parseToJsonElement("""{"to":"1","lat":"1","lng":"2","url":"https://maps"}""").jsonObject
        val n = WaMediaArgs.normalize("whatsapp_send_location", a)
        assertNull(n.error); assertEquals("https://maps", n.args["url"]!!.jsonPrimitive.content)
    }
}
