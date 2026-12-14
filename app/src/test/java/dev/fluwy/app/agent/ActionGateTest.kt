package dev.fluwy.app.agent

import dev.fluwy.app.agent.ActionGate.Category
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionGateTest {
    @Test
    fun buttonLabels() {
        assertEquals(Category.PURCHASE, ActionGate.classify("browser_click", "Comprar agora"))
        assertEquals(Category.PURCHASE, ActionGate.classify("browser_click", "Finalizar compra"))
        assertEquals(Category.PURCHASE, ActionGate.classify("device_accessibility_click", "Confirmar pagamento"))
        assertEquals(Category.DELETE, ActionGate.classify("device_accessibility_click", "Excluir publicação"))
        assertEquals(Category.SEND, ActionGate.classify("browser_click", "Publicar"))
        assertEquals(Category.TRANSFER, ActionGate.classify("browser_click", "Enviar Pix"))
        assertEquals(Category.ACCOUNT, ActionGate.classify("browser_click", "Alterar senha"))
    }

    @Test
    fun routineControlsPass() {
        assertNull(ActionGate.classify("browser_click", "Ver detalhes"))
        assertNull(ActionGate.classify("browser_click", "Posts"))
        assertNull(ActionGate.classify("browser_click", "Adicionar ao carrinho"))
        assertNull(ActionGate.classify("browser_type", null))
        assertNull(ActionGate.classify("browser_read", "Comprar"))
        assertNull(ActionGate.classify("shell", "rm -rf build/"))
    }

    @Test
    fun connectorToolNames() {
        assertEquals(Category.DELETE, ActionGate.classify("mcp_instagram__delete_post", null))
        assertEquals(Category.SEND, ActionGate.classify("uic_gmail_send_email", null))
        assertEquals(Category.TRANSFER, ActionGate.classify("uic_iqoption_open_option", null))
        assertNull(ActionGate.classify("uic_iqoption_get_trade_result", null))
        assertNull(ActionGate.classify("mcp_shop__list_orders", null))
    }

    @Test
    fun shellAndJs() {
        assertEquals(Category.DELETE, ActionGate.classify("shell", "rm -f /sdcard/DCIM/foto.jpg"))
        assertEquals(Category.PURCHASE, ActionGate.classify("browser_js", "document.querySelector('#buy').click(); 'Comprar agora'"))
        assertNull(ActionGate.classify("browser_js", "document.title"))
    }

    @Test
    fun policyModes() {
        // Alto risco não desliga nem no "auto": compra/pagamento sempre pede aprovação humana.
        assertTrue(ActionGate.requiresConfirmation("auto", null, Category.PURCHASE))
        assertTrue(ActionGate.requiresConfirmation("ask", null, Category.PURCHASE))
        assertFalse(ActionGate.requiresConfirmation("ask", listOf("delete"), Category.SEND))
        assertFalse(ActionGate.requiresConfirmation("auto", null, Category.SEND))
    }

    @Test
    fun clickApprovalKeyIgnoresIndex() {
        val a = ActionGate.approvalKey("browser_click", "{\"index\":3}", "Comprar agora", "loja.com")
        val b = ActionGate.approvalKey("browser_click", "{\"index\":7}", "Comprar  agora", "loja.com")
        assertEquals(a.replace("  ", " "), b.replace("  ", " "))
    }

    @Test fun autoNaoDesligaAltoRisco() {
        // Transferência, pagamento/compra, exclusão e conta pedem aprovação humana mesmo no modo auto,
        // mesmo se a categoria tiver sido tirada da lista de confirmação.
        for (cat in listOf(Category.TRANSFER, Category.PURCHASE, Category.DELETE, Category.ACCOUNT)) {
            assertTrue(ActionGate.requiresConfirmation("auto", null, cat))
            assertTrue(ActionGate.requiresConfirmation("auto", emptyList(), cat))
            assertEquals(ActionGate.Policy.ASK, ActionGate.policy("auto", emptyList(), null, cat))
            // Bloqueio continua vencendo.
            assertEquals(ActionGate.Policy.BLOCK, ActionGate.policy("auto", null, listOf(cat.id), cat))
        }
        // Envio comum continua automatizável no auto; envio em massa, não.
        assertFalse(ActionGate.requiresConfirmation("auto", null, Category.SEND))
        assertTrue(ActionGate.requiresConfirmation("auto", null, Category.SEND, bulk = true))
        assertEquals(ActionGate.Policy.ASK, ActionGate.policy("auto", null, null, Category.SEND, bulk = true))
    }

    @Test fun envioEmMassaDetectado() {
        assertTrue(ActionGate.isBulkSend("Enviar para todos os contatos"))
        assertTrue(ActionGate.isBulkSend("Disparo em massa"))
        assertTrue(ActionGate.isBulkSend("Olá", recipientCount = 25))
        assertFalse(ActionGate.isBulkSend("Enviar para Maria"))
        assertFalse(ActionGate.isBulkSend(null, recipientCount = 1))
    }

    @Test fun confirmedDoModeloNaoEhAprovacao() {
        assertFalse(ActionGate.approvalCounts(ActionGate.ApprovalSource.MODEL_CONFIRMED))
        assertFalse(ActionGate.approvalCounts(ActionGate.ApprovalSource.NONE))
        assertTrue(ActionGate.approvalCounts(ActionGate.ApprovalSource.HUMAN_CARD))
        val now = 1_000_000L
        assertTrue(ActionGate.humanApprovalValid("approved", now - 1_000, now))
        assertFalse(ActionGate.humanApprovalValid("approved", now - ActionGate.DECISION_TTL_MS - 1, now))
        assertFalse(ActionGate.humanApprovalValid("pending", now - 1_000, now))
        assertFalse(ActionGate.humanApprovalValid("denied", now - 1_000, now))
        assertFalse(ActionGate.humanApprovalValid(null, now - 1_000, now))
    }

    @Test fun exclusaoNativaClassificada() {
        assertEquals(Category.DELETE, ActionGate.classify("trigger_delete", null))
        assertEquals(Category.DELETE, ActionGate.classify("cron_remove", null))
        assertEquals(Category.SEND, ActionGate.classify("device_share_file", null))
    }

    @Test fun policyBlockWinsEvenInAutoMode() {
        val cat = ActionGate.Category.PURCHASE
        org.junit.Assert.assertEquals(ActionGate.Policy.BLOCK, ActionGate.policy("auto", emptyList(), listOf("purchase"), cat))
        org.junit.Assert.assertEquals(ActionGate.Policy.ASK, ActionGate.policy("ask", listOf("purchase"), emptyList(), cat))
        // Alto risco pergunta mesmo fora da lista de confirmação e mesmo no "auto".
        org.junit.Assert.assertEquals(ActionGate.Policy.ASK, ActionGate.policy("ask", listOf("send"), null, cat))
        org.junit.Assert.assertEquals(ActionGate.Policy.ASK, ActionGate.policy("auto", listOf("purchase"), null, cat))
    }

    // Item 2 — POLICY_ALLOW ("Liberada") só pula o card quando NÃO é alto risco.
    @Test fun mcpAllowBypassaRotineiro() {
        // Rotineiro: sem categoria sensível, ou categoria de envio simples (não alto risco).
        assertTrue(ActionGate.mcpBypassAllowed(null, bulk = false))
        assertTrue(ActionGate.mcpBypassAllowed(Category.SEND, bulk = false))
    }

    @Test fun mcpAllowNaoBypassaAltoRisco() {
        // Alto risco nunca é liberado pelo "Liberada": segue sempre para o card.
        assertFalse(ActionGate.mcpBypassAllowed(Category.PURCHASE, bulk = false))
        assertFalse(ActionGate.mcpBypassAllowed(Category.TRANSFER, bulk = false))
        assertFalse(ActionGate.mcpBypassAllowed(Category.DELETE, bulk = false))
        assertFalse(ActionGate.mcpBypassAllowed(Category.ACCOUNT, bulk = false))
        // Envio em massa também é alto risco.
        assertFalse(ActionGate.mcpBypassAllowed(Category.SEND, bulk = true))
    }

    // Item 3 — a chave de aprovação ignora o `confirmed` afirmado pelo modelo (card único).
    @Test fun approvalKeyIgnoraConfirmed() {
        val semConfirmed = ActionGate.approvalKey("mcp_x__pay", ActionGate.approvalArgs("{\"x\":1}"), null, null)
        val comConfirmed = ActionGate.approvalKey("mcp_x__pay", ActionGate.approvalArgs("{\"x\":1,\"confirmed\":true}"), null, null)
        assertEquals(semConfirmed, comConfirmed)
        // `confirm` também é ignorado; outros argumentos continuam diferenciando a chave.
        assertEquals(semConfirmed, ActionGate.approvalKey("mcp_x__pay", ActionGate.approvalArgs("{\"x\":1,\"confirm\":false}"), null, null))
        org.junit.Assert.assertNotEquals(semConfirmed, ActionGate.approvalKey("mcp_x__pay", ActionGate.approvalArgs("{\"x\":2}"), null, null))
    }
}
