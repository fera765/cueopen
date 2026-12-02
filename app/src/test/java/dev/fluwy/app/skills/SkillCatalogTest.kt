package dev.fluwy.app.skills

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SkillCatalogTest {
    private fun p(name: String, desc: String, builtIn: Boolean, md: Map<String, String> = emptyMap()) =
        SkillPackage(name, desc, File("/tmp/$name"), builtIn, true, metadata = md)

    @Test fun `categoria vem do metadata ou de heuristica estavel`() {
        assertEquals("Finanças", SkillCatalog.category("x", "qualquer", mapOf("category" to "financas")))
        assertEquals("Viagem", SkillCatalog.category("x", "qualquer", mapOf("categoria" to "viagem")))
        assertEquals("Código", SkillCatalog.category("revisor-kotlin", "Revisa código Kotlin"))
        assertEquals("Escrita", SkillCatalog.category("roteirista", "Escreve roteiros de vídeo"))
        assertEquals(SkillCatalog.OTHER, SkillCatalog.category("zzz", "faz coisas"))
        // "ui" é palavra curta: só casa como token inteiro (não dentro de "construir").
        assertEquals(SkillCatalog.OTHER, SkillCatalog.category("x", "construir"))
    }

    @Test fun `busca em nome descricao e conteudo sem acento`() {
        assertTrue(SkillCatalog.matches("relatorio", "x", "Gera relatório", null))
        assertTrue(SkillCatalog.matches("meu skill", "meu-skill", "", null))
        assertTrue(SkillCatalog.matches("tabela", "x", "y", "corpo com TABELA"))
        assertFalse(SkillCatalog.matches("tabela", "x", "y", null))
        assertTrue(SkillCatalog.matches("  ", "x", "y", null))
    }

    @Test fun `secoes usuario primeiro depois sistema com filtro`() {
        val all = listOf(p("b-sis", "Escreve textos", true), p("z-user", "Escreve posts", false), p("a-user", "Analisa planilha de dados", false), p("a-sis", "Revisa código", true))
        val secs = SkillCatalog.sections(all, "", null)
        assertEquals(listOf("Minhas skills", "Do sistema"), secs.map { it.title })
        assertEquals(listOf("a-user", "z-user"), secs[0].items.map { it.name })
        assertEquals(listOf("a-sis", "b-sis"), secs[1].items.map { it.name })
        val esc = SkillCatalog.sections(all, "", "Escrita")
        assertEquals(listOf("z-user", "b-sis"), esc.flatMap { it.items }.map { it.name })
        val busca = SkillCatalog.sections(all, "planilha", null)
        assertEquals(listOf("Minhas skills"), busca.map { it.title })
        assertEquals(listOf("Código", "Dados", "Escrita"), SkillCatalog.presentCategories(all))
    }
}
