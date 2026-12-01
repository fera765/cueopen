package dev.fluwy.app.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Mede (contagem simulada: ~3,2 chars/token) o ganho de cache de prefixo e do cache de leituras por hash. */
class TokenEconomySimTest {
    private fun tok(s: String) = (s.length / 3.2).toInt()

    private fun system(turn: Int, skillsSortedByQuery: Boolean): String {
        val skills = listOf("pdf", "planilha", "slides", "video", "web").let { if (skillsSortedByQuery) it.shuffled(java.util.Random(turn.toLong())) else it }
        return buildString {
            appendLine("Você é Fluwy. Regras: " + "regra fixa ".repeat(400))
            appendLine("## Memória recuperada"); appendLine("fato do turno $turn ".repeat(20))
            appendLine("## Skills"); skills.forEach { appendLine("- $it: " + "descrição ".repeat(30)) }
            appendLine("## Ferramentas"); appendLine("schema ".repeat(600))
            appendLine("## Anotações da tarefa"); appendLine("nota $turn")
        }
    }

    /** Tokens não cacheados = total − prefixo igual ao do turno anterior. */
    private fun uncached(prompts: List<String>) = prompts.indices.sumOf { i ->
        val p = prompts[i]
        tok(p) - if (i == 0) 0 else tok(p.substring(0, PromptCacheLayout.sharedPrefix(prompts[i - 1], p)))
    }

    @Test fun prefixoEstavelReduzTokensNaoCacheados() {
        val antes = uncached((1..10).map { system(it, skillsSortedByQuery = true) })
        val depois = uncached((1..10).map { PromptCacheLayout.stabilize(system(it, skillsSortedByQuery = false)) })
        println("prompt de sistema, 10 turnos — não cacheados: antes=$antes depois=$depois")
        assertTrue("antes=$antes depois=$depois", depois * 3 < antes)
    }

    @Test fun stabilizeMoveVolateisParaOFimEmOrdemFixa() {
        val s = PromptCacheLayout.stabilize("topo\n## Anotações da tarefa\nn\n## Regras\nr\n## Memória recuperada\nm\n")
        assertEquals("topo\n## Regras\nr\n## Memória recuperada\nm\n## Anotações da tarefa\nn\n", s)
        assertEquals("sem seções", PromptCacheLayout.stabilize("sem seções"))
    }

    @Test fun releituraMesmoConteudoViraAvisoCurto() {
        val c = ReadHashCache()
        val body = "linha de código\n".repeat(250)
        var antes = 0; var depois = 0
        repeat(4) { n ->
            antes += tok(body)
            val r = c.check("s", "t1", "src/App.kt", 1, 250, body)
            if (n == 0) assertNull(r) else assertNotNull(r)
            depois += tok(r ?: body)
        }
        println("4 leituras do mesmo trecho — tokens: antes=$antes depois=$depois")
        assertTrue(depois * 3 < antes)
        assertTrue(c.check("s", "t1", "src/App.kt", 1, 250, body)!!.contains("leitura #1"))
        assertNull(c.check("s", "t1", "src/App.kt", 1, 250, body + "mudou"))  // conteúdo novo
        assertNull(c.check("s", "t2", "src/App.kt", 1, 250, body + "mudou"))  // outra tarefa/compactação
    }
}
