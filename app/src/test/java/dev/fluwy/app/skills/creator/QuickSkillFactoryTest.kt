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

    private class Fake(val badName: Boolean = false, var incomplete: Int = 0, val secret: Boolean = false) : CreatorModel {
        val calls = mutableListOf<String>()
        override suspend fun complete(system: String?, user: String, maxTokens: Int, json: Boolean): CreatorReply {
            calls += user.take(30)
            val text = when {
                "capturar a intenção" in user -> """{"name": "roteirista-de-vsl", "description": "Escreve roteiros de VSL. Use quando pedirem VSL.", "use_cases": ["vsl"], "triggers": ["vsl"]}"""
                "Escreva a skill MÍNIMA" in user || "recusados pela validação" in user || "foi testada em contexto separado" in user -> CreatorJson.encodeFiles(mapOf(
                    "SKILL.md" to "---\nname: ${if (badName) "Nome Ruim" else "roteirista-de-vsl"}\ndescription: Escreve roteiros de VSL. Use quando pedirem VSL.\n---\n\n# Passo a passo\n",
                    "conhecimento/estrutura.md" to (if (secret) "api_key = sk-abcdefghijklmnopqrstuvwxyz123456" else "gancho, prova, oferta"),
                    "scripts/tempo.py" to "print(1)",
                ) + (if (incomplete-- > 0) emptyMap() else mapOf("assets/modelo-saida.md" to "# Roteiro\n- Gancho:\n"))).let { "{\"files\": $it}" }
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
        assertEquals(listOf("SKILL.md", "assets/modelo-saida.md", "conhecimento/estrutura.md", "scripts/tempo.py"), out.files)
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

    @Test fun `estrutura incompleta volta ao modelo e so instala completa`() = runBlocking {
        val r = repo()
        val fake = Fake(incomplete = 1)
        val out = QuickSkillFactory(fake, r).ensure("roteirista de vsl", "vsl")
        out as QuickSkillFactory.Result.Created
        val files = r.find(out.name)!!.files()
        assertTrue(SpecialistSkillSpec.missing(files, needsScripts = true).isEmpty())
        assertTrue(fake.calls.any { it.startsWith("Você é o skill-creator") })
    }

    @Test fun `sempre incompleta falha sem instalar`() = runBlocking {
        val r = repo()
        val out = QuickSkillFactory(Fake(incomplete = 99), r).ensure("roteirista", "vsl")
        assertTrue(out is QuickSkillFactory.Result.Failed)
        assertTrue(r.enabled().isEmpty())
    }

    @Test fun `segredo nos arquivos e recusado`() = runBlocking {
        val r = repo()
        assertTrue(QuickSkillFactory(Fake(secret = true), r).ensure("roteirista", "vsl") is QuickSkillFactory.Result.Failed)
        assertTrue(r.enabled().isEmpty())
    }

    @Test fun `nao reutiliza skill sem estrutura completa`() = runBlocking {
        val r = repo()
        val dir = tmp.root.resolve("skills/roteirista-de-vsl").apply { mkdirs() }
        dir.resolve("SKILL.md").writeText("---\nname: roteirista-de-vsl\ndescription: Escreve roteiros de VSL.\n---\n")
        r.refresh()
        val out = QuickSkillFactory(Fake(), r).ensure("roteirista-de-vsl", "vsl")
        assertTrue(out is QuickSkillFactory.Result.Created)
    }

    @Test fun `cota de skills novas compartilhada`() = runBlocking {
        val r = repo()
        var left = 0
        val out = QuickSkillFactory(Fake(), r).ensure("roteirista", "vsl", reserve = { left-- > 0 })
        assertTrue(out is QuickSkillFactory.Result.Failed)
    }
}
