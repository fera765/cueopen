package dev.fluwy.app.browser

import dev.fluwy.app.agent.ToolFailureClassifier
import dev.fluwy.app.webhooks.WebhookPollPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Diag6FixesTest {
    private val r429 = """{"api":"duck_image","ok":false,"error":"HTTP 429 em /duckchat/v1/chat: {\"type\":\"ERR_RATE_LIMIT\"}"}"""

    @Test fun rateLimitIsNotWarmupAndGetsRetryAfter() {
        assertEquals(WebApiRetryPolicy.Failure.RATE_LIMIT, WebApiRetryPolicy.classify(r429))
        assertFalse(WebApiRetryPolicy.shouldRetry(r429, 0, "duck_image", false))
        assertEquals(120, WebApiRetryPolicy.retryAfterSec(r429))
        assertNull(WebApiRetryPolicy.retryAfterSec("""{"ok":false,"error":"seletor"}"""))
    }

    @Test fun awaitHintOnlyOnTimeout() {
        assertEquals("rodar o código", WebApiRetryPolicy.stageLabel(WebApiRetryPolicy.RUN_STAGE, timedOut = false))
        assertTrue(WebApiRetryPolicy.stageLabel(WebApiRetryPolicy.RUN_STAGE, timedOut = true).contains("await"))
        assertEquals("montar a URL", WebApiRetryPolicy.stageLabel("montar a URL", timedOut = true))
    }

    @Test fun httpUrl() {
        assertTrue(WebApiRetryPolicy.isHttpUrl("https://duck.ai/"))
        assertFalse(WebApiRetryPolicy.isHttpUrl("timeout: evaluateJavascript não respondeu em 15s"))
    }

    @Test fun sameSiteGuard() {
        assertFalse(WebApiPool.sameOrigin("https://mail.google.com/mail/u/0/#inbox", "https://duck.ai/?q=1"))
        assertTrue(WebApiPool.sameOrigin("https://duck.ai/?chatID=1", "https://duck.ai/"))
        assertTrue(WebApiPool.sameOrigin("https://produto.mercadolivre.com.br/x", "https://lista.mercadolivre.com.br/tenis"))
        assertFalse(WebApiPool.sameOrigin("https://www.mercadolibre.com/x", "https://lista.mercadolivre.com.br/tenis"))
        assertEquals("mercadolivre.com.br", WebApiPool.site("https://www.lista.mercadolivre.com.br/a"))
    }

    @Test fun jsDialogsResolveSafely() {
        assertTrue(JsDialogPolicy.accept(JsDialogPolicy.Kind.BEFORE_UNLOAD))
        assertTrue(JsDialogPolicy.accept(JsDialogPolicy.Kind.ALERT))
        assertFalse(JsDialogPolicy.accept(JsDialogPolicy.Kind.CONFIRM))
        assertFalse(JsDialogPolicy.accept(JsDialogPolicy.Kind.PROMPT))
        assertTrue(JsDialogPolicy.note(JsDialogPolicy.Kind.CONFIRM, "Excluir?").contains("cancelado"))
    }

    @Test fun grepWithoutMatchAtEndOfChainIsNotFailure() {
        val out = "20-          900: '#4F1C03',\n" + "x".repeat(400) + "\n---\n[exit 1]"
        val cmd = "cd /root/workspace/app && grep -n brand -A14 tailwind.config.js | head -40 && echo --- && grep -n shadow tailwind.config.js"
        assertFalse(ToolFailureClassifier.isError("shell", out, cmd))
        assertTrue(ToolFailureClassifier.isError("shell", out, "npm run build"))
        assertTrue(ToolFailureClassifier.isError("shell", "x".repeat(300) + "\ngrep: unrecognized option: include=*.jsx\n[exit 1]", "grep -rn a --include=*.jsx ."))
        assertTrue(ToolFailureClassifier.lastIsProbe("for f in a b; do grep -c x \$f; done"))
    }

    @Test fun pollIdleWithoutConsumers() {
        assertTrue(WebhookPollPolicy.idle(hasConsumers = false))
        assertFalse(WebhookPollPolicy.idle(hasConsumers = true))
    }
}
