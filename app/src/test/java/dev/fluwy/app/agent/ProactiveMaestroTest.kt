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

    // ── Proatividade que age, com permissão ──

    private fun cand(
        id: String = "c1", category: String = "organizar", tool: String? = null,
        tokens: Long = 100, reversible: Boolean = true, risk: ProactiveMaestro.Risk = ProactiveMaestro.Risk.LOW,
    ) = ProactiveMaestro.Candidate(id, category, "Arrumar a pasta", "Está bagunçada há dias", tool, tokens, reversible, risk)

    private fun perm() = ProactiveMaestro.Permission(
        enabled = true,
        allowed = setOf(ProactiveMaestro.Category.ORGANIZAR, ProactiveMaestro.Category.RASCUNHO),
        maxActionsPerDay = 3, maxTokensPerDay = 1_000,
    )

    @Test fun dentro_da_permissao_e_baixo_risco_age() {
        val d = ProactiveMaestro.decide(cand(), perm(), ProactiveMaestro.Usage())
        assertTrue(d is ProactiveMaestro.Decision.Act)
    }

    @Test fun sem_permissao_vira_proposta_nunca_acao() {
        // Padrão (desligado) e categoria fora da allowlist: proposta, não ação silenciosa.
        assertTrue(ProactiveMaestro.decide(cand(), ProactiveMaestro.Permission(), ProactiveMaestro.Usage())
            is ProactiveMaestro.Decision.Propose)
        assertTrue(ProactiveMaestro.decide(cand(category = "pesquisa"), perm(), ProactiveMaestro.Usage())
            is ProactiveMaestro.Decision.Propose)
        assertTrue(ProactiveMaestro.decide(cand(category = "categoria_inventada"), perm(), ProactiveMaestro.Usage())
            is ProactiveMaestro.Decision.Propose)
    }

    @Test fun irreversivel_risco_alto_e_sensivel_nunca_agem_mesmo_permitidos() {
        assertTrue(ProactiveMaestro.decide(cand(reversible = false), perm(), ProactiveMaestro.Usage())
            is ProactiveMaestro.Decision.Propose)
        assertTrue(ProactiveMaestro.decide(cand(risk = ProactiveMaestro.Risk.HIGH), perm(), ProactiveMaestro.Usage())
            is ProactiveMaestro.Decision.Propose)
        assertTrue(ProactiveMaestro.decide(cand(risk = ProactiveMaestro.Risk.MEDIUM), perm(), ProactiveMaestro.Usage())
            is ProactiveMaestro.Decision.Propose)
        // Ferramenta sensível (envio) dentro de categoria permitida continua sendo proposta.
        assertTrue(ProactiveMaestro.decide(cand(tool = "send_email"), perm(), ProactiveMaestro.Usage())
            is ProactiveMaestro.Decision.Propose)
        assertTrue(ProactiveMaestro.decide(cand(tool = "wallet_transfer"), perm(), ProactiveMaestro.Usage())
            is ProactiveMaestro.Decision.Propose)
    }

    @Test fun orcamento_do_dia_limita_acoes_e_tokens() {
        assertTrue(ProactiveMaestro.decide(cand(), perm(), ProactiveMaestro.Usage(actions = 3, tokens = 0))
            is ProactiveMaestro.Decision.Propose)
        assertTrue(ProactiveMaestro.decide(cand(tokens = 200), perm(), ProactiveMaestro.Usage(actions = 0, tokens = 900))
            is ProactiveMaestro.Decision.Propose)
        assertTrue(ProactiveMaestro.decide(cand(tokens = 100), perm(), ProactiveMaestro.Usage(actions = 2, tokens = 900))
            is ProactiveMaestro.Decision.Act)
    }

    @Test fun duplicada_e_invalida_sao_skip() {
        assertTrue(ProactiveMaestro.decide(cand(), perm(), ProactiveMaestro.Usage(), doneIds = setOf("c1"))
            is ProactiveMaestro.Decision.Skip)
        assertTrue(ProactiveMaestro.decide(cand().copy(reason = ""), perm(), ProactiveMaestro.Usage())
            is ProactiveMaestro.Decision.Skip)
    }

    @Test fun plan_debita_orcamento_e_nao_repete_id() {
        val list = listOf(cand("a", tokens = 600), cand("b", tokens = 600), cand("a", tokens = 10), cand("c", category = "pesquisa"))
        val decisions = ProactiveMaestro.plan(list, perm(), ProactiveMaestro.Usage())
        assertTrue(decisions[0] is ProactiveMaestro.Decision.Act)       // 600 de 1000
        assertTrue(decisions[1] is ProactiveMaestro.Decision.Propose)   // estouraria o orçamento
        assertTrue(decisions[2] is ProactiveMaestro.Decision.Skip)      // id repetido na lista
        assertTrue(decisions[3] is ProactiveMaestro.Decision.Propose)   // fora da allowlist
    }

    @Test fun fromIds_descarta_categoria_desconhecida() {
        val p = ProactiveMaestro.Permission.fromIds(true, listOf("organizar", "apagar_tudo", "RASCUNHO"), 5, 10_000)
        assertEquals(setOf(ProactiveMaestro.Category.ORGANIZAR, ProactiveMaestro.Category.RASCUNHO), p.allowed)
    }

    @Test fun usoDiarioPersisteEReseta() {
        // Mesmo dia: carrega o que estava salvo nas Settings (uso e ids tratados).
        val mesmo = ProactiveMaestro.carryOver("2026-12-14", 2, 1_234, listOf("x", "y"), "2026-12-14")
        assertEquals(2, mesmo.usage.actions)
        assertEquals(1_234, mesmo.usage.tokens)
        assertEquals(setOf("x", "y"), mesmo.handled)
        // Dia diferente (virada) ou primeiro uso: zera uso e ids tratados.
        val novo = ProactiveMaestro.carryOver("2026-12-13", 2, 1_234, listOf("x", "y"), "2026-12-14")
        assertEquals(0, novo.usage.actions)
        assertEquals(0, novo.usage.tokens)
        assertTrue(novo.handled.isEmpty())
        assertEquals("2026-12-14", novo.day)
        val vazio = ProactiveMaestro.carryOver("", 0, 0, emptyList(), "2026-12-14")
        assertEquals(0, vazio.usage.actions)
        assertTrue(vazio.handled.isEmpty())
    }

    @Test fun pesquisaSempreProposta() {
        // Mesmo liberada e marcada como reversível/baixo risco, pesquisa nunca vira Act: só proposta.
        val permComPesquisa = ProactiveMaestro.Permission(
            enabled = true,
            allowed = setOf(ProactiveMaestro.Category.PESQUISA, ProactiveMaestro.Category.ORGANIZAR),
            maxActionsPerDay = 5, maxTokensPerDay = 100_000,
        )
        val d = ProactiveMaestro.decide(cand(category = "pesquisa"), permComPesquisa, ProactiveMaestro.Usage())
        assertTrue(d is ProactiveMaestro.Decision.Propose)
    }

    @Test fun executoresReversiveisSaoAcoesQuandoLiberados() {
        // Reversibilidade pela política: ORGANIZAR, ARQUIVO e AGENDA (reversíveis, baixo risco) viram Act quando liberados.
        val perm = ProactiveMaestro.Permission(
            enabled = true,
            allowed = setOf(ProactiveMaestro.Category.ORGANIZAR, ProactiveMaestro.Category.ARQUIVO, ProactiveMaestro.Category.AGENDA),
            maxActionsPerDay = 5, maxTokensPerDay = 100_000,
        )
        listOf("organizar", "arquivo", "agenda").forEach { cat ->
            val d = ProactiveMaestro.decide(cand(id = "c-$cat", category = cat, tokens = 0), perm, ProactiveMaestro.Usage())
            assertTrue("categoria $cat deveria ser Act", d is ProactiveMaestro.Decision.Act)
        }
        // Se marcada como irreversível, qualquer uma volta a ser proposta (defesa da política).
        assertTrue(ProactiveMaestro.decide(cand(category = "arquivo", reversible = false), perm, ProactiveMaestro.Usage())
            is ProactiveMaestro.Decision.Propose)
    }

    @Test fun relatorio_mostra_feito_e_proposta_com_motivo() {
        val records = listOf(
            ProactiveMaestro.ActionRecord(1, "a", "organizar", "Arrumar a pasta", "Estava bagunçada", "feito", "Permitido", 120),
            ProactiveMaestro.ActionRecord(2, "b", "pesquisa", "Pesquisar preços", "Você pediu ontem", "proposta", "Fora das permissões"),
        )
        val text = ProactiveMaestro.buildActionReport(records)!!
        assertTrue(text.contains("Fiz por você"))
        assertTrue(text.contains("Arrumar a pasta"))
        assertTrue(text.contains("aguardando a sua aprovação"))
        assertTrue(text.contains("não executei"))
        assertNull(ProactiveMaestro.buildActionReport(emptyList()))
    }
}
