package dev.fluwy.app.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class SkillAvatarTest {
    @Test fun `coerente com o tema`() {
        assertEquals("owl", SkillAvatar.preferred("pesquisa-de-contas").face)
        assertEquals("flame", SkillAvatar.preferred("prospeccao-outbound").face)
        assertEquals("ghost", SkillAvatar.preferred("escritor-de-newsletter").face)
        assertEquals(SkillAvatar.preferred("xyz-qualquer"), SkillAvatar.preferred("xyz-qualquer"))
    }

    @Test fun `distinto dentro do time, inclusive mesmo tema`() {
        val team = listOf("pesquisa-de-contas", "inteligencia-competitiva", "analista-de-funil", "analista-de-feedback", "roteirista", "a", "b")
        val av = SkillAvatar.assign(team.map { it to "" })
        assertEquals(team.size, av.values.toSet().size)
        assertEquals(team.size, av.values.map { it.color }.toSet().size)
    }

    @Test fun `todas as 56 nativas recebem avatares distintos`() {
        val root = listOf(File("src/main/assets/skills"), File("app/src/main/assets/skills")).first { it.isDirectory }
        val names = root.listFiles()!!.filter { it.isDirectory }.map { it.name to "" }
        val av = SkillAvatar.assign(names)
        assertEquals(names.size, av.values.toSet().size)
    }

    @Test fun `escolha fixa e respeitada e codificacao ida e volta`() {
        val fixed = SkillAvatar.Avatar("cat", 0xFF4D8DFF)
        val av = SkillAvatar.assign(listOf("roteirista" to "", "pesquisa" to ""), mapOf("roteirista" to fixed))
        assertEquals(fixed, av["roteirista"])
        assertEquals(fixed, SkillAvatar.decode(fixed.encode()))
        assertEquals(SkillAvatar.Avatar("owl", 0xFF4D8DFF), SkillAvatar.decode("owl|#4D8DFF"))
        assertNull(SkillAvatar.decode("dragao|ff0000"))
    }

    @Test fun `pedido em portugues`() {
        assertEquals("owl", SkillAvatar.parseFace("Coruja"))
        assertEquals("bot", SkillAvatar.parseFace("robô"))
        assertEquals(0xFF4D8DFF, SkillAvatar.parseColor("Azul"))
        assertEquals(0xFF123456, SkillAvatar.parseColor("#123456"))
        assertNull(SkillAvatar.parseColor("furta-cor"))
        assertNotNull(SkillAvatar.parseFace("star"))
    }
}
