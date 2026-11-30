package dev.fluwy.app.webhooks

/**
 * Regex segura para filtros vindos do usuário/modelo: padrão ≤ 200 caracteres, sem referências para trás nem
 * quantificadores aninhados (ReDoS), entrada truncada em 10 000 caracteres e prazo de 50 ms por avaliação
 * (a CharSequence interrompe a busca ao estourar). Sem diferenciar maiúsculas. Puro (JVM).
 */
object SafeRegex {
    const val MAX_PATTERN = 200
    const val MAX_INPUT = 10_000
    private const val DEADLINE_MS = 50L
    private val NESTED = Regex("\\([^)]*[*+][^)]*\\)\\s*[*+\\{]")
    private val BACKREF = Regex("\\\\[1-9]|\\\\k<")
    private val cache = object : LinkedHashMap<String, Regex>(64, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Regex>?) = size > 64
    }

    /** null = padrão aceito; senão o motivo da recusa. */
    fun problem(p: String): String? = when {
        p.isBlank() -> "regex vazia"
        p.length > MAX_PATTERN -> "regex longa demais (máx. $MAX_PATTERN caracteres)"
        BACKREF.containsMatchIn(p) -> "regex com referência para trás não é permitida"
        NESTED.containsMatchIn(p) -> "regex com quantificador aninhado (ex.: (a+)+) não é permitida"
        runCatching { Regex(p) }.isFailure -> "regex inválida"
        else -> null
    }

    private class Deadline(private val s: CharSequence, private val until: Long) : CharSequence {
        override val length get() = s.length
        override fun get(index: Int): Char { if (System.nanoTime() > until) throw IllegalStateException("regex timeout"); return s[index] }
        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = Deadline(s.subSequence(startIndex, endIndex), until)
        override fun toString() = s.toString()
    }

    fun find(pattern: String, input: String): Boolean {
        if (problem(pattern) != null) return false
        val re = synchronized(cache) { cache.getOrPut(pattern) { Regex(pattern, RegexOption.IGNORE_CASE) } }
        return runCatching { re.containsMatchIn(Deadline(input.take(MAX_INPUT), System.nanoTime() + DEADLINE_MS * 1_000_000)) }.getOrDefault(false)
    }
}
