package dev.fluwy.app.browser

/**
 * Regras puras da resiliência das Web APIs (testadas na JVM): quando repetir uma chamada sozinho e quais
 * recursos cortar para páginas pesadas ficarem leves.
 */
object WebApiRetryPolicy {
    enum class Failure { RENDERER_DIED, LOW_MEMORY, RATE_LIMIT, WARMUP, OTHER, NONE }

    fun isHttpUrl(u: String) = Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(u)

    const val RUN_STAGE = "rodar o código"
    /** A dica de await só vale para tempo esgotado; um erro lançado pelo código (429, seletor) não é await pendente. */
    fun stageLabel(stage: String, timedOut: Boolean): String =
        if (stage == RUN_STAGE && timedOut) "$stage (algum await não terminou: confira api.wait/fetch/seletores)" else stage

    fun classify(result: String): Failure = when {
        result.contains("\"ok\":true") -> Failure.NONE
        result.contains("memória insuficiente") -> Failure.LOW_MEMORY
        RATE.containsMatchIn(result) -> Failure.RATE_LIMIT
        RENDERER.any { result.contains(it, ignoreCase = true) } -> Failure.RENDERER_DIED
        !result.contains("tempo esgotado") && !result.contains("\"blocked\":true") && WARMUP.containsMatchIn(result) -> Failure.WARMUP
        else -> Failure.OTHER
    }

    /** Página fria na 1ª chamada: bootstrap/handshake do site ainda não aconteceu (ex.: "nenhum /x capturado em 45s"). */
    private val WARMUP = Regex("bootstrap|capturad[oa]|not ready|não ficou pronto|timeout|timed out", RegexOption.IGNORE_CASE)
    private val RATE = Regex("\\b429\\b|rate.?limit|too many requests", RegexOption.IGNORE_CASE)
    private val RENDERER = listOf("motor do browser", "aba recriada", "renderer", "a aba do browser não existe mais")
    private val WRITE = Regex("(^|_)(send|post|reply|delete|remove|create|edit|update|forward|react|block|mark|pay|buy|upload|publish)(_|$)", RegexOption.IGNORE_CASE)

    /** Só repete o que é leitura: API não sensível e sem verbo de escrita no slug. */
    fun idempotent(slug: String, sensitive: Boolean): Boolean = !sensitive && !WRITE.containsMatchIn(slug)

    /** Uma única repetição automática, apenas quando o renderer morreu durante a chamada. */
    fun shouldRetry(result: String, attempt: Int, slug: String, sensitive: Boolean): Boolean =
        attempt == 0 && classify(result).let { it == Failure.RENDERER_DIED || it == Failure.WARMUP } && idempotent(slug, sensitive)

    /** Segundos sugeridos em "tente de novo em X s" (lidos da mensagem; 30 s por padrão). */
    fun retryAfterSec(result: String): Int? = when (classify(result)) {
        Failure.LOW_MEMORY -> Regex("tente de novo em (\\d+) s").find(result)?.groupValues?.get(1)?.toIntOrNull() ?: 30
        Failure.RATE_LIMIT -> 120
        else -> null
    }
}

/**
 * Página leve para Web APIs em sites pesados: imagens, vídeo, áudio e fontes respondem vazio (os scrapers leem o DOM,
 * não precisam dos pixels). Nunca bloqueia o documento principal, scripts, CSS ou dados (XHR/fetch).
 */
object LightPagePolicy {
    private val MEDIA_EXT = Regex("\\.(png|jpe?g|gif|webp|avif|bmp|ico|svg|mp4|webm|m4s|mp3|ogg|wav|woff2?|ttf|otf)(\\?|#|$)", RegexOption.IGNORE_CASE)
    private val TILE = Regex("^https?://([a-z0-9-]+\\.)?(ggpht\\.com|googleusercontent\\.com|gstatic\\.com/(maps|streetview)|google\\.[a-z.]+/maps/vt|khms\\d*\\.google)", RegexOption.IGNORE_CASE)

    fun shouldBlock(url: String, accept: String?, mainFrame: Boolean): Boolean {
        if (mainFrame || url.startsWith("data:") || url.startsWith("blob:")) return false
        val a = accept.orEmpty().lowercase()
        if (a.startsWith("image/") || a.startsWith("video/") || a.startsWith("audio/") || a.startsWith("font/")) return true
        return MEDIA_EXT.containsMatchIn(url) || (TILE.containsMatchIn(url) && !a.contains("json") && !a.contains("javascript"))
    }
}
