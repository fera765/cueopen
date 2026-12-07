package dev.fluwy.app.ui.appicon

/**
 * Catálogo único dos ícones do app: usado pela Aparência (prévias animadas), pela splash e para mapear o
 * activity-alias `dev.fluwy.app.icon.<id>` do AndroidManifest. As formas usam o mesmo pathData (viewport 108)
 * dos vetores `res/drawable/ic_launcher_fg*.xml`; mantenha os dois em sincronia (há teste).
 */
enum class IconShape(val path: String) {
    OVAL("M54,22 C72,22 82,34 82,52 C82,72 70,84 54,84 C38,84 26,72 26,52 C26,34 36,22 54,22 Z"),
    CIRCLE("M54,22 A32,32 0 1,1 54,86 A32,32 0 1,1 54,22 Z"),
    DROP("M54,18 C60,30 82,42 82,60 C82,76 70,86 54,86 C38,86 26,76 26,60 C26,42 48,30 54,18 Z"),
    CLOUD("M36,80 C26,80 22,70 27,63 C20,57 24,44 35,45 C35,32 47,26 55,31 C63,24 77,30 76,43 C86,43 90,57 82,63 C88,71 82,80 72,80 Z"),
    HEXAGON("M54,22 L82,38 L82,70 L54,86 L26,70 L26,38 Z"),
    SQUIRCLE("M54,24 C78,24 84,30 84,54 C84,78 78,84 54,84 C30,84 24,78 24,54 C24,30 30,24 54,24 Z"),
    STAR("M46.7,27.9 Q54.0,21.0 61.3,27.9 Q68.7,34.8 77.5,39.6 Q86.3,44.5 82.1,53.6 Q77.8,62.7 75.9,72.6 Q74.0,82.5 64.0,81.3 Q54.0,80.0 44.0,81.3 Q34.0,82.5 32.1,72.6 Q30.2,62.7 25.9,53.6 Q21.7,44.5 30.5,39.6 Q39.3,34.8 46.7,27.9 Z"),
    BLOB("M54,22 C74,20 86,36 84,54 C82,74 70,86 52,84 C34,82 22,70 24,52 C26,34 36,24 54,22 Z");
}

/** Estilo do rosto: prompt ">_", olhinhos com sorriso, ou ">" com cursor em bloco. */
enum class IconFace { PROMPT, EYES, CURSOR }

/** Cores em ARGB (Long) para o catálogo ser testável na JVM sem Android. */
data class AppIconSpec(
    val id: String,
    val label: String,
    val shape: IconShape,
    val face: IconFace,
    val bgTop: Long,
    val bgBottom: Long,
    val fill: Long,
    val ink: Long,
) {
    val alias: String get() = "$ALIAS_PREFIX$id"
    val gradient: Boolean get() = bgTop != bgBottom
}

const val ALIAS_PREFIX = "dev.fluwy.app.icon."

object AppIconCatalog {
    const val DEFAULT_ID = "Classic"
    val all: List<AppIconSpec> = listOf(
        AppIconSpec("Classic", "Clássico", IconShape.OVAL, IconFace.PROMPT, 0xFFF4F1EA, 0xFFF4F1EA, 0xFFFF6B3D, 0xFF111111),
        AppIconSpec("Night", "Noite", IconShape.OVAL, IconFace.PROMPT, 0xFF141414, 0xFF141414, 0xFFFF7A50, 0xFF141414),
        AppIconSpec("Mint", "Menta", IconShape.OVAL, IconFace.PROMPT, 0xFF14A894, 0xFF14A894, 0xFFF4F1EA, 0xFF111111),
        AppIconSpec("Grape", "Uva", IconShape.OVAL, IconFace.PROMPT, 0xFF7C5CFF, 0xFF7C5CFF, 0xFFFFD166, 0xFF111111),
        AppIconSpec("Ocean", "Oceano", IconShape.OVAL, IconFace.PROMPT, 0xFF2F7CF6, 0xFF2F7CF6, 0xFFFFFFFF, 0xFF111111),
        AppIconSpec("Mono", "Mono", IconShape.OVAL, IconFace.PROMPT, 0xFF151515, 0xFF151515, 0xFFF3F1EC, 0xFF151515),
        AppIconSpec("Bubble", "Bolha", IconShape.CIRCLE, IconFace.EYES, 0xFFFFE3EC, 0xFFFFC2D4, 0xFFFFFFFF, 0xFF2A1A22),
        AppIconSpec("Drop", "Gota", IconShape.DROP, IconFace.PROMPT, 0xFF0F172A, 0xFF1E3A8A, 0xFF38BDF8, 0xFF0F172A),
        AppIconSpec("Cloud", "Nuvem", IconShape.CLOUD, IconFace.EYES, 0xFF8EC5FF, 0xFFD6ECFF, 0xFFFFFFFF, 0xFF1F2A44),
        AppIconSpec("Hex", "Hexágono", IconShape.HEXAGON, IconFace.CURSOR, 0xFF1B1B1F, 0xFF1B1B1F, 0xFFFACC15, 0xFF1B1B1F),
        AppIconSpec("Squircle", "Squircle", IconShape.SQUIRCLE, IconFace.PROMPT, 0xFFFF8A5B, 0xFFFF3D6E, 0xFFFFF6EC, 0xFF2B1020),
        AppIconSpec("Star", "Estrela", IconShape.STAR, IconFace.EYES, 0xFFFFF4C2, 0xFFFFD86B, 0xFFFF9F1C, 0xFF3A2500),
        AppIconSpec("Sunset", "Pôr do sol", IconShape.OVAL, IconFace.EYES, 0xFFFF7E5F, 0xFF7B4397, 0xFFFFE3B3, 0xFF2A0F2E),
        AppIconSpec("NeonPink", "Neon rosa", IconShape.SQUIRCLE, IconFace.PROMPT, 0xFF0B0614, 0xFF1A0B2E, 0xFF14081F, 0xFFFF2BD6),
        AppIconSpec("NeonGreen", "Neon verde", IconShape.HEXAGON, IconFace.PROMPT, 0xFF020A06, 0xFF04140C, 0xFF05140C, 0xFF39FF88),
        AppIconSpec("Pastel", "Pastel", IconShape.BLOB, IconFace.EYES, 0xFFCDEFE3, 0xFFF6D6F0, 0xFFFFFDF8, 0xFF5B4B6B),
        AppIconSpec("Retro", "Retrô", IconShape.SQUIRCLE, IconFace.CURSOR, 0xFFF2E3C6, 0xFFE9CFA0, 0xFF2F4F3A, 0xFFB8FF9E),
        AppIconSpec("Lava", "Lava", IconShape.DROP, IconFace.EYES, 0xFFFFB000, 0xFFE5341B, 0xFFFFF1D6, 0xFF3A0A00),
        AppIconSpec("Forest", "Floresta", IconShape.CLOUD, IconFace.PROMPT, 0xFF1E4D2B, 0xFF0E2A17, 0xFFCDE8B0, 0xFF12301B),
        AppIconSpec("Candy", "Doce", IconShape.STAR, IconFace.PROMPT, 0xFFA0E7FF, 0xFFFFB3E6, 0xFFFFFFFF, 0xFF6A2C70),
    )

    fun byId(id: String?): AppIconSpec = all.firstOrNull { it.id == id } ?: all.first { it.id == DEFAULT_ID }
}
