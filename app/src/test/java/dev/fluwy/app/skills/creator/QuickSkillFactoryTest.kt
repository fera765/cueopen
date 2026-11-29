package dev.fluwy.app.skills.creator

import dev.fluwy.app.skills.SkillRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class QuickSkillFactoryTest {
    @get:Rule val tmp = TemporaryFolder()

    private class Fake(val badName: Boolean = false) : CreatorModel {
        val calls = mutableListOf<String>()
        override suspend fun complete(system: String?, user: String, maxTokens: Int, json: Boolean): CreatorReply {
            calls += user.take(30)
            val text = when {
                "capturar a intenção" in user -> """{"name": "roteirista-de-vsl", "description": "Escreve roteiros de VSL. Use quando pedirem VSL.", "use_cases": ["vsl"], "triggers": ["vsl"]}"""
                "Escreva a skill MÍNIMA" in user || "recusados pela validação" in user -> CreatorJson.encodeFiles(mapOf(
                    "SKILL.md" to "---\nname: ${if (badName) "Nome Ruim" else "roteirista-de-vsl"}\ndescription: Escreve roteiros de VSL. Use quando pedirem VSL.\n---\n\n# Passo a passo\n",
                    "conhecimento/estrutura.md" to "gancho, prova, oferta",
                    "scripts/tempo.py" to "print(1)",
                )).let { "{\"files\": $it}" }
                else -> error("inesperado: ${user.take(60)}")
            }
            return CreatorReply(text, 50)
        }
    }

    private fun repo() = SkillRepository(tmp.newFolder("skills"), tmp.root.resolve("state.json"))

    @Test fun `cria skill completa validada e instala ativa`() = runBlocking {
        val r = repo()
        val out = QuickSkillFactory(Fake(), r).ensure("Roteirista de VSL", "escrever o roteiro da VSL do produto X")
        out as QuickSkillFactory.Result.Created
        assertEquals("roteirista-de-vsl", out.name)
        assertEquals(listOf("SKILL.md", "conhecimento/estrutura.md", "scripts/tempo.py"), out.files)
        assertTrue(r.find("roteirista-de-vsl")!!.enabled)
    }

    @Test fun `reutiliza skill instalada que serve sem chamar o modelo`() = runBlocking {
        val r = repo()
        QuickSkillFactory(Fake(), r).ensure("roteirista de vsl", "vsl")
        val fake = Fake()
        val out = QuickSkillFactory(fake, r).ensure("roteirista-de-vsl", "outra vsl")
        assertEquals(QuickSkillFactory.Result.Reused("roteirista-de-vsl"), out)
        assertTrue(fake.calls.isEmpty())
    }

    @Test fun `frontmatter invalido falha sem instalar`() = runBlocking {
        val r = repo()
        val out = QuickSkillFactory(Fake(badName = true), r).ensure("roteirista", "x")
        assertTrue(out is QuickSkillFactory.Result.Failed)
        assertTrue(r.enabled().isEmpty())
    }

    @Test fun `limite de criacao`() = runBlocking {
        val out = QuickSkillFactory(Fake(), repo()).ensure("designer", "slides", allowCreate = false)
        assertTrue(out is QuickSkillFactory.Result.Failed)
    }

    @Test fun `matcher por nome e descricao`() {
        val skills = listOf(SkillMatcher.Candidate("pesquisa-de-contas", "Pesquisa empresas e monta dossiê de contas-alvo para prospecção."),
            SkillMatcher.Candidate("roteirista", "Escreve roteiros de vídeo."))
        assertEquals("roteirista", SkillMatcher.best("Roteirista", "", skills))
        assertEquals("pesquisa-de-contas", SkillMatcher.best("pesquisa de empresas", "dossiê de contas para prospecção", skills))
        assertNull(SkillMatcher.best("designer de slides", "deck", skills))
    }
}
