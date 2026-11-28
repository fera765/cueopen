package dev.fluwy.app.skills.creator

import dev.fluwy.app.skills.SkillRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SkillCreatorLoopTest {
    @get:Rule val tmp = TemporaryFolder()

    /** Modelo fake roteado pelo texto do prompt. [goodFrom]: versão da skill que passa no avaliador (null = nunca). */
    private class Fake(val goodFrom: Int?, val triggerOnNegative: Boolean = false) : CreatorModel {
        val calls = mutableListOf<String>()
        var version = 0
        override suspend fun complete(system: String?, user: String, maxTokens: Int, json: Boolean): CreatorReply {
            calls += user.take(40)
            val text = when {
                system != null -> if (goodFrom != null && Regex("VERSAO-(\\d+)").find(system)!!.groupValues[1].toInt() >= goodFrom) "OK-RESP" else "resposta ruim"
                "Planeje a skill" in user -> """Claro! ```json
{"name": "Roteiro Curto", "description": "Gera roteiros curtos. Use quando pedirem roteiro de Reels.", "use_cases": ["reels"], "triggers": ["roteiro"],}
```"""
                "Escreva a skill completa" in user -> files(++version)
                "Revise a skill" in user -> files(++version)
                "Crie casos de teste" in user -> buildString {
                    append("{\"cases\": [")
                    append((1..10).joinToString(",") { """{"prompt": "roteiro $it", "criteria": ["tem gancho"], "should_trigger": true}""" })
                    append(",")
                    append((1..3).joinToString(",") { """{"prompt": "NEG traduza $it", "criteria": [], "should_trigger": "false"}""" })
                    append("]}")
                }
                "Você chamaria skill_load" in user -> """{"use": ${if ("NEG" in user) triggerOnNegative else true}}"""
                "avaliador rigoroso" in user -> if ("OK-RESP" in user) "```json\n{\"pass\": \"sim\", \"motivo\": \"ok\"}\n```" else "Veredito: {\"pass\": false, \"motivo\": \"sem gancho\"}"
                else -> error("prompt inesperado: ${user.take(80)}")
            }
            return CreatorReply(text, 100)
        }

        fun files(v: Int) = CreatorJson.encodeFiles(mapOf(
            "SKILL.md" to "---\nname: roteiro-curto\ndescription: Gera roteiros curtos. Use quando pedirem roteiro de Reels.\n---\n\n# Roteiro VERSAO-$v\n",
            "conhecimento/ganchos.md" to "ganchos",
        )).let { "{\"files\": $it}" }
    }

    private fun repo() = SkillRepository(tmp.newFolder("skills"), tmp.root.resolve("state.json"))

    @Test fun `passa na segunda rodada e instala ativa`() = runBlocking {
        val r = repo()
        val scores = mutableListOf<String>()
        val out = SkillCreatorLoop(Fake(goodFrom = 2), r, tmp.root.resolve("draft"), "SYSTEM DO AGENTE") { p ->
            if (p is CreatorProgress.Scored) scores += p.score.label
        }.run("roteiros de reels")
        out as CreatorOutcome.Installed
        assertEquals("roteiro-curto", out.name)
        assertEquals(listOf("0/10 · não acionar 3/3", "10/10 · não acionar 3/3"), scores)
        assertTrue(r.find("roteiro-curto")!!.enabled)
        assertTrue(r.find("roteiro-curto")!!.dir.resolve("conhecimento/ganchos.md").isFile)
        assertTrue(tmp.root.resolve("draft/SKILL.md").readText().contains("VERSAO-2"))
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

    @Test fun `acionar em caso negativo reprova a rodada`() = runBlocking {
        val r = repo()
        val out = SkillCreatorLoop(Fake(goodFrom = 1, triggerOnNegative = true), r, tmp.root.resolve("d"), "S", maxRounds = 2).run("a")
        out as CreatorOutcome.Draft
        val last = out.rounds.last()
        assertEquals(10, last.passed)
        assertEquals(0, last.triggerPassed)
        assertTrue(out.failures.all { !it.case.shouldTrigger })
    }

    @Test fun `orcamento esgotado para cedo`() = runBlocking {
        val out = SkillCreatorLoop(Fake(goodFrom = null), repo(), tmp.root.resolve("d"), "S", tokenBudget = 500).run("a")
        assertTrue(out is CreatorOutcome.Draft)
        assertEquals(1, out.rounds.size)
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
