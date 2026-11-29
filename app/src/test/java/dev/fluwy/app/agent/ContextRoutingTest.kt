package dev.fluwy.app.agent

import dev.fluwy.app.data.ChatItem
import dev.fluwy.app.data.QuestionOption
import dev.fluwy.app.data.QuestionSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextRoutingTest {
    @Test fun `skill propria inline, delegado em subagente`() {
        assertEquals(ContextRouting.Mode.INLINE_SKILL, ContextRouting.mode(ContextRouting.Work.OWN_TASK))
        listOf(ContextRouting.Work.SECTION_MEMBER, ContextRouting.Work.ARMY_SPECIALIST, ContextRouting.Work.PARALLEL_WORKER)
            .forEach { assertEquals(ContextRouting.Mode.SUBAGENT, ContextRouting.mode(it)) }
    }

    @Test fun `cofre nao vaza entre contextos`() {
        assertEquals("section_s1", ContextRouting.vaultScope("chatA", "s1"))
        assertEquals("worker1", ContextRouting.vaultScope("worker1", null))
        assertTrue(ContextRouting.vaultScope("worker1", null) != ContextRouting.vaultScope("pai", null))
    }

    @Test fun `resumo condensado`() {
        val long = "Feito.\n\n\n\n```\n" + "x\n".repeat(500) + "```\n" + "detalhe ".repeat(400)
        val c = ContextRouting.condense(long, 300)
        assertTrue(c.length <= 300 + 60)
        assertTrue(c.contains("[bloco de código omitido]"))
        assertFalse(c.contains("\n\n\n"))
        assertTrue(c.endsWith("detalhes no chat do agente]"))
        assertEquals("curto", ContextRouting.condense("curto"))
    }

    @Test fun `entrevista antes de criar secao`() {
        val ask = listOf<ChatItem>(ChatItem.User(text = "crie uma seção de marketing"))
        assertTrue(SectionIntake.needsQuestions(ask))
        val q = ChatItem.Question(questions = listOf(QuestionSpec("Qual o objetivo?", "Objetivo", listOf(QuestionOption("a"), QuestionOption("b")), false, true)))
        assertFalse(SectionIntake.needsQuestions(ask + q))
        assertFalse(SectionIntake.needsQuestions(listOf(ChatItem.User(text = "crie a seção direto, sem perguntas"))))
    }
}
