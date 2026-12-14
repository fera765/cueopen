package dev.fluwy.app.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HybridRecallTest {
    private fun doc(id: String, text: String, title: String = "", tags: List<String> = emptyList()) =
        HybridRecall.Doc(id = id, text = text, title = title, tags = tags)

    @Test fun `paráfrase sem palavra exata relevante em comum é recuperada`() {
        val docs = listOf(
            doc("envio", "Enviar arquivo pelo WhatsApp para o cliente"),
            doc("receita", "Receita de bolo de chocolate com cobertura"),
            doc("carro", "Trocar o óleo do veículo a cada dez mil quilômetros"),
        )
        // "mando/documento" não aparece no texto; casa por conceito (enviar/arquivo).
        val ranked = HybridRecall.rank("como mando o documento pra ele?", docs)
        assertEquals("envio", ranked.first().id)
        assertEquals(1.0, ranked.first().score.synonyms, 0.001)
        assertTrue(ranked.first().score.total >= HybridRecall.MIN_SCORE)
    }

    @Test fun `sinônimo de domínio casa carro com veículo e casa com endereço`() {
        val docs = listOf(
            doc("veiculo", "O veículo fica na garagem do prédio"),
            doc("endereco", "Endereço novo fica na rua das Flores"),
            doc("outro", "Preferência de idioma português"),
        )
        assertEquals("veiculo", HybridRecall.rank("onde fica meu carro?", docs).first().id)
        assertEquals("endereco", HybridRecall.rank("qual o endereço da casa nova?", docs).first().id)
    }

    @Test fun `erro de digitação ainda encontra a memória`() {
        val docs = listOf(
            doc("projeto", "Projeto Android usa Kotlin e Compose"),
            doc("idioma", "Preferência de idioma português"),
        )
        val ranked = HybridRecall.rank("projeto androd kotln", docs)
        assertEquals("projeto", ranked.first().id)
        assertTrue("n-gramas devem sustentar o typo", ranked.first().score.ngram > 0.3)
    }

    @Test fun `memória irrelevante fica abaixo do limiar e não é injetada`() {
        val docs = listOf(
            doc("projeto", "Projeto Android usa Kotlin"),
            doc("idioma", "Preferência de idioma português"),
        )
        val scored = HybridRecall.scoreAll("receita de bolo de chocolate", docs)
        assertTrue(scored.all { it.score.total < HybridRecall.MIN_SCORE })
        assertTrue(HybridRecall.rank("receita de bolo de chocolate", docs).isEmpty())
    }

    @Test fun `ordenação coloca exato acima de paráfrase e paráfrase acima de parcial`() {
        val docs = listOf(
            doc("parcial", "Projeto de jardinagem no quintal"),
            doc("parafrase", "Mandar documento do projeto para revisão"),
            doc("exato", "Enviar arquivo do projeto para revisão"),
        )
        val ids = HybridRecall.rank("enviar arquivo projeto", docs).map { it.id }
        assertEquals(listOf("exato", "parafrase", "parcial"), ids)
    }

    @Test fun `título e tags pesam mais que o texto`() {
        val docs = listOf(
            doc("texto", "menciona kotlin uma vez no meio de um texto bem mais longo sobre outros assuntos variados"),
            doc("titulo", "nota curta", title = "Kotlin", tags = listOf("kotlin")),
        )
        assertEquals("titulo", HybridRecall.rank("kotlin", docs).first().id)
    }

    @Test fun `componentes do score são normalizados e explicáveis`() {
        val scored = HybridRecall.scoreAll(
            "mandar documento",
            listOf(doc("envio", "Enviar arquivo pelo WhatsApp")),
        ).single().score
        for (component in listOf(scored.total, scored.bm25, scored.tfidf, scored.ngram, scored.synonyms, scored.exact)) {
            assertTrue(component in 0.0..1.0)
        }
        assertTrue(scored.synonyms > 0.0)
        assertTrue(scored.bm25 > 0.0)
    }

    @Test fun `consulta vazia ou só com palavras vazias não pontua`() {
        val docs = listOf(doc("a", "Projeto Android usa Kotlin"))
        assertTrue(HybridRecall.rank("", docs).isEmpty())
        assertTrue(HybridRecall.rank("como que para", docs).isEmpty())
        assertTrue(HybridRecall.rank("kotlin", emptyList()).isEmpty())
    }
}
