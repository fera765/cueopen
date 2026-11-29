package dev.fluwy.app.skills.creator

import dev.fluwy.app.skills.SkillRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Retomar após pausa: com rascunho válido, o loop não planeja nem gera de novo. */
class SkillCreatorSeedTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun `retoma do rascunho sem planejar`() = runBlocking {
        val calls = mutableListOf<String>()
        val model = object : CreatorModel {
            override suspend fun complete(system: String?, user: String, maxTokens: Int, json: Boolean): CreatorReply {
                calls += user.take(30)
                return CreatorReply(when {
                    "Crie casos de teste" in user -> """{"cases":[{"prompt":"vsl","criteria":[],"should_trigger":true}]}"""
                    "Você chamaria skill_load" in user -> """{"use": true}"""
                    "avaliador rigoroso" in user -> """{"pass": true, "motivo": "ok"}"""
                    system != null -> "resposta"
                    else -> "{}"
                }, 10)
            }
        }
        val repo = SkillRepository(tmp.newFolder("skills"), tmp.root.resolve("state.json"))
        val seed = mapOf("SKILL.md" to "---\nname: vsl\ndescription: Escreve VSL. Use quando pedirem VSL.\n---\n\n# Passos\n")
        SkillCreatorLoop(model, repo, tmp.root.resolve("d"), "SYS").run("vsl", seed)
        assertTrue(calls.none { "Planeje" in it || "Escreva a skill" in it })
    }
}
