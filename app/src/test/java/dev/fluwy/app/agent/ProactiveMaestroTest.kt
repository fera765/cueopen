package dev.fluwy.app.agent

import dev.fluwy.app.data.FluwyChat
import dev.fluwy.app.data.Session
import dev.fluwy.app.data.SessionStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProactiveMaestroTest {

    private fun s(id: String, title: String, status: SessionStatus, updatedAt: Long = 1000,
                  videoMode: Boolean = false, sectionId: String? = null) =
        Session(id = id, title = title, status = status, updatedAt = updatedAt, videoMode = videoMode, sectionId = sectionId)

    @Test fun sem_nada_relevante_nao_gera_brief() {
        val sessions = listOf(
            s("a", "Conversa", SessionStatus.IDLE),
            s("b", "Outra", SessionStatus.SLEEPING),
        )
        assertNull(ProactiveMaestro.buildBrief(sessions, since = 0, now = 10_000))
    }

    @Test fun decisao_pendente_marca_needsDecision() {
        val sessions = listOf(s("a", "Planilha de custos", SessionStatus.WAITING_USER))
        val b = ProactiveMaestro.buildBrief(sessions, since = 0, now = 10_000)!!
        assertTrue(b.needsDecision)
        assertTrue(b.text.contains("Precisa da sua decisão"))
        assertTrue(b.text.contains("Planilha de custos"))
        assertTrue(b.headline.contains("esperando decisão"))
    }

    @Test fun concluida_recente_entra_travada_tambem() {
        val sessions = listOf(
            s("a", "Vídeo do produto", SessionStatus.DONE, updatedAt = 5_000, videoMode = true),
            s("b", "Scraper", SessionStatus.ERROR, updatedAt = 5_000),
        )
        val b = ProactiveMaestro.buildBrief(sessions, since = 1_000, now = 10_000)!!
        assertTrue(b.text.contains("Vídeo do produto"))     // chat de vídeo entra no brief
        assertTrue(b.text.contains("Scraper"))
        assertTrue(b.needsDecision)                          // travada conta como "precisa de você"
    }

    @Test fun concluida_antes_do_ultimo_brief_nao_conta() {
        val sessions = listOf(s("a", "Velha", SessionStatus.DONE, updatedAt = 500))
        assertNull(ProactiveMaestro.buildBrief(sessions, since = 1_000, now = 10_000))
    }

    @Test fun exclui_fluwy_e_membros_de_secao() {
        val sessions = listOf(
            s(FluwyChat.ID, "Fluwy", SessionStatus.WAITING_USER),
            s("m", "Membro", SessionStatus.WAITING_USER, sectionId = "sec1"),
        )
        assertNull(ProactiveMaestro.buildBrief(sessions, since = 0, now = 10_000))
    }

    @Test fun concluida_sem_decisao_nao_marca_needsDecision() {
        val sessions = listOf(s("a", "Relatório", SessionStatus.DONE, updatedAt = 5_000))
        val b = ProactiveMaestro.buildBrief(sessions, since = 1_000, now = 10_000)!!
        assertFalse(b.needsDecision)
        assertEquals(true, b.text.contains("Concluídas"))
    }
}
