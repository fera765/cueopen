package dev.fluwy.app.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class ExplorationLogTest {
    private fun sid() = "s" + System.nanoTime()

    @Test fun revisitOfSameUrlWarnsWithWhatIsKnown() {
        val s = sid()
        val first = ExplorationLog.observe(s, "browser_navigate", mapOf("url" to "https://www.loja.com/busca?q=tv&p=1"), "OK", now = 1)
        assertNull(first.notice); assertTrue(first.newInfo)
        ExplorationLog.observe(s, "webapi_probe", mapOf("url" to "https://loja.com/x"),
            """{"requests":[{"url":"https://loja.com/api/search?q=tv","status":200,"type":"application/json","size":10}]}""", now = 2)
        val again = ExplorationLog.observe(s, "browser_navigate", mapOf("url" to "https://loja.com/busca?p=1&q=tv"), "OK", now = 3)
        assertNotNull(again.notice)
        assertTrue(again.notice!!.contains("JÁ visitou"))
        assertTrue(again.notice!!.contains("/api/search"))
        assertFalse(again.newInfo)
    }

    @Test fun repeatedSearchWarnsWithKeyResults() {
        val s = sid()
        ExplorationLog.observe(s, "web_search", mapOf("query" to "Melhor  TV 2026"), "1. https://a.com/tv\n2. https://b.com/x", now = 1)
        val o = ExplorationLog.observe(s, "web_search", mapOf("query" to "melhor tv 2026"), "1. https://a.com/tv", now = 2)
        assertTrue(o.notice!!.contains("https://a.com/tv"))
        assertFalse(o.newInfo)
    }

    @Test fun recordsWebapiTestOutcomeAndErrors() {
        val s = sid()
        ExplorationLog.observe(s, "webapi_test", mapOf("url_template" to "https://site.com/b?q=\${enc(args.q)}"), "FALHOU — motivo: seletor .item não encontrado", now = 1)
        ExplorationLog.observe(s, "web_fetch", mapOf("url" to "https://site.com/p"), "ERRO: HTTP 403 Forbidden", now = 2)
        val site = ExplorationLog.state(s).sites.single()
        assertEquals("site.com", site.domain)
        assertTrue(site.findings.any { it.kind == "teste" && it.text.contains("seletor .item") })
        assertTrue(site.findings.any { it.kind == "bloqueio" })
    }

    @Test fun noteAndPromptBlockAreCapped() {
        val s = sid()
        assertTrue(ExplorationLog.note(s, "exemplo.com.br", "a busca usa /api/v2 sem login").startsWith("OK"))
        repeat(40) { ExplorationLog.observe(s, "browser_navigate", mapOf("url" to "https://site$it.com/pagina/muito/longa/$it"), "OK", now = it.toLong() + 10) }
        val block = ExplorationLog.promptBlock(s, maxChars = 600)
        assertTrue(block.contains("<exploration_log>"))
        assertTrue(block.length < 1_400)
        assertTrue(ExplorationLog.state(s).sites.size <= ExplorationLog.MAX_SITES)
    }

    @Test fun persistsAcrossMemoryLoss() {
        val dir = Files.createTempDirectory("expl").toFile()
        val s = sid()
        ExplorationLog.dirResolver = { dir }
        try {
            ExplorationLog.note(s, "https://site.com", "endpoint JSON em /api")
            // simula reinício/compactação: estado em memória some, arquivo continua
            val f = java.io.File(dir, ".fluwy/exploration.json")
            assertTrue(f.isFile)
            val field = ExplorationLog::class.java.getDeclaredField("states").apply { isAccessible = true }
            @Suppress("UNCHECKED_CAST") (field.get(ExplorationLog) as MutableMap<String, Any>).remove(s)
            assertTrue(ExplorationLog.promptBlock(s).contains("endpoint JSON em /api"))
        } finally { ExplorationLog.dirResolver = null; dir.deleteRecursively() }
    }
}
