package dev.fluwy.app.triggers.guided

import dev.fluwy.app.triggers.guided.GuidedSetup.Draft
import dev.fluwy.app.triggers.guided.GuidedSetup.Kind
import dev.fluwy.app.triggers.guided.GuidedSetup.Src
import dev.fluwy.app.triggers.guided.GuidedSetup.StepId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SetupIntentTest {
    @Test fun respostasCurtasNaoApagamIntencaoDeFluxo() {
        val h = listOf("Criar fluxo novo whatsapp", "Grupo Pulse Coding", "sim, só mensagens de outros")
        assertEquals(Kind.FLOW, SetupIntent.fromHistory(h))
        assertEquals(Kind.FLOW, SetupIntent.conflict(Kind.TRIGGER, h))
        assertEquals(Kind.TRIGGER, SetupIntent.fromHistory(h + "na verdade cria um gatilho nesse chat"))
        assertNull(SetupIntent.fromHistory(listOf("oi", "Grupo X")))
    }

    @Test fun frasesDeFluxo() {
        listOf("crie um fluxo", "Crie um fluxo que quando chegar mensagem no WhatsApp responda", "quero um workflow pra salvar e-mails na planilha",
            "monta um fluxo com gatilho do Gmail", "faz um fluxo de trabalho que me avise", "cria fluxos pra mim").forEach {
            assertEquals(it, Kind.FLOW, SetupIntent.classify(it))
        }
    }

    @Test fun frasesDeGatilho() {
        listOf("crie um gatilho quando chegar e-mail", "me acorde neste chat quando o João mandar mensagem", "coloca um gatilho aqui no chat",
            "não é fluxo, é gatilho deste chat").forEach { assertEquals(it, Kind.TRIGGER, SetupIntent.classify(it)) }
    }

    @Test fun neutroSegueAFerramenta() {
        assertNull(SetupIntent.classify("me avise quando chegar e-mail do banco"))
        assertNull(SetupIntent.conflict(Kind.TRIGGER, "me avise quando chegar mensagem"))
        assertEquals(Kind.FLOW, SetupIntent.conflict(Kind.TRIGGER, "crie um fluxo"))
        assertEquals(Kind.TRIGGER, SetupIntent.conflict(Kind.FLOW, "crie um gatilho neste chat"))
        assertNull(SetupIntent.conflict(Kind.FLOW, "crie um fluxo"))
    }

    @Test fun assistenteDeFluxoMontaNos() {
        val d0 = Draft(Kind.FLOW)
        val s = GuidedSetup.step(d0)
        assertTrue(s.title.contains("Gatilho do fluxo"))
        assertEquals(Src.WEBAPI.name, s.options.first().value)  // API Hub primeiro
        val d = d0.copy(source = Src.WHATSAPP, target = "123@c.us", targetLabel = "Maria", condition = "mensagem contém preço", action = "Responda o preço")
        assertEquals(StepId.CONFIRM, GuidedSetup.next(d))
        val sum = GuidedSetup.summary(d)
        assertTrue(sum, sum.contains("Nó 1 gatilho: WhatsApp · Maria") && sum.contains("Nó 2 se: mensagem contém preço") && sum.contains("Nó 3 ação: Responda o preço"))
        assertTrue(GuidedSetup.step(d.copy(condition = null)).title.contains("nó Se"))
    }
}
