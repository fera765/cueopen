package dev.fluwy.app.agent.learning

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PreFinishVerifyTest {
    @Test fun pedeVerificacaoUmaVezQuandoHouveTrabalho() {
        val sid = "p1"; PreFinishVerify.clear(sid)
        assertTrue(PreFinishVerify.shouldNudge(sid, listOf("shell", "finish")))   // 1ª vez -> pede
        assertFalse(PreFinishVerify.shouldNudge(sid, listOf("shell", "finish")))  // 2ª vez -> conclui
    }

    @Test fun naoPedeSemTrabalhoVerificavel() {
        val sid = "p2"; PreFinishVerify.clear(sid)
        assertFalse(PreFinishVerify.shouldNudge(sid, listOf("ask_question", "complete_step")))
    }

    @Test fun fimDeTarefaReiniciaParaProximaTarefa() {
        val sid = "p3"; PreFinishVerify.clear(sid)
        assertTrue(PreFinishVerify.shouldNudge(sid, listOf("webapi_call")))
        PreFinishVerify.clear(sid)
        assertTrue(PreFinishVerify.shouldNudge(sid, listOf("webapi_call")))
    }
}
