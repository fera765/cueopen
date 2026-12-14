package dev.fluwy.app.agent

import java.text.Normalizer
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Recall híbrido de memórias, 100% local e determinístico (sem embeddings externos nem rede).
 *
 * Combina quatro sinais normalizados em 0..1, todos explicáveis no [Score]:
 * 1. BM25 sobre tokens normalizados (sem acento, stem leve pt-BR e sinônimos do
 *    [ToolSearch.tokens], reaproveitado), com título e tags pesando mais que o texto;
 * 2. cosseno TF-IDF sobre os mesmos tokens, com sinônimos de domínio dobrados num
 *    conceito canônico (ex.: "mandar o documento" casa com "enviar arquivo");
 * 3. cosseno de n-gramas de caracteres (3–5), que tolera erro de digitação e
 *    variação morfológica ("androd" ≈ "android");
 * 4. cobertura de conceitos: fração dos conceitos sinônimos da consulta presentes
 *    no documento — é o sinal que sustenta paráfrase sem palavra exata em comum;
 * 5. cobertura exata: fração dos tokens-base da consulta presentes no documento,
 *    para o casamento literal ordenar acima da paráfrase equivalente.
 *
 * O total é a soma ponderada dos sinais mais um bônus pequeno por uso. Abaixo de
 * [MIN_SCORE] a memória é considerada irrelevante e não é injetada no prompt.
 */
internal object HybridRecall {
    /** Limiar de relevância: abaixo disso, não injeta (evita memória irrelevante no contexto). */
    const val MIN_SCORE = 0.16

    private const val W_BM25 = 0.30
    private const val W_TFIDF = 0.25
    private const val W_NGRAM = 0.20
    private const val W_SYNONYM = 0.15
    private const val W_EXACT = 0.10
    private const val K1 = 1.2
    private const val B = 0.75

    /** Documento de memória já achatado para pontuação (título/tags pesam mais). */
    data class Doc(
        val id: String,
        val text: String,
        val title: String = "",
        val tags: List<String> = emptyList(),
        val uses: Int = 0,
    )

    /** Pontuação explicável: cada componente em 0..1 e o total ponderado. */
    data class Score(
        val total: Double,
        val bm25: Double,
        val tfidf: Double,
        val ngram: Double,
        val synonyms: Double,
        val exact: Double,
        val usesBonus: Double,
    )

    data class Scored(val id: String, val score: Score)

    private val STOP = setOf(
        "que", "com", "para", "por", "uma", "uns", "umas", "dos", "das", "nos", "nas",
        "sobre", "mais", "como", "ele", "ela", "seu", "sua", "meu", "minha", "isso",
        "esse", "essa", "este", "esta", "qual", "quando", "onde", "quem", "pra", "the", "and", "for",
    )

    /**
     * Sinônimos de domínio (formas já com stem leve) dobrados num conceito canônico.
     * Complementa a tabela do tools_search (envi/arquiv/agend/…), que já vem em
     * [ToolSearch.tokens]; aqui entram os conceitos típicos de memória pessoal.
     */
    private val CONCEPTS: Map<String, String> = buildMap {
        fun group(concept: String, vararg forms: String) = forms.forEach { put(it, concept) }
        group("enviar", "envi", "mand", "send", "despach", "encaminh")
        group("arquivo", "arquiv", "document", "file", "anex")
        group("veiculo", "carr", "carro", "automovel", "veicul", "motociclet", "moto")
        group("moradia", "casa", "residenci", "enderec", "moradi", "apartament", "apto")
        group("trabalho", "trabalh", "empreg", "empres", "profissa", "cargo")
        group("comprar", "compr", "adquir", "aquisica", "encomend")
        group("pagamento", "prec", "cust", "pagament", "dinheir", "boleto", "fatura", "conta")
        group("contato", "telefon", "celul", "contat", "whatsapp", "email", "correio")
        group("aniversario", "aniversari", "nasciment")
        group("filho", "filh", "crianc", "bebe")
        group("conjuge", "espos", "marid", "companheir", "namorad")
        group("saude", "doenc", "saud", "remedi", "medicament", "medic", "hospital")
        group("viagem", "viagem", "viaj", "voo", "hospedagem", "hotel", "passagem")
        group("comida", "comid", "restaurant", "alimentaca", "almoc", "jantar")
        group("reuniao", "reuniao", "encontr", "compromiss", "agend", "lembret")
        group("projeto", "projet", "aplicativ", "sistem", "program")
        group("preferencia", "prefer", "gost", "ador", "favorit")
        group("familia", "famili", "mae", "pai", "irmao", "irma")
        group("dinheiro_banco", "banco", "pix", "transferenci", "saldo", "cartao")
    }

    private val SUFFIXES = listOf(
        "amente", "mente", "coes", "cao", "soes", "sao", "oes", "ando", "endo", "indo",
        "ados", "adas", "idos", "idas", "ado", "ada", "ido", "ida", "ar", "er", "ir",
        "as", "es", "os", "is", "a", "e", "o", "s",
    )

    private fun stem(word: String): String {
        if (word.length <= 4) return word
        for (suffix in SUFFIXES) {
            if (word.endsWith(suffix) && word.length - suffix.length >= 3) {
                return word.dropLast(suffix.length)
            }
        }
        return word
    }

