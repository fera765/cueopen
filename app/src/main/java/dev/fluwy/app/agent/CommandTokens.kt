package dev.fluwy.app.agent

/**
 * Tokens de comando que aparecem em azul na bolha do usuário e no composer: `@skill-creator`/`/comando` no início
 * da mensagem e `@APIHUB:<slug>` / `@CONECTOR:<chave>` em qualquer posição. Puro, testável na JVM.
 */
object CommandTokens {
    private val LEADING = Regex("^\\s*([@/][A-Za-z][A-Za-z0-9_-]*)")
    private val INLINE = Regex("@(?:APIHUB|CONECTOR):[A-Za-z0-9_.:-]+")

    fun find(text: String): List<IntRange> {
        val out = mutableListOf<IntRange>()
        LEADING.find(text)?.let { m ->
            val g = m.groups[1]!!
            val tok = g.value
            // "/" sempre é comando; "@" só para comandos conhecidos (menções a skills/conectores têm destaque próprio).
            if (tok.startsWith("/") || tok.equals("@skill-creator", true)) out += g.range
        }
        INLINE.findAll(text).forEach { m -> if (out.none { it.first <= m.range.first && m.range.last <= it.last }) out += m.range }
        return out.sortedBy { it.first }
    }
}
