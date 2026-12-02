package dev.fluwy.app.voice

import dev.fluwy.app.voice.dictation.Dictation
import dev.fluwy.app.voice.dictation.DictationErrors
import dev.fluwy.app.voice.dictation.DictationSegments
import dev.fluwy.app.voice.dictation.DictationText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DictationTest {
    @Test fun juncaoDeSegmentos() {
        assertEquals("oi tudo bem", DictationSegments.join("oi", "tudo bem"))
        assertEquals("manda o relatório para o João amanhã", DictationSegments.join("manda o relatório para", "relatório para o João amanhã"))
        assertEquals("abre o chat agora", DictationSegments.join("abre o chat agora", "chat agora"))  // reenvio do fim
        assertEquals("não não", DictationSegments.join("não", "não"))                              // repetição legítima
        assertEquals("a b", DictationSegments.join("a", " b "))
        assertEquals("texto", DictationSegments.join("texto", ""))
    }

    @Test fun estados() {
        var d = Dictation().record()
        assertEquals(Dictation.State.RECORDING, d.state)
        d = d.onPartial("abre o").onSegment("abre o terminal").onPartial("e lista")
        assertEquals("abre o terminal e lista", d.preview)
        val (paused, piece) = d.pause()
        assertEquals(Dictation.State.PAUSED, paused.state)
        assertEquals("Abre o terminal e lista.", piece)
        assertEquals("", paused.onPartial("ignorado").preview)             // pausado não recebe texto atrasado
        val resumed = paused.record().onSegment("mais coisa")
        assertEquals("mais coisa", resumed.preview)                        // continua sem repetir o já inserido
        val closed = resumed.close()
        assertEquals(Dictation.State.CLOSED, closed.state)
        assertEquals("", closed.onSegment("depois do X").preview)          // X descarta
        assertEquals("Mais coisa.", resumed.send().second)
    }

    @Test fun pontuacao() {
        assertEquals("Oi, tudo bem?", DictationText.polish("oi vírgula tudo bem ponto de interrogação"))
        assertEquals("Quando é a reunião?", DictationText.polish("quando é a reunião"))
        assertEquals("Manda no WhatsApp e no e-mail.", DictationText.polish("manda no whatsapp e no e mail"))
        assertEquals("Primeira. Segunda frase.", DictationText.polish("primeira ponto final segunda frase"))
        assertEquals("Oi", DictationText.polish("oi"))
        assertEquals("", DictationText.polish("   "))
        assertEquals("Linha um\nLinha dois.", DictationText.polish("linha um nova linha linha dois"))
    }

    @Test fun insereNoCursor() {
        assertEquals("Olá mundo" to 9, DictationText.insertAt("Olá", 3, 3, "Mundo"))
        assertEquals("Fim. Novo texto." to 16, DictationText.insertAt("Fim.", 4, 4, "Novo texto."))
        val (t, cur) = DictationText.insertAt("abc xyz", 4, 4, "Meio.")
        assertEquals("abc meio. xyz", t); assertEquals(9, cur)
        assertEquals("Texto" to 5, DictationText.insertAt("", 0, 0, "Texto"))
    }

    @Test fun erros() {
        assertEquals(DictationErrors.Action.Restart, DictationErrors.decide(DictationErrors.NO_MATCH, false, 0, 1_000))
        assertTrue(DictationErrors.decide(DictationErrors.NO_MATCH, false, 0, 31_000) is DictationErrors.Action.Stop)
        assertEquals(DictationErrors.Action.UseSystem, DictationErrors.decide(DictationErrors.LANGUAGE_UNAVAILABLE, true, 0, 0))
        assertTrue(DictationErrors.decide(DictationErrors.BUSY, false, 0, 0) is DictationErrors.Action.Recreate)
        assertTrue(DictationErrors.decide(DictationErrors.NETWORK, false, 3, 0) is DictationErrors.Action.Stop)
        assertTrue(DictationErrors.decide(DictationErrors.PERMISSIONS, true, 0, 0) is DictationErrors.Action.Stop)
    }
}
