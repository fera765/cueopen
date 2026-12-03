package dev.fluwy.app.llm

import dev.fluwy.app.data.Settings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageCapabilityTest {
    private val raw = """Provedor respondeu HTTP 401: { "error": { "message": "This ChatPass credential is not authorized for the requested operation.", "type": "rejected_by_hardened_oauth_boundary", "param": null }, "status": 401 }"""

    @After fun reset() = ImageCapability.resetForTests()

    @Test fun siwcNaoGeraImagemPorPolitica() {
        assertFalse(ImageCapability.allowed("https://api.openai.com/v1", "oauth:chatgpt"))
        assertTrue(ImageCapability.allowed("https://api.openai.com/v1", "sk-abc"))
    }

    @Test fun recusaDeLimiteFicaMemorizadaEPersistida() {
        var saved = emptySet<String>()
        ImageCapability.store = object : ImageCapability.Store { override fun load() = saved; override fun save(keys: Set<String>) { saved = keys } }
        assertTrue(ImageCapability.isBoundaryRejection(raw))
        assertFalse(ImageCapability.isBoundaryRejection("HTTP 500: boom"))
        ImageCapability.markDenied("https://openrouter.ai/api/v1", "k1")
        assertFalse(ImageCapability.allowed("https://openrouter.ai/api/v1", "k1"))
        assertTrue(ImageCapability.allowed("https://openrouter.ai/api/v1", "k2"))
        assertEquals(1, saved.size)
        ImageCapability.resetForTests()
        ImageCapability.store = object : ImageCapability.Store { override fun load() = saved; override fun save(keys: Set<String>) {} }
        assertFalse(ImageCapability.allowed("https://openrouter.ai/api/v1", "k1"))
    }

    @Test fun erroCurtoSemJsonCru() {
        val m = ImageCapability.shortError(raw)
        assertEquals("HTTP 401: This ChatPass credential is not authorized for the requested operation.", m)
        assertFalse(m.contains("{"))
    }

    @Test fun candidatosIncluemOutrosProvedores() {
        val s = Settings(baseUrl = "https://api.openai.com/v1", apiKey = "oauth:chatgpt", model = "gpt-6-luna",
            savedProviders = mapOf("openai" to listOf("sk-x", "https://api.openai.com/v1", "gpt-5", "", ""),
                "dup" to listOf("oauth:chatgpt", "https://api.openai.com/v1", "", "", "")))
        val c = ImageCapability.candidates(s, "")
        assertEquals(2, c.size); assertEquals("sk-x", c[1].first.apiKey)
        assertFalse(ImageCapability.allowed(c[0].first.baseUrl, c[0].first.apiKey))
        assertTrue(ImageCapability.allowed(c[1].first.baseUrl, c[1].first.apiKey))
    }

    @Test fun geradoresDoHub() {
        assertTrue(ImageCapability.isImageGenerator("duck_image", "Duck imagem"))
        assertFalse(ImageCapability.isImageGenerator("whatsapp_send_file", "Enviar arquivo"))
        assertFalse(ImageCapability.isImageGenerator("whatsapp_download_image", "Baixar"))
    }
}
