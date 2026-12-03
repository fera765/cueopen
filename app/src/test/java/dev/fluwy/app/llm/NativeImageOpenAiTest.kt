package dev.fluwy.app.llm

import dev.fluwy.app.data.ProviderModels
import dev.fluwy.app.llm.NativeImage.Kind
import dev.fluwy.app.llm.auth.WireProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class NativeImageOpenAiTest {
    private val png = Base64.getEncoder().encodeToString(ByteArray(64) { it.toByte() })

    @Test fun chatGptSemDependerDeNomeOuCache() {
        val p = NativeImage.route("https://chatgpt.com/backend-api/codex", WireProtocol.RESPONSES, "gpt-5.1-codex", emptyList())
        assertEquals(Kind.RESPONSES_TOOL, p?.kind); assertEquals("gpt-5.1-codex", p?.model)
        assertEquals(Kind.RESPONSES_TOOL, NativeImage.route("https://chatgpt.com/backend-api/codex", WireProtocol.RESPONSES, "o4-mini", emptyList())?.kind)
    }

    @Test fun chaveOpenAiSemCatalogoUsaGptImage() {
        val p = NativeImage.route("https://api.openai.com/v1", WireProtocol.CHAT_COMPLETIONS, "gpt-4.1-mini", emptyList())
        assertEquals(Kind.IMAGES_API, p?.kind); assertEquals("gpt-image-1", p?.model)
        val p2 = NativeImage.route("https://api.openai.com/v1", WireProtocol.CHAT_COMPLETIONS, "gpt-5", listOf(ProviderModels.Model("gpt-image-1", "a"), ProviderModels.Model("gpt-image-2", "b")))
        assertEquals("gpt-image-2", p2?.model)
        assertEquals("gpt-image-1", NativeImage.route("https://api.openai.com/v1", WireProtocol.CHAT_COMPLETIONS, "gpt-image-1", emptyList())?.model)
    }

    @Test fun planoB() {
        val b = NativeImage.fallback("https://api.openai.com/v1", NativeImage.Plan(Kind.RESPONSES_TOOL, "gpt-5"))
        assertEquals(Kind.IMAGES_API, b?.kind); assertEquals("gpt-image-1", b?.model)
        assertNull(NativeImage.fallback("https://chatgpt.com/backend-api/codex", NativeImage.Plan(Kind.RESPONSES_TOOL, "gpt-5")))
    }

    @Test fun requisicoes() {
        val (path, body) = NativeImageClient.body(NativeImage.Plan(Kind.IMAGES_API, "gpt-image-1"), "um gato")
        assertEquals("images/generations", path)
        assertEquals("\"gpt-image-1\"", body["model"].toString()); assertFalse(body.containsKey("response_format"))
        val (_, r) = NativeImageClient.body(NativeImage.Plan(Kind.RESPONSES_TOOL, "gpt-5"), "um gato")
        assertTrue(r["tools"].toString().contains("\"image_generation\"")); assertEquals("true", r["stream"].toString()); assertEquals("false", r["store"].toString())
    }

    @Test fun streamComParciaisEFinal() {
        val sse = """
            data: {"type":"response.image_generation_call.partial_image","partial_image_b64":"$png","partial_image_index":0}
            data: {"type":"response.output_item.done","item":{"type":"image_generation_call","id":"ig_1","status":"completed","result":"$png","output_format":"png"}}
            data: {"type":"response.completed","response":{"output":[{"type":"image_generation_call","id":"ig_1","result":"$png"}]}}
        """.trimIndent()
        val out = NativeImage.parse(sse)
        assertEquals(1, out.size); assertEquals("image/png", (out[0] as NativeImage.Out.Bytes).mime)
        assertEquals(1, NativeImage.parse("""{"created":1,"data":[{"b64_json":"$png"}]}""").size)
    }
}
