package dev.fluwy.app.browser

/**
 * Sites conhecidamente pesados. Não limita o acesso (qualquer site abre, em paralelo): serve só para carregar
 * a versão leve nas Web APIs (sem imagens, vídeo, fontes e tiles) e para o diagnóstico.
 */
object HeavySites {
    /** Domínios/caminhos conhecidamente pesados (WebGL, mapas, vídeo, editores). */
    private val HEAVY = listOf(
        Regex("^https?://(www\\.)?google\\.[a-z.]+/maps", RegexOption.IGNORE_CASE),
        Regex("^https?://maps\\.google\\.[a-z.]+", RegexOption.IGNORE_CASE),
        Regex("^https?://(www\\.)?google\\.[a-z.]+/(travel|earth)", RegexOption.IGNORE_CASE),
        Regex("^https?://earth\\.google\\.com", RegexOption.IGNORE_CASE),
        Regex("^https?://([a-z0-9-]+\\.)?(youtube\\.com|youtu\\.be|figma\\.com|canva\\.com|miro\\.com|tiktok\\.com|netflix\\.com|twitch\\.tv)", RegexOption.IGNORE_CASE),
        Regex("^https?://docs\\.google\\.com/(spreadsheets|presentation)", RegexOption.IGNORE_CASE),
        Regex("^https?://(www\\.)?(waze\\.com/live-map|openstreetmap\\.org)", RegexOption.IGNORE_CASE),
    )

    fun isHeavy(url: String?): Boolean = !url.isNullOrBlank() && HEAVY.any { it.containsMatchIn(url.trim()) }
}