    /** Tokens-base normalizados (sem acento, stem leve), sem expansão de sinônimos. */
    fun baseTokens(text: String): List<String> =
        Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 3 && it !in STOP }
            .map(::stem)
            .distinct()

    /**
     * Tokens para pontuação: base + expansões do tools_search, com conceito canônico
     * aplicado (sinônimo vira o conceito) e sem duplicar dentro do mesmo campo.
     */
    fun tokens(text: String): List<String> =
        (baseTokens(text) + ToolSearch.tokens(text).filter { it.length >= 3 && it !in STOP })
            .map { CONCEPTS[it] ?: it }
            .distinct()

    /** Conceitos sinônimos presentes num texto (para o sinal de cobertura). */
    private fun conceptsIn(text: String): Set<String> =
        ToolSearch.tokens(text).mapNotNull { CONCEPTS[it] }.toSet()

    /** N-gramas de caracteres (3–5) de cada token, com contagem. */
    private fun charGrams(tokens: List<String>): Map<String, Int> {
        val grams = HashMap<String, Int>()
        for (token in tokens.toSet()) {
            if (token.length < 3) continue
            for (n in 3..5) {
                if (token.length < n) break
                for (i in 0..token.length - n) {
                    val gram = token.substring(i, i + n)
                    grams[gram] = (grams[gram] ?: 0) + 1
                }
            }
        }
        return grams
    }

    private fun cosine(a: Map<String, Double>, b: Map<String, Double>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val (small, big) = if (a.size <= b.size) a to b else b to a
        var dot = 0.0
        for ((key, value) in small) dot += value * (big[key] ?: 0.0)
        if (dot <= 0.0) return 0.0
        val normA = sqrt(a.values.sumOf { it * it })
        val normB = sqrt(b.values.sumOf { it * it })
        if (normA <= 0.0 || normB <= 0.0) return 0.0
        return (dot / (normA * normB)).coerceIn(0.0, 1.0)
    }

    /**
     * Pontua todos os documentos contra a consulta, do mais relevante ao menos.
     * Não filtra: quem chama decide o limiar (ver [rank]).
     */
    fun scoreAll(query: String, docs: List<Doc>): List<Scored> {
        if (docs.isEmpty()) return emptyList()
        val queryTokens = tokens(query)
        if (queryTokens.isEmpty()) return docs.map { Scored(it.id, Score(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)) }
        val queryConcepts = conceptsIn(query)
        val queryBase = baseTokens(query).toSet()
        val queryGrams = charGrams(queryTokens).mapValues { it.value.toDouble() }

        // Tokens ponderados por campo: título ×3, tags ×2, texto ×1.
        val docTokens = docs.map { doc ->
            tokens(doc.title).flatMap { listOf(it, it, it) } +
                doc.tags.flatMap { tag -> tokens(tag).flatMap { listOf(it, it) } } +
                tokens(doc.text)
        }
        val n = docs.size
        val df = HashMap<String, Int>()
        docTokens.forEach { toks -> toks.toSet().forEach { df[it] = (df[it] ?: 0) + 1 } }
        fun idf(term: String): Double = ln(1.0 + (n - (df[term] ?: 0) + 0.5) / ((df[term] ?: 0) + 0.5))
        fun tfidfIdf(term: String): Double = ln((n + 1.0) / ((df[term] ?: 0) + 1.0)) + 1.0
        val avgLen = docTokens.sumOf { it.size }.toDouble() / n
        val queryTfIdf = queryTokens.groupingBy { it }.eachCount()
            .mapValues { (term, count) -> (1.0 + ln(count.toDouble())) * tfidfIdf(term) }

        return docs.mapIndexed { index, doc ->
            val toks = docTokens[index]
            val tf = toks.groupingBy { it }.eachCount()

            // 1) BM25 clássico, saturado para 0..1 (limiar estável entre corpora).
            val bm25Raw = queryTokens.toSet().sumOf { term ->
                val f = tf[term] ?: return@sumOf 0.0
                val denom = f + K1 * (1.0 - B + B * toks.size / avgLen.coerceAtLeast(1.0))
                idf(term) * f * (K1 + 1.0) / denom
            }
            val bm25 = bm25Raw / (bm25Raw + 2.5)

            // 2) Cosseno TF-IDF.
            val docTfIdf = tf.mapValues { (term, count) -> (1.0 + ln(count.toDouble())) * tfidfIdf(term) }
            val tfidf = cosine(queryTfIdf, docTfIdf)

            // 3) Cosseno de n-gramas de caracteres (typo/morfologia).
            val docGrams = charGrams(toks).mapValues { it.value.toDouble() }
            val ngram = cosine(queryGrams, docGrams)

            // 4) Cobertura de conceitos sinônimos da consulta.
            val docConcepts = conceptsIn(doc.title + " " + doc.tags.joinToString(" ") + " " + doc.text)
            val synonyms = if (queryConcepts.isEmpty()) 0.0
                else queryConcepts.count { it in docConcepts }.toDouble() / queryConcepts.size

            // 5) Cobertura exata dos tokens-base (literal acima da paráfrase).
            val docBase = baseTokens(doc.title + " " + doc.tags.joinToString(" ") + " " + doc.text).toSet()
            val exact = if (queryBase.isEmpty()) 0.0
                else queryBase.count { it in docBase }.toDouble() / queryBase.size

            val usesBonus = minOf(0.03, ln(1.0 + doc.uses) * 0.01)
            val total = (W_BM25 * bm25 + W_TFIDF * tfidf + W_NGRAM * ngram +
                W_SYNONYM * synonyms + W_EXACT * exact + usesBonus).coerceIn(0.0, 1.0)
            Scored(doc.id, Score(total, bm25, tfidf, ngram, synonyms, exact, usesBonus))
        }.sortedByDescending { it.score.total }
    }

    /** Documentos relevantes (total ≥ [minScore]), ordenados por relevância. */
    fun rank(query: String, docs: List<Doc>, minScore: Double = MIN_SCORE): List<Scored> =
        scoreAll(query, docs).filter { it.score.total >= minScore }
}
