package dev.fluwy.app.skills.creator

import dev.fluwy.app.skills.SkillRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

class SkillCreatorLoopTest {
    @get:Rule val tmp = TemporaryFolder()

    /**
     * Modelo fake roteado pelo texto do prompt. [goodFrom]: versão da skill que passa no avaliador (null = nunca).
     * [triggerOnNegative]: aciona nos negativos enquanto a description não tiver "NAO-TRADUZ".
     */
    private class Fake(val goodFrom: Int?, val triggerOnNegative: Boolean = false, val questions: Boolean = false, val delayMs: Long = 0) : CreatorModel {
        val calls: MutableList<String> = Collections.synchronizedList(mutableListOf())
        var version = 0
        val inFlight = AtomicInteger(0)
        val maxInFlight = AtomicInteger(0)
        val executions = AtomicInteger(0)
        val baselineRuns = AtomicInteger(0)
        override suspend fun complete(system: String?, user: String, maxTokens: Int, json: Boolean): CreatorReply {
            calls += user
            maxInFlight.accumulateAndGet(inFlight.incrementAndGet(), ::maxOf)
            try {
                if (delayMs > 0) delay(delayMs)
                return CreatorReply(answer(system, user), 100)
            } finally { inFlight.decrementAndGet() }
        }

        private fun answer(system: String?, user: String): String = when {
            system != null && "Não há ferramentas nem skills carregadas" in system -> { baselineRuns.incrementAndGet(); "resposta sem skill" }
            system != null -> { executions.incrementAndGet(); if (goodFrom != null && Regex("VERSAO-(\\d+)").find(system)!!.groupValues[1].toInt() >= goodFrom) "OK-RESP" else "resposta ruim" }
            "capturar a intenção" in user -> """Claro! ```json
{"name": "Roteiro Curto", "description": "Gera roteiros curtos. Use quando pedirem roteiro de Reels.", "use_cases": ["reels"], "triggers": ["roteiro"],
 "questions": [${if (questions) "\"Qual a duração do vídeo?\"" else ""}],}
```"""
            "Escreva os evals ANTES" in user -> buildString {
                append("{\"evals\": [")
                append((1..10).joinToString(",") { """{"prompt": "roteiro $it", "expected_output": "roteiro", "expectations": ["tem gancho"], "should_trigger": true}""" })
                append(",")
                append((1..3).joinToString(",") { """{"prompt": "NEG traduza $it", "expectations": [], "should_trigger": "false"}""" })
                append("]}")
            }
            "Escreva a skill MÍNIMA" in user -> files(++version)
            "Itere a partir das falhas" in user -> files(++version)
            "Otimize a description" in user -> """{"description": "Gera roteiros curtos de Reels. Use quando pedirem roteiro. NAO-TRADUZ."}"""
            "Você chamaria skill_load" in user -> """{"use": ${if ("NEG" in user) triggerOnNegative && "NAO-TRADUZ" !in user else true}}"""
            "avaliador rigoroso" in user -> if ("OK-RESP" in user) "```json\n{\"pass\": \"sim\", \"motivo\": \"ok\"}\n```" else "Veredito: {\"pass\": false, \"motivo\": \"sem gancho\"}"
            else -> error("prompt inesperado: ${user.take(80)}")
        }

        fun files(v: Int) = CreatorJson.encodeFiles(mapOf(
            "SKILL.md" to "---\nname: roteiro-curto\ndescription: Gera roteiros curtos. Use quando pedirem roteiro de Reels.\n---\n\n# Roteiro VERSAO-$v\n",
            "conhecimento/ganchos.md" to "ganchos",
        )).let { "{\"files\": $it}" }
    }

    private fun repo() = SkillRepository(tmp.newFolder(), tmp.newFile())

