package dev.fluwy.app.agent.learning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LoopBreakerTest {
    @Test fun mesmaFalhaRepetidaDisparaQuebraLoop() {
        val sid = "s1"
        LoopBreaker.clear(sid)
        val fp = LoopBreaker.fingerprint("youtube_transcript", "erro: o YouTube não liberou a transcrição agora")
        assertFalse(LoopBreaker.shouldBreak(LoopBreaker.recordFailure(sid, fp))) // 1ª
        assertTrue(LoopBreaker.shouldBreak(LoopBreaker.recordFailure(sid, fp)))  // 2ª -> quebra
    }

    @Test fun fingerprintIgnoraNumerosEIds() {
        val a = LoopBreaker.fingerprint("shell", "falhou em 1234ms id=ab12cd34ef56 code 7")
        val b = LoopBreaker.fingerprint("shell", "falhou em 9ms id=99887766ddee code 3")
        assertEquals(a, b) // mesma falha, só números/ids diferentes
    }

    @Test fun sucessoZeraContador() {
        val sid = "s2"
        LoopBreaker.clear(sid)
        val fp = LoopBreaker.fingerprint("web_fetch", "HTTP ### bloqueio")
        LoopBreaker.recordFailure(sid, fp)
        LoopBreaker.recordSuccess(sid, "web_fetch")
        assertFalse(LoopBreaker.shouldBreak(LoopBreaker.recordFailure(sid, fp))) // voltou a 1
    }

    @Test fun ferramentasDiferentesNaoSeMisturam() {
        val sid = "s3"
        LoopBreaker.clear(sid)
        LoopBreaker.recordFailure(sid, LoopBreaker.fingerprint("shell", "erro X"))
        assertFalse(LoopBreaker.shouldBreak(LoopBreaker.recordFailure(sid, LoopBreaker.fingerprint("web_fetch", "erro X"))))
    }
}
