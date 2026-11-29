package dev.fluwy.app.agent

/**
 * Avatar (mascote + cor) de cada membro de seção / especialista: coerente com o tema da skill e distinto dentro do
 * time. Puro (ids de mascote nativos e cores ARGB), testável na JVM.
 */
object SkillAvatar {
    data class Avatar(val face: String, val color: Long) {
        fun encode() = "$face|${java.lang.Long.toHexString(color)}"
    }

    val FACES = listOf("jelly", "bot", "ghost", "cat", "owl", "octo", "sprout", "cloud", "star", "bee", "flame", "orbit")
    val COLORS = listOf(0xFFFF6B3D, 0xFF4D8DFF, 0xFF2FBF71, 0xFFFFC53D, 0xFFB57BFF, 0xFFFF5C8A, 0xFF2EC4C4, 0xFF8A5CFF,
        0xFFFF8C42, 0xFF3DDC97, 0xFF5B8CFF, 0xFFE84393)

    /** Tema → (mascote, cor). A ordem importa: o primeiro tema com termo no nome/descrição vence. */
    private val THEMES: List<Triple<List<String>, String, Long>> = listOf(
        Triple(listOf("pesquis", "analis", "intelig", "dados", "auditor", "monitor"), "owl", 0xFF4D8DFF),
        Triple(listOf("codigo", "dev", "prototip", "bug", "site", "desempenho", "tecn"), "bot", 0xFF2EC4C4),
        Triple(listOf("escrit", "roteir", "newsletter", "comunic", "conteud", "redes", "social", "copy"), "ghost", 0xFF8A5CFF),
        Triple(listOf("design", "apresent", "criativ", "visual", "slide"), "star", 0xFFFF5C8A),
        Triple(listOf("vend", "prospec", "funil", "negoci", "contas", "renov", "outbound"), "flame", 0xFFFF6B3D),
        Triple(listOf("financ", "despes", "caixa", "fiscal", "fatur", "assinatur", "contrat"), "sprout", 0xFF2FBF71),
        Triple(listOf("agenda", "viag", "reuni", "executiv", "gabinete", "onboard", "evento"), "cloud", 0xFF5B8CFF),
        Triple(listOf("suporte", "atendim", "triagem", "chamad", "faq", "comunidade"), "cat", 0xFFFF8C42),
        Triple(listOf("orquestr", "agentes", "operac", "crm"), "octo", 0xFFB57BFF),
        Triple(listOf("marketing", "midia", "campanh", "seo", "linkedin"), "bee", 0xFFFFC53D),
    )

    private fun norm(s: String) = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

    /** Avatar preferido para a skill (tema; sem tema, derivado do nome de forma estável). */
    fun preferred(name: String, description: String = ""): Avatar {
        val n = norm(name)
        val text = n + " " + norm(description.take(300))
        val theme = THEMES.firstOrNull { (keys) -> keys.any { n.contains(it) } } ?: THEMES.firstOrNull { (keys) -> keys.any { text.contains(it) } }
        if (theme != null) return Avatar(theme.second, theme.third)
        val h = n.hashCode().mod(FACES.size * COLORS.size)
        return Avatar(FACES[h % FACES.size], COLORS[h / FACES.size % COLORS.size])
    }

    /**
     * Avatares distintos para o time: cada skill fica com o preferido se o par (mascote, cor) estiver livre; senão troca a
     * cor e, se preciso, o mascote, até achar um par livre. [fixed] (escolhas do usuário/agente) é respeitado.
     */
    fun assign(skills: List<Pair<String, String>>, fixed: Map<String, Avatar> = emptyMap()): Map<String, Avatar> {
        val used = fixed.values.toMutableSet()
        val usedColors = fixed.values.map { it.color }.toMutableSet()
        val out = LinkedHashMap<String, Avatar>()
        skills.forEach { (name, desc) ->
            fixed[name]?.let { out[name] = it; return@forEach }
            val p = preferred(name, desc)
            val ci = COLORS.indexOf(p.color).coerceAtLeast(0)
            val fi = FACES.indexOf(p.face).coerceAtLeast(0)
            val candidates = sequence {
                yield(p)
                for (dc in 1 until COLORS.size) yield(Avatar(p.face, COLORS[(ci + dc) % COLORS.size]))
                for (df in 1 until FACES.size) for (dc in COLORS.indices) yield(Avatar(FACES[(fi + df) % FACES.size], COLORS[(ci + dc) % COLORS.size]))
            }
            val pick = candidates.firstOrNull { it !in used && it.color !in usedColors } ?: candidates.first { it !in used }
            used += pick; usedColors += pick.color
            out[name] = pick
        }
        return out
    }

    /** "owl|ff4d8dff" → Avatar; null se inválido. Aceita mascote nativo ou "custom:<id>". */
    fun decode(s: String?): Avatar? {
        val t = s?.trim().orEmpty()
        val face = t.substringBefore('|').trim()
        val color = t.substringAfter('|', "").trim().removePrefix("#").removePrefix("0x").toLongOrNull(16) ?: return null
        if (face !in FACES && !face.startsWith("custom:")) return null
        val argb = if (color <= 0xFFFFFF) color or 0xFF000000 else color
        return Avatar(face, argb)
    }

    /** Cor pedida em texto ("azul", "#4D8DFF") → ARGB; null se não reconhecer. */
    fun parseColor(s: String): Long? {
        val t = norm(s.trim())
        NAMED[t]?.let { return it }
        val hex = t.removePrefix("#").removePrefix("0x").takeIf { it.matches(Regex("[0-9a-f]{6}")) } ?: return null
        return hex.toLong(16) or 0xFF000000
    }

    private val NAMED = mapOf("laranja" to 0xFFFF6B3D, "azul" to 0xFF4D8DFF, "verde" to 0xFF2FBF71, "amarelo" to 0xFFFFC53D,
        "roxo" to 0xFFB57BFF, "lilas" to 0xFFB57BFF, "rosa" to 0xFFFF5C8A, "ciano" to 0xFF2EC4C4, "turquesa" to 0xFF2EC4C4,
        "cinza" to 0xFF9C978E, "vermelho" to 0xFFE53935, "violeta" to 0xFF8A5CFF)

    /** Mascote pedido pelo id ou pelo nome exibido ("coruja", "Corujo", "gato"…). */
    fun parseFace(s: String): String? {
        val t = norm(s.trim())
        if (t in FACES) return t
        return FACE_NAMES.entries.firstOrNull { (k) -> t.contains(k) }?.value
    }

    private val FACE_NAMES = mapOf("geleia" to "jelly", "pixel" to "bot", "robo" to "bot", "fantasma" to "ghost",
        "gat" to "cat", "mia" to "cat", "coruj" to "owl", "polvo" to "octo", "broto" to "sprout", "planta" to "sprout",
        "nuvem" to "cloud", "nimbo" to "cloud", "estrel" to "star", "abelha" to "bee", "zum" to "bee", "chama" to "flame",
        "fogo" to "flame", "orbi" to "orbit", "planeta" to "orbit")
}
