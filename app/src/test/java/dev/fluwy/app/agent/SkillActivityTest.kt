package dev.fluwy.app.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SkillActivityTest {
    private fun args(vararg kv: Pair<String, String>): (String) -> String = { k -> kv.toMap()[k].orEmpty() }

    @Test fun `skill carregada`() {
        val u = SkillActivity.classify("skill_load", args("name" to "roteirista"))!!
        assertEquals(SkillActivity.Kind.LOADED, u.kind)
        assertEquals("Skill carregada · roteirista", u.title)
        assertTrue(SkillActivity.isSkillTitle(u.title))
    }

    @Test fun `conhecimento e arquivo lidos`() {
        val k = SkillActivity.classify("file_read", args("path" to "/root/skills/roteirista/conhecimento/ganchos.md"))!!
        assertEquals(SkillActivity.Kind.KNOWLEDGE, k.kind)
        assertEquals("Skill roteirista · conhecimento lido: ganchos.md", k.title)
        val f = SkillActivity.classify("file_read", args("path" to "/root/skills/roteirista/assets/modelo.txt"))!!
        assertEquals(SkillActivity.Kind.FILE, f.kind)
        assertEquals("assets/modelo.txt", f.detail)
    }

    @Test fun `script executado no shell`() {
        val u = SkillActivity.classify("shell", args("command" to "cd /root/workspace && python3 /root/skills/analista-de-funil/scripts/placar.py dados.csv"))!!
        assertEquals(SkillActivity.Kind.SCRIPT, u.kind)
        assertEquals("analista-de-funil", u.skill)
        assertEquals("placar.py", u.detail)
        assertEquals("Skill analista-de-funil · script executado: placar.py", u.title)
    }

    @Test fun `fora de skills nao vira pilula de skill`() {
        assertNull(SkillActivity.classify("file_read", args("path" to "/root/workspace/a.md")))
        assertNull(SkillActivity.classify("shell", args("command" to "ls /root/skills")))
        assertNull(SkillActivity.classify("file_read", args("path" to "/root/skills/x/")))
        assertNull(SkillActivity.classify("skill_load", args()))
        assertEquals(false, SkillActivity.isSkillTitle("Lendo arquivo"))
    }
}
