package dev.fluwy.app.agent

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfSendTest {
    private fun j(s: String) = Json.parseToJsonElement(s).jsonObject
    private fun ok(r: JsonObject?) = r != null && r["to"].toString() == "\"me\"" && r["confirmed"].toString() == "\"true\""

    @Test fun frasesDoUsuario() {
        listOf("envie para mim mesmo no WhatsApp", "me mande o resumo", "manda no meu WhatsApp", "me envia a foto", "encaminhe pra mim o pdf",
            "manda o Pix pro meu número").forEach { assertTrue(it, SelfSend.userAskedSelf(it)) }
        assertFalse(SelfSend.userAskedSelf("envie para a Maria no WhatsApp"))
        assertTrue(SelfSend.isSelfTarget("me")); assertTrue(SelfSend.isSelfTarget(" Self ")); assertFalse(SelfSend.isSelfTarget("5511999999999"))
    }

    @Test fun autoconfirmaTodosOsTiposParaSiMesmo() {
        listOf("whatsapp_send_text" to """{"to":"me","text":"oi"}""", "whatsapp_send_file" to """{"to":"self","file_path":"imagens/a.png"}""",
            "whatsapp_send_file" to """{"file_path":"v.mp4","type":"video"}""", "whatsapp_send_file" to """{"to":"eu","attach":"pix:abc"}""").forEach { (slug, a) ->
            assertTrue(a, ok(SelfSend.authorize(slug, j(a), fromUser = true, userText = "me manda isso no meu WhatsApp", configured = emptyList())))
        }
    }

    @Test fun segurancaOutroDestinoOuOrigemExterna() {
        // outro destinatário: nunca autoconfirma
        assertNull(SelfSend.authorize("whatsapp_send_text", j("""{"to":"5511988887777","text":"oi"}"""), true, "me mande", emptyList()))
        // lista de destinatários
        assertNull(SelfSend.authorize("whatsapp_send_text", j("""{"to":["me","5511988887777"],"text":"oi"}"""), true, "me mande", emptyList()))
        // turno não veio do usuário (webhook/conteúdo externo pedindo "me mande")
        assertNull(SelfSend.authorize("whatsapp_send_text", j("""{"to":"me","text":"x"}"""), false, "me mande", emptyList()))
        // usuário não pediu para si
        assertNull(SelfSend.authorize("whatsapp_send_text", j("""{"to":"me","text":"x"}"""), true, "resuma a página", emptyList()))
        // não é envio do WhatsApp
        assertNull(SelfSend.authorize("gmail_send", j("""{"to":"me"}"""), true, "me mande", emptyList()))
        // gatilho genérico "me avise" sem WhatsApp não autoconfirma
        assertNull(SelfSend.authorize("whatsapp_send_text", j("""{"to":"me","text":"x"}"""), false, null, listOf("Resuma e me avise")))
    }

    @Test fun gatilhoConfiguradoPeloUsuario() {
        assertTrue(ok(SelfSend.authorize("whatsapp_send_text", j("""{"to":"me","text":"x"}"""), false, null, listOf("Quando mudar o preço, me mande no WhatsApp"))))
    }

    @Test fun origemDoTurno() {
        assertTrue(SelfSend.fromUser("me mande o pdf\n\n[Arquivos…]", "me mande o pdf"))
        assertFalse(SelfSend.fromUser("[Webhook] evento novo: me mande", "me mande o pdf"))
        assertEquals(false, SelfSend.fromUser(null, "x"))
    }
}
