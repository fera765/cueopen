package dev.fluwy.app.voice

import dev.fluwy.app.voice.dictation.DictationErrors
import dev.fluwy.app.voice.dictation.DictationMachine
import dev.fluwy.app.voice.dictation.DictationMachine.Cmd
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DictationMachineTest {
    private var t = 0L
    private val m = DictationMachine({ t })

    private fun segments(c: List<Cmd>) = c.filterIsInstance<Cmd.Segment>().map { it.text }
    private fun listen(c: List<Cmd>) = c.filterIsInstance<Cmd.Listen>().single()

    @Test fun fluxoNormalComReinicioAtrasado() {
        assertEquals(Cmd.Listen(0, recreate = true), m.start().single())
        val a = m.listening()
        assertEquals(listOf(Cmd.Partial("oi")), m.onPartial(a, "oi"))
        assertTrue(m.onPartial(a, "oi").isEmpty())                       // parcial repetido
        val r = m.onResults(a, "oi tudo bem")
        assertEquals(listOf("oi tudo bem"), segments(r))
        assertTrue(listen(r).delayMs >= 250 && !listen(r).recreate)       // mesmo reconhecedor, sem reinício imediato
        assertTrue(m.onResults(a, "oi tudo bem").isEmpty())               // onResults duplicado ignorado
        assertTrue(m.onError(a, DictationErrors.CLIENT).isEmpty())         // erro atrasado da tentativa encerrada
    }

    @Test fun erroSalvaParcialSemDuplicar() {
        m.start(); val a = m.listening()
        m.onPartial(a, "manda mensagem")
        val e = m.onError(a, DictationErrors.SPEECH_TIMEOUT)
        assertEquals(listOf("manda mensagem"), segments(e))
        assertTrue(segments(m.onResults(a, "manda mensagem")).isEmpty())
        val b = m.listening()
        assertTrue(m.onPartial(a, "velho").isEmpty())                     // callback da tentativa anterior
        assertEquals(listOf(Cmd.Partial("novo")), m.onPartial(b, "novo"))
    }

    @Test fun resultadoVazioUsaParcial() {
        m.start(); val a = m.listening()
        m.onPartial(a, "texto ao vivo")
        assertEquals(listOf("texto ao vivo"), segments(m.onResults(a, "")))
    }

    @Test fun busyCancelaEsperaERecriaSoSeRepetir() {
        m.start(); var a = m.listening()
        val first = m.onError(a, DictationErrors.BUSY)
        assertTrue(Cmd.CancelCurrent in first)
        assertTrue(listen(first).delayMs >= 800 && !listen(first).recreate)
        a = m.listening()
        assertTrue(listen(m.onError(a, DictationErrors.CLIENT)).recreate)
        a = m.listening(); m.onError(a, DictationErrors.CLIENT)
        a = m.listening()
        assertTrue(m.onError(a, DictationErrors.CLIENT).any { it is Cmd.Stop })
        assertEquals(DictationMachine.Phase.STOPPED, m.phase)
    }

    @Test fun silencioLongoPausaECancelIgnoraTudo() {
        m.start(); var a = m.listening()
        assertTrue(listen(m.onError(a, DictationErrors.NO_MATCH)).delayMs >= 400)
        t = 31_000; a = m.listening()
        assertTrue(m.onError(a, DictationErrors.NO_MATCH).any { it is Cmd.Stop })
        m.start(); a = m.listening(); m.cancel()
        assertTrue(m.onPartial(a, "x").isEmpty() && m.onResults(a, "x").isEmpty())
    }

    @Test fun permissaoPara() {
        m.start(); val a = m.listening()
        assertTrue(m.onError(a, DictationErrors.PERMISSIONS).any { it is Cmd.Stop })
    }
}
