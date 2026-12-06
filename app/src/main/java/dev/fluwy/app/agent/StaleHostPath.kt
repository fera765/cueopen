package dev.fluwy.app.agent

/**
 * O agente às vezes reutiliza o caminho real do aparelho (…/chat-environments/<env>/public/workspace/x.html)
 * visto num resultado anterior; quando o ambiente é recriado o sufixo muda e o WebView dava ERR_FILE_NOT_FOUND.
 */
object StaleHostPath {
    private val re = Regex("^/data/(?:user/\\d+|data)/[^/]+/files/chat-environments/[^/]+/public/(workspace(?:/.*)?)$")

    fun toGuest(path: String): String? = re.find(path)?.groupValues?.get(1)?.let { "/root/$it" }
}
