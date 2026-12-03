package dev.fluwy.app.triggers.guided

import dev.fluwy.app.triggers.guided.GuidedSetup.Draft
import dev.fluwy.app.triggers.guided.GuidedSetup.Kind
import dev.fluwy.app.triggers.guided.GuidedSetup.Opt
import dev.fluwy.app.triggers.guided.GuidedSetup.Src
import dev.fluwy.app.triggers.guided.GuidedSetup.StepId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GuidedSetupTest {
    private fun answer(d: Draft, a: String, dyn: List<Opt> = emptyList()): Draft {
        val s = GuidedSetup.step(d, dyn); return GuidedSetup.apply(d, s.id, a, s.options)
    }

    @Test fun sequenciaCompletaWhatsApp() {
        var d = Draft(Kind.TRIGGER)
        assertEquals(StepId.SOURCE, GuidedSetup.next(d))
        d = answer(d, "WhatsApp"); assertEquals(Src.WHATSAPP, d.source)
        val chats = GuidedSetupOptions.whatsapp(listOf(Triple("5511999@c.us", "Maria", ""), Triple("123@g.us", "Família", "")))
        val target = GuidedSetup.step(d, chats)
        assertEquals(StepId.TARGET, target.id); assertTrue(target.dynamic)
        assertEquals(listOf("5511999@c.us", "123@g.us", GuidedSetup.ANY, GuidedSetup.OTHER), target.options.map { it.value })
        assertEquals("grupo", target.options[1].sub)
        d = answer(d, "5511999@c.us", chats); assertEquals("Maria", d.targetLabel)
        assertEquals(StepId.CONDITION, GuidedSetup.next(d))
        d = answer(d, "Qualquer mensagem nova"); assertEquals("", d.condition)
        d = answer(d, "Rascunho de resposta para aprovar"); assertTrue(d.action!!.contains("rascunho"))
        val c = GuidedSetup.step(d); assertEquals(StepId.CONFIRM, c.id); assertTrue(c.question.contains("Maria"))
        d = answer(d, "Confirmar"); assertEquals(StepId.DONE, GuidedSetup.next(d)); assertTrue(d.confirmed)
    }

    @Test fun outroPedeTextoLivreEAjustarVolta() {
        var d = Draft(Kind.FLOW, source = Src.WHATSAPP)
        d = answer(d, GuidedSetup.OTHER, emptyList()); assertEquals(StepId.OTHER, GuidedSetup.next(d))
        assertTrue(GuidedSetup.step(d).allowOther)
        d = answer(d, "Loja do João"); assertEquals("Loja do João", d.target)
        d = answer(d, "contém pedido"); d = answer(d, "Registrar numa planilha/nota")
        d = answer(d, "Ajustar"); assertEquals(StepId.CONDITION, GuidedSetup.next(d)); assertEquals("Loja do João", d.target)
        d = answer(d, "x"); d = answer(d, "y"); d = answer(d, "Cancelar"); assertTrue(d.cancelled)
    }

    @Test fun origemDetectadaNoPedido() {
        assertEquals(Src.WHATSAPP, GuidedSetup.detectSource("quando chegar mensagem no WhatsApp da Maria"))
        assertEquals(Src.GMAIL, GuidedSetup.detectSource("e-mail do banco"))
        assertEquals(null, GuidedSetup.detectSource("me lembre amanhã"))
    }

    @Test fun fontesDeOpcoes() {
        val p = listOf("""{"from":"a@x.com","labels":["INBOX","Clientes"]}""", """{"from":"a@x.com"}""", """{"sender":{"email":"b@y.com"}}""")
            .map { Json.parseToJsonElement(it) as JsonObject }
        val g = GuidedSetupOptions.gmail(p)
        assertEquals(listOf("from:a@x.com", "from:b@y.com", "label:Clientes"), g.map { it.value })
        assertEquals("gmail|c1", GuidedSetupOptions.connectors(listOf(Triple("gmail", "c1", "Meu Gmail"))).single().value)
        assertEquals("whatsapp_chats", GuidedSetup.targetSource(Src.WHATSAPP))
        // Fonte vazia/falhou: ainda há "Qualquer" e "Outro".
        assertEquals(listOf(GuidedSetup.ANY, GuidedSetup.OTHER), GuidedSetup.withExtras(emptyList()).map { it.value })
    }

    @Test fun limiteDePerguntasNaoBloqueiaConfiguracao() {
        assertEquals(SetupQuestionPolicy.SETUP, SetupQuestionPolicy.maxRounds(false, "cria um gatilho pra mim", emptyList()))
        assertEquals(SetupQuestionPolicy.SETUP, SetupQuestionPolicy.maxRounds(false, "me avisa", listOf("Origem WhatsApp")))
        assertEquals(SetupQuestionPolicy.NORMAL, SetupQuestionPolicy.maxRounds(false, "escreva um poema", listOf("Tom")))
        assertEquals(SetupQuestionPolicy.INTERVIEW, SetupQuestionPolicy.maxRounds(true, "escreva um poema", emptyList()))
    }
}
