package dev.fluwy.app.llm

import dev.fluwy.app.data.ProviderModels
import dev.fluwy.app.llm.NativeImage.Kind
import dev.fluwy.app.llm.auth.WireProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class NativeImageTest {
    private val png = ByteArray(64) { it.toByte() }
    private val b64 = Base64.getEncoder().encodeToString(png)
    private fun m(id: String, out: Set<String> = setOf("text")) = ProviderModels.Model(id, id, outputModalities = out)

    @Test fun roteamentoPorCapacidade() {
        val or = "https://openrouter.ai/api/v1"
        assertEquals(NativeImage.Plan(Kind.CHAT_MODALITIES, "google/gemini-2.5-flash-image"),
            NativeImage.route(or, WireProtocol.CHAT_COMPLETIONS, "google/gemini-2.5-flash-image", listOf(m("google/gemini-2.5-flash-image", setOf("image", "text")))))
        // Ativo só texto: usa o modelo de imagem do catálogo do mesmo provedor.
        assertEquals(NativeImage.Plan(Kind.CHAT_MODALITIES, "img/x"),
            NativeImage.route(or, WireProtocol.CHAT_COMPLETIONS, "a/texto", listOf(m("a/texto"), m("img/x", setOf("image")))))
        assertEquals(Kind.IMAGES_API, NativeImage.route("https://api.openai.com/v1", WireProtocol.CHAT_COMPLETIONS, "gpt-4o", listOf(m("gpt-4o"), m("gpt-image-1")))?.kind)
        assertEquals(Kind.RESPONSES_TOOL, NativeImage.route("https://chatgpt.com/backend-api/codex", WireProtocol.RESPONSES, "gpt-5", emptyList())?.kind)
        assertEquals(Kind.CHAT_MODALITIES, NativeImage.route("https://generativelanguage.googleapis.com/v1beta/openai", WireProtocol.CHAT_COMPLETIONS, "gemini-2.5-flash-image", emptyList())?.kind)
        assertNull(NativeImage.route(or, WireProtocol.CHAT_COMPLETIONS, "a/texto", listOf(m("a/texto"))))
        assertNull(NativeImage.route("https://api.anthropic.com/v1", WireProtocol.ANTHROPIC_MESSAGES, "claude-x", emptyList()))
    }

    @Test fun catalogoLeModalidades() {
        val list = ProviderModels.parseCatalog("""{"data":[{"id":"a","architecture":{"output_modalities":["image","text"]}},{"id":"b","architecture":{"modality":"text+image->text"}}]}""")
        assertEquals(setOf("image", "text"), list[0].outputModalities)
        assertEquals(setOf("text"), list[1].outputModalities)
    }

    private fun bytes(body: String) = NativeImage.parse(body).single() as NativeImage.Out.Bytes

    @Test fun parsingDasRespostas() {
        assertTrue(bytes("""{"data":[{"b64_json":"$b64"}]}""").data.contentEquals(png))
        assertEquals(NativeImage.Out.Url("https://x.com/a.png"), NativeImage.parse("""{"data":[{"url":"https://x.com/a.png","revised_prompt":"p"}]}""").single())
        val chat = """{"choices":[{"message":{"content":"ok","images":[{"type":"image_url","image_url":{"url":"data:image/jpeg;base64,$b64"}}]}}]}"""
        assertEquals("image/jpeg", bytes(chat).mime)
        assertTrue(bytes("""{"candidates":[{"content":{"parts":[{"inlineData":{"mimeType":"image/png","data":"$b64"}}]}}]}""").data.contentEquals(png))
        val sse = "event: response.output_item.done\ndata: {\"type\":\"response.output_item.done\",\"item\":{\"type\":\"image_generation_call\",\"result\":\"$b64\"}}\n\n" +
            "data: {\"type\":\"response.completed\",\"response\":{\"output\":[{\"type\":\"image_generation_call\",\"result\":\"$b64\"}]}}\n"
        assertTrue(bytes(sse).data.contentEquals(png))  // duplicada no completed: uma só
        assertTrue(NativeImage.parse("""{"choices":[{"message":{"content":"sem imagem"}}]}""").isEmpty())
        assertTrue(NativeImage.parse("""{"data":[{"url":"http://inseguro/a.png"}]}""").isEmpty())
    }
}