    @Test fun `evals primeiro, linha de base e instala com evals salvos`() = runBlocking {
        val r = repo()
        val scores = mutableListOf<String>()
        var baseline: RoundScore? = null
        val fake = Fake(goodFrom = 2)
        val out = SkillCreatorLoop(fake, r, tmp.root.resolve("draft"), "SYSTEM DO AGENTE") { p ->
            if (p is CreatorProgress.Scored) scores += p.score.label
            if (p is CreatorProgress.Baseline) baseline = p.score
        }.run("roteiros de reels")
        out as CreatorOutcome.Installed
        assertEquals("roteiro-curto", out.name)
        assertEquals(listOf("pass rate 0% (0/10 casos) · não acionar 3/3", "pass rate 100% (10/10 casos) · não acionar 3/3"), scores)
        // Evals escritos antes da skill; linha de base sem skill roda junto da rodada 1.
        val casesAt = fake.calls.indexOfFirst { "Escreva os evals ANTES" in it }
        val genAt = fake.calls.indexOfFirst { "Escreva a skill MÍNIMA" in it }
        assertTrue(casesAt in 0 until genAt)
        assertEquals(10, fake.baselineRuns.get())
        assertEquals(0, baseline!!.passed)
        assertEquals("pass rate 100% (linha de base 0%, +100 pp)", out.rounds.last().comparison)
        val sk = r.find("roteiro-curto")!!
        assertTrue(sk.enabled)
        assertTrue(sk.dir.resolve("conhecimento/ganchos.md").isFile)
        assertEquals(13, SkillEvals.decode(sk.dir.resolve(SkillEvals.PATH).readText()).size)
        assertTrue(tmp.root.resolve("draft/SKILL.md").readText().contains("VERSAO-2"))
    }

    @Test fun `para cedo quando passa tudo na primeira rodada`() = runBlocking {
        val fake = Fake(goodFrom = 1)
        val out = SkillCreatorLoop(fake, repo(), tmp.root.resolve("d"), "S").run("a") as CreatorOutcome.Installed
        assertEquals(1, out.rounds.size)
        assertTrue(fake.calls.none { "Itere" in it || "Otimize" in it })
    }

    @Test fun `nao passa no limite e vira rascunho desativado`() = runBlocking {
        val r = repo()
        val out = SkillCreatorLoop(Fake(goodFrom = null), r, tmp.root.resolve("draft"), "S", maxRounds = 3).run("roteiros")
        out as CreatorOutcome.Draft
        assertEquals(3, out.rounds.size)
        assertEquals(10, out.failures.size)
        assertFalse(r.find(out.name!!)!!.enabled)
    }

    @Test fun `nome repetido ganha sufixo`() = runBlocking {
        val r = repo()
        SkillCreatorLoop(Fake(goodFrom = 1), r, tmp.root.resolve("d1"), "S").run("a")
        val out = SkillCreatorLoop(Fake(goodFrom = 1), r, tmp.root.resolve("d2"), "S").run("a") as CreatorOutcome.Installed
        assertEquals("roteiro-curto-2", out.name)
        assertTrue(r.find("roteiro-curto-2")!!.skillMd.readText().contains("name: roteiro-curto-2"))
    }

    @Test fun `falha so de acionamento otimiza a description e reaproveita execucoes`() = runBlocking {
        val fake = Fake(goodFrom = 1, triggerOnNegative = true)
        val out = SkillCreatorLoop(fake, repo(), tmp.root.resolve("d"), "S").run("a")
        out as CreatorOutcome.Installed
        assertEquals(2, out.rounds.size)
        assertEquals(0, out.rounds[0].triggerPassed)
        assertTrue(fake.calls.any { "Otimize a description" in it })
        assertTrue(fake.calls.none { "Itere" in it })
        // A description mudou, o corpo não: as 10 execuções da rodada 1 são reaproveitadas.
        assertEquals(10, fake.executions.get())
        assertEquals(10, out.rounds[1].reusedCount)
    }

