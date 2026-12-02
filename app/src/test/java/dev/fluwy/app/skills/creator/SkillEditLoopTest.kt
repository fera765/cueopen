package dev.fluwy.app.skills.creator

import dev.fluwy.app.skills.SkillRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.Collections

/** Skill-editor: evals salvos + casos novos, contexto separado, só substitui a instalada se passar. */
class SkillEditLoopTest {
    @get:Rule val tmp = TemporaryFolder()

    private class Fake(val goodFrom: Int?) : CreatorModel {
        val prompts: MutableList<String> = Collections.synchronizedList(mutableListOf())
        override suspend fun complete(system: String?, user: String, maxTokens: Int, json: Boolean): CreatorReply {
            if (system != null) prompts += user
            val text = when {
                system != null -> if (goodFrom != null && (Regex("VERSAO-(\\d+)").find(system)?.groupValues?.get(1)?.toInt() ?: 0) >= goodFrom) "OK-RESP" else "ruim"
                "vai ser editada" in user -> """{"evals": [{"prompt": "caso novo com tabela", "expectations": ["usa tabela"], "should_trigger": true},
                    {"prompt": "NEG previsão do tempo", "expectations": [], "should_trigger": false}]}"""
                "modo EDIÇÃO" in user -> """{"files": {"SKILL.md": "---\nname: resumo\ndescription: Resume textos. Use quando pedirem resumo.\n---\n\n# Resumo VERSAO-2\nUse tabela.\n"},
                    "deleted": [], "summary": "Saída agora em tabela."}"""
                "Você chamaria skill_load" in user -> """{"use": ${"NEG" !in user}}"""
                "avaliador rigoroso" in user -> if ("OK-RESP" in user) """{"pass": true, "motivo": "ok"}""" else """{"pass": false, "motivo": "sem tabela"}"""
                else -> error("prompt inesperado: ${user.take(80)}")
            }
            return CreatorReply(text, 50)
        }
    }

    private fun repoWithSkill(): SkillRepository {
        val r = SkillRepository(tmp.newFolder("skills"), tmp.root.resolve("state.json"))
        val evals = SkillEvals.encode("resumo", listOf(TestCase("caso salvo 1", listOf("resume"), true), TestCase("NEG traduza", emptyList(), false)))
        r.installGenerated(mapOf("SKILL.md" to "---\nname: resumo\ndescription: Resume textos. Use quando pedirem resumo.\n---\n\n# Resumo VERSAO-1\n",
            "conhecimento/x.md" to "ref", SkillEvals.PATH to evals), enabled = true)
        return r
    }

    @Test fun `passa e substitui a skill com evals salvos e diff`() = runBlocking {
        val r = repoWithSkill()
        val fake = Fake(goodFrom = 2)
        val out = SkillEditLoop(fake, r, "S").run("resumo", "a saída deve ser em tabela")
        out as EditOutcome.Replaced
        val dir = r.find("resumo")!!.dir
        assertTrue(dir.resolve("SKILL.md").readText().contains("VERSAO-2"))
        assertTrue(dir.resolve("conhecimento/x.md").isFile)
        val saved = SkillEvals.decode(dir.resolve(SkillEvals.PATH).readText()).map { it.prompt }
        assertTrue(saved.containsAll(listOf("caso salvo 1", "NEG traduza", "caso novo com tabela", "NEG previsão do tempo")))
        assertTrue(out.diff.contains("SKILL.md"))
        assertTrue(out.diff.contains("+ # Resumo VERSAO-2"))
        assertEquals("Saída agora em tabela.", out.summary)
        // Os evals salvos rodaram em contexto separado (linha de base com a versão anterior + versão nova).
        assertTrue(fake.prompts.count { it == "caso salvo 1" } >= 2)
        assertEquals("pass rate 100% (linha de base 0%, +100 pp)", out.rounds.last().comparison)
    }

    @Test fun `falha e mantem a anterior`() = runBlocking {
        val r = repoWithSkill()
        val before = r.find("resumo")!!.dir.resolve(SkillEvals.PATH).readText()
        val out = SkillEditLoop(Fake(goodFrom = null), r, "S", maxRounds = 2).run("resumo", "em tabela")
        out as EditOutcome.Kept
        assertEquals(2, out.rounds.size)
        val dir = r.find("resumo")!!.dir
        assertTrue(dir.resolve("SKILL.md").readText().contains("VERSAO-1"))
        assertFalse(dir.resolve("SKILL.md").readText().contains("VERSAO-2"))
        assertEquals(before, dir.resolve(SkillEvals.PATH).readText())
        assertTrue(out.diff.contains("SKILL.md"))
    }

    @Test fun `skill inexistente`() = runBlocking {
        val out = SkillEditLoop(Fake(goodFrom = 1), repoWithSkill(), "S").run("nao-existe", "x")
        assertTrue(out is EditOutcome.Failed)
    }

    @Test fun `diff por linhas`() {
        val ch = LineDiff.changes(mapOf("a" to "1\n2\n3", "b" to "x"), mapOf("a" to "1\n3\n4", "c" to "y"))
        assertEquals(listOf("alterado", "apagado", "novo"), ch.map { it.kind })
        assertEquals(1 to 1, ch[0].added to ch[0].removed)
    }
}
