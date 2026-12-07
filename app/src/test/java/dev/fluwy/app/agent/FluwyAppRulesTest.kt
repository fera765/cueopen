package dev.fluwy.app.agent

import dev.fluwy.app.data.AppState
import dev.fluwy.app.data.FluwyChat
import dev.fluwy.app.data.Session
import dev.fluwy.app.data.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FluwyAppRulesTest {
    private val sensitive = listOf("apiKey", "baseUrl", "telegramBotToken", "telegramChatId", "discordWebhookUrl", "slackBotToken",
        "slackChannelId", "oauthClients", "oauthTokens", "opencodeOrgId", "savedProviders", "activeProvider", "fallbackProviders",
        "browserProxyId", "terminalProxyId", "agentApiProxyId", "sandboxPackages")

    @Test fun allowlistNaoTemNadaSensivel() {
        val allowed = AppSettingsPolicy.allowedKeys()
        sensitive.forEach { k ->
            assertFalse(k, k in allowed)
            assertNull(k, AppSettingsPolicy.spec(k))
            assertTrue(k, AppSettingsPolicy.apply(Settings(apiKey = "sk-x"), k, "x", confirmed = true) is AppSettingsPolicy.Change.Refused)
        }
        val listed = AppSettingsPolicy.list(Settings(apiKey = "sk-secreta", telegramBotToken = "123:abc", slackBotToken = "xoxb-1"))
        listOf("sk-secreta", "123:abc", "xoxb-1", "apiKey").forEach { assertFalse(it, listed.contains(it)) }
    }

    @Test fun alteracaoSensivelPedeConfirmacaoEValida() {
        val s = Settings()
        assertTrue(AppSettingsPolicy.apply(s, "autoApproveCommands", "false", false) is AppSettingsPolicy.Change.NeedsConfirm)
        val ok = AppSettingsPolicy.apply(s, "autoApproveCommands", "false", true) as AppSettingsPolicy.Change.Ok
        assertFalse(ok.settings.autoApproveCommands)
        assertTrue(AppSettingsPolicy.apply(s, "theme", "roxo", false) is AppSettingsPolicy.Change.Refused)
        assertEquals("DARK", (AppSettingsPolicy.apply(s, "theme", "dark", false) as AppSettingsPolicy.Change.Ok).new)
        assertTrue(AppSettingsPolicy.apply(s, "maxSteps", "999999", true) is AppSettingsPolicy.Change.Refused)
    }

    @Test fun resolveChatPorIdETitulo() {
        val a = Session(id = "a1", title = "Relatório de vendas", updatedAt = 1)
        val b = Session(id = "b2", title = "Pesquisa de preços", updatedAt = 2)
        val c = Session(id = "c3", title = "Pesquisa de hotéis", updatedAt = 3)
        val all = listOf(a, b, c)
        assertEquals("b2", FluwyChat.resolve(all, "b2")?.id)
        assertEquals("a1", FluwyChat.resolve(all, "relatorio de vendas")?.id)
        assertEquals("c3", FluwyChat.resolve(all, "hoteis")?.id)
        assertNull(FluwyChat.resolve(all, "pesquisa"))   // ambíguo
        assertNull(FluwyChat.resolve(all, "inexistente"))
        assertNull(FluwyChat.resolve(all, " "))
    }

    @Test fun chatFluwyNaoEntraNaExclusaoEmLoteEExisteSempre() {
        assertEquals(listOf("x", "y"), FluwyChat.deletable(listOf("x", FluwyChat.ID, "y", "x")))
        val st = FluwyChat.ensure(AppState(sessions = listOf(Session(id = "x"))))
        assertEquals(1, st.sessions.count { it.id == FluwyChat.ID })
        assertEquals(st, FluwyChat.ensure(st))
    }

    @Test fun rotasDeNavegacao() {
        assertEquals("chat/abc", AppSettingsPolicy.route("chat", "abc"))
        assertNull(AppSettingsPolicy.route("chat", "../x"))
        assertEquals("connectors", AppSettingsPolicy.route("conectores"))
        assertNull(AppSettingsPolicy.route("desconhecida"))
    }
}