    @Test fun `pergunta o essencial antes de gerar`() = runBlocking {
        val fake = Fake(goodFrom = 1, questions = true)
        val out = SkillCreatorLoop(fake, repo(), tmp.root.resolve("d"), "S").run("roteiro", allowQuestions = true)
        assertEquals(listOf("Qual a duração do vídeo?"), (out as CreatorOutcome.NeedsInfo).questions)
        assertTrue(fake.calls.none { "evals ANTES" in it || "MÍNIMA" in it })
        // Sem permissão para perguntar, segue direto.
        assertTrue(SkillCreatorLoop(Fake(goodFrom = 1, questions = true), repo(), tmp.root.resolve("d2"), "S").run("roteiro") is CreatorOutcome.Installed)
    }

    @Test fun `casos rodam em paralelo com limite de concorrencia`() = runBlocking {
        val fake = Fake(goodFrom = 1, delayMs = 20)
        SkillCreatorLoop(fake, repo(), tmp.root.resolve("d"), "S", concurrency = 3).run("a") as CreatorOutcome.Installed
        assertTrue("máx ${fake.maxInFlight.get()}", fake.maxInFlight.get() in 2..3)
    }

    @Test fun `orcamento esgotado para cedo`() = runBlocking {
        val out = SkillCreatorLoop(Fake(goodFrom = null), repo(), tmp.root.resolve("d"), "S", tokenBudget = 500).run("a")
        assertTrue(out is CreatorOutcome.Draft || out is CreatorOutcome.Failed)
        assertTrue(out.rounds.size <= 1)
    }

    @Test fun `evals json ida e volta e troca de description`() {
        val cases = listOf(TestCase("p1", listOf("c1"), true, "saida"), TestCase("n1", emptyList(), false))
        assertEquals(cases, SkillEvals.decode(SkillEvals.encode("x", cases)))
        val md = "---\nname: x\ndescription: >\n  linha 1\n  linha 2\n---\n\ncorpo"
        val out = SkillGenerator.replaceDescription(md, "Nova desc. Use quando X.")
        assertEquals("Nova desc. Use quando X.", dev.fluwy.app.skills.SkillFrontmatter.parse(out).description)
        assertTrue(out.endsWith("corpo"))
        assertTrue(SkillGenerator.safePath(SkillEvals.PATH))
    }

    @Test fun `parsing tolerante do avaliador`() {
        assertTrue(CreatorJson.verdict("```json\n{\"pass\": true, \"motivo\": \"ok\"}\n```").pass)
        assertTrue(CreatorJson.verdict("Resultado: {\"pass\": \"sim\", \"motivo\": \"todos\",}").pass)
        assertFalse(CreatorJson.verdict("{\"passed\": \"false\", \"reason\": \"falta X\"}").pass)
        assertEquals("falta X", CreatorJson.verdict("{\"passed\": \"false\", \"reason\": \"falta X\"}").reason)
        assertTrue(CreatorJson.verdict("\"pass\": true, mas o json quebrou {").pass)
        assertTrue(CreatorJson.verdict("PASS — tudo certo").pass)
        assertFalse(CreatorJson.verdict("não sei").pass)
        assertTrue(CreatorJson.verdict("{\"motivo\": \"tem {chaves} no texto\", \"pass\": true}").pass)
    }

    @Test fun `comando e validacao de caminhos`() {
        assertEquals("roteiros", SkillCreatorRunner.parseCommand("@skill-creator roteiros"))
        assertEquals("x y", SkillCreatorRunner.parseCommand("/skill-creator  x y "))
        assertEquals("", SkillCreatorRunner.parseCommand("/skill-creator"))
        assertNull(SkillCreatorRunner.parseCommand("/skill roteiro"))
        assertNull(SkillCreatorRunner.parseCommand("@skill-creatorx"))
        assertTrue(SkillGenerator.safePath("scripts/a.py"))
        assertFalse(SkillGenerator.safePath("../a"))
        assertFalse(SkillGenerator.safePath("conhecimento/../../x"))
        assertFalse(SkillGenerator.safePath("outra/x.md"))
        assertEquals("roteiro-de-video", SkillPlanner.slug("Roteiro de Vídeo!"))
    }
}
