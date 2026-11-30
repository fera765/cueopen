package dev.fluwy.app.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceOrderImageTest {
    @Test fun intencaoDeImagem() {
        assertTrue(SourceOrder.imageIntent("Cria uma ilustração de um gato astronauta"))
        assertTrue(SourceOrder.imageIntent("faz um logo pra minha padaria"))
        assertTrue(SourceOrder.imageIntent("gera uma thumbnail para o vídeo"))
        assertTrue(SourceOrder.imageIntent("desenha um dragão"))
        assertFalse(SourceOrder.imageIntent("faz um logo em SVG"))
        assertFalse(SourceOrder.imageIntent("descreva esta imagem"))
        assertFalse(SourceOrder.imageIntent("qual a previsão do tempo"))
    }

    @Test fun geradorDeImagem() {
        assertTrue(SourceOrder.isImageGenerator("duck_image", "Imagem DuckDuckGo", "gera imagens por IA"))
        assertFalse(SourceOrder.isImageGenerator("whatsapp_search", "Busca", "procura conversas"))
    }

    @Test fun avisoAntesDeDesenharPorCodigo() {
        val t = SourceOrder.nextTurn(null, 1, listOf("duck_image"), image = true)
        assertEquals(listOf("duck_image"), SourceOrder.nudge(t, "file_write"))
        assertNull(SourceOrder.nudge(SourceOrder.recordCall(t, "webapi_call", "duck_image"), "file_write"))
        assertNull(SourceOrder.nudge(SourceOrder.nextTurn(null, 2, listOf("x")), "file_write"))
    }
}
