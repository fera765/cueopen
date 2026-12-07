package dev.fluwy.app.agent

import dev.fluwy.app.browser.BrowserSessionPicker
import dev.fluwy.app.browser.JsStatementWrap
import dev.fluwy.app.browser.WebApiRetryPolicy
import dev.fluwy.app.pages.HtmlSection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ContextFixesTest {
    @Test fun fileSearchFindsMarkdownTablesWithPipes() {
        val dir = kotlin.io.path.createTempDirectory("fs").toFile()
        File(dir, "carteira.md").writeText("# Carteira\n| Nome | E-mail |\n|---|---|\n| Marcos | marcos@cashin.com.br |\n")
        // regex sem regex=true: cai no modo regex automaticamente
        assertTrue(FileSearch.search(dir, dir, "E-mail|Telefone|@", false).contains("carteira.md:2"))
        // grep BRE com \| como alternância
        assertTrue(FileSearch.search(dir, dir, "Telefone\\|cashin", true).contains("carteira.md:4"))
        // \| literal (pipe da tabela)
        assertTrue(FileSearch.search(dir, dir, "\\| .* \\|", true).contains("carteira.md:2"))
        // regex inválida → literal
        assertTrue(FileSearch.search(dir, dir, "| Nome |", true).contains("carteira.md:2"))
        assertTrue(FileSearch.search(dir, dir, "inexistente", false).startsWith("Nenhuma ocorrência"))
        dir.deleteRecursively()
    }

    @Test fun rereadGuardWarnsThenBlocks() {
        val g = FileRereadGuard()
        val v = (1..4).map { g.check("s", "/w/a.md", 1, 100, 5, now = 1_000L + it) }
        assertEquals(listOf(FileRereadGuard.Verdict.OK, FileRereadGuard.Verdict.OK, FileRereadGuard.Verdict.WARN, FileRereadGuard.Verdict.BLOCK), v)
        // arquivo mudou: zera
        assertEquals(FileRereadGuard.Verdict.OK, g.check("s", "/w/a.md", 1, 120, 9, now = 2_000L))
    }

    @Test fun jsWrapReturnsLastExpression() {
        val w = JsStatementWrap.wrap("const s = document.querySelectorAll('script[type=\"application/ld+json\"]'); s.length")!!
        assertTrue(w.contains("return (s.length);"))
        assertTrue(w.startsWith("(function(){"))
        val a = JsStatementWrap.wrap("const r = await fetch('/x;y');\nconst j = await r.json()\nj.items.map(i => { return i.id; })")!!
        assertTrue(a.startsWith("(async function(){"))
        assertTrue(a.contains("return (j.items.map(i => { return i.id; }));"))
        val noExpr = JsStatementWrap.wrap("if (x) { y() }")!!
        assertFalse(noExpr.contains("return ("))
    }

    @Test fun browserSessionTabIdFallsBackToCurrent() {
        val e = listOf(BrowserSessionPicker.Entry("693db521-9f6", "pesquisa", "u", "p"), BrowserSessionPicker.Entry("5d4a6b00-73b", "Garimpo", "u", "p"))
        assertEquals("693db521-9f6", BrowserSessionPicker.resolveOrCurrent("tab-1", e, "693db521-9f6"))
        assertEquals("5d4a6b00-73b", BrowserSessionPicker.resolveOrCurrent("Garimpo", e, "693db521-9f6"))
    }

    @Test fun htmlReplaceSection() {
        val html = "<html><body><h2>Preços</h2><p>velho</p><h2>Contato</h2><p>c</p></body></html>"
        val out = HtmlSection.replace(html, "Preços", "novo **texto**").getOrThrow()
        assertFalse(out.contains("velho"))
        assertTrue(out.contains("<strong>texto</strong>") || out.contains("<b>texto</b>"))
        assertTrue(out.contains("<h2>Contato</h2><p>c</p>"))
        assertTrue(HtmlSection.replace(html, "Nada", "x").isFailure)
    }

    @Test fun warmupTimeoutRetriesOnce() {
        val r = """{"api":"duck_image","ok":false,"error":"Bootstrap timeout: nenhum /duckchat/v1/chat capturado em 45s."}"""
        assertTrue(WebApiRetryPolicy.shouldRetry(r, 0, "duck_image", false))
        assertFalse(WebApiRetryPolicy.shouldRetry(r, 1, "duck_image", false))
    }

    @Test fun blockedApiSuggestsHtmlPage() {
        assertEquals("https://www.mercadolibre.com", BlockedSourceHint.siteFor("https://api.mercadolibre.com/sites/MLB/search?q=tenis"))
        val h = BlockedSourceHint.hint("https://api.mercadolibre.com/sites/MLB/search", "ERRO: HTTP 403", "{\"message\":\"forbidden\",\"status\":403}")
        assertNotNull(h); assertTrue(h!!.contains("ld+json"))
        assertNull(BlockedSourceHint.hint("https://api.x.com/a", "ERRO: HTTP 500", "ok"))
    }

    @Test fun clearOldArchivesPointer() {
        val l = (0..6).flatMap { listOf(dev.fluwy.app.data.LlmMessage("tool", "z".repeat(3_000), name = "web_fetch")) }
        val out = ContextPruner.clearOld(l, keepLast = 2, clearAtLeastChars = 100) { ".fluwy/out/o1_3000.txt" }
        assertTrue(out.first().content!!.contains("file_read path=.fluwy/out/o1_3000.txt"))
        assertEquals(l.last(), out.last())
    }

    @Test fun resolveBudgetFollowsModelWindow() {
        // Janela grande: o orçamento acompanha a janela do modelo (não trava no cfg) — fim do loop de limpeza.
        assertEquals(89_000, ContextManager.resolveBudget(cfg = 24_000, window = 89_000))
        // Modelo de janela pequena: cfg é piso.
        assertEquals(24_000, ContextManager.resolveBudget(cfg = 24_000, window = 10_000))
        // Janela enorme: teto protege custo/latência.
        assertEquals(ContextManager.MAX_AUTO_BUDGET, ContextManager.resolveBudget(cfg = 24_000, window = 820_000))
        // Janela desconhecida: comportamento antigo (usa o cfg).
        assertEquals(24_000, ContextManager.resolveBudget(cfg = 24_000, window = null))
    }
}
