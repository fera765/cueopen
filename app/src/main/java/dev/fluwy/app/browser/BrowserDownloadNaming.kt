package dev.fluwy.app.browser

import java.io.File
import java.net.URLDecoder

/**
 * Regras puras dos downloads do browser (testáveis na JVM): nome do arquivo a partir de
 * Content-Disposition/URL/mime, nome seguro e único e a escolha da conversa que recebe o arquivo.
 */
object BrowserDownloadNaming {
    private val MIME_EXT = mapOf(
        "application/pdf" to "pdf", "application/zip" to "zip", "application/json" to "json", "text/csv" to "csv",
        "text/plain" to "txt", "text/html" to "html", "image/png" to "png", "image/jpeg" to "jpg", "image/gif" to "gif",
        "image/webp" to "webp", "image/svg+xml" to "svg", "audio/mpeg" to "mp3", "audio/ogg" to "ogg", "video/mp4" to "mp4",
        "application/vnd.ms-excel" to "xls", "application/msword" to "doc",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" to "xlsx",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document" to "docx",
        "application/vnd.openxmlformats-officedocument.presentationml.presentation" to "pptx",
        "application/vnd.android.package-archive" to "apk", "application/gzip" to "gz", "application/x-tar" to "tar",
    )
    private val EXT_STAR = Regex("filename\\*\\s*=\\s*([^']*)'[^']*'([^;]+)", RegexOption.IGNORE_CASE)
    private val PLAIN = Regex("filename\\s*=\\s*(\"([^\"]*)\"|([^;]+))", RegexOption.IGNORE_CASE)
    private val UNSAFE = Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]")

    fun extFor(mime: String?): String? = mime?.substringBefore(';')?.trim()?.lowercase()?.let { MIME_EXT[it] }

    /** Nome indicado por Content-Disposition (filename* RFC 5987 tem prioridade). */
    fun fromDisposition(cd: String?): String? {
        if (cd.isNullOrBlank()) return null
        EXT_STAR.find(cd)?.let { m ->
            val cs = m.groupValues[1].ifBlank { "UTF-8" }
            runCatching { URLDecoder.decode(m.groupValues[2].trim().trim('"').replace("+", "%2B"), cs) }.getOrNull()
                ?.takeIf { it.isNotBlank() }?.let { return it }
        }
        return PLAIN.find(cd)?.let { m -> (m.groupValues[2].ifEmpty { m.groupValues[3] }).trim() }?.takeIf { it.isNotBlank() }
    }

    /** Último segmento do caminho da URL (decodificado); vazio para data:/blob:. */
    fun fromUrl(url: String): String? {
        if (url.startsWith("data:") || url.startsWith("blob:")) return null
        val path = url.substringBefore('#').substringBefore('?').substringAfter("://", "").substringAfter('/', "")
        val last = path.substringAfterLast('/')
        return runCatching { URLDecoder.decode(last.replace("+", "%2B"), "UTF-8") }.getOrDefault(last).takeIf { it.isNotBlank() }
    }

    /** Mime de uma data: URL (data:text/csv;base64,...). */
    fun dataMime(url: String): String? = if (url.startsWith("data:")) url.removePrefix("data:").substringBefore(',').substringBefore(';').ifBlank { null } else null

    /** Nome final: Content-Disposition → URL → "download"; acrescenta a extensão do mime quando faltar. */
    fun resolve(url: String, contentDisposition: String?, mime: String?, suggested: String? = null): String {
        val m = mime?.takeIf { it.isNotBlank() && it != "application/octet-stream" } ?: dataMime(url)
        val raw = suggested?.takeIf { it.isNotBlank() } ?: fromDisposition(contentDisposition) ?: fromUrl(url) ?: "download"
        val name = safe(raw)
        val hasExt = name.contains('.') && name.substringAfterLast('.').length in 1..8
        val ext = extFor(m)
        return if (!hasExt && ext != null) "$name.$ext" else name
    }

    fun safe(raw: String): String = raw.replace(UNSAFE, "_").trim().trim('.').ifBlank { "download" }.let { n ->
        if (n.length <= 120) n else {
            val ext = n.substringAfterLast('.', "").takeIf { it.length in 1..8 }
            if (ext != null) n.take(119 - ext.length) + "." + ext else n.take(120)
        }
    }

    /** Nome seguro e sem sobrescrever: arquivo.pdf, arquivo (2).pdf… */
    fun uniqueFile(dir: File, raw: String): File {
        val clean = safe(raw)
        var f = File(dir, clean)
        if (!f.exists()) return f
        val base = clean.substringBeforeLast('.', clean)
        val ext = clean.substringAfterLast('.', "").let { if (it.isEmpty() || it == clean) "" else ".$it" }
        var i = 2
        while (f.exists()) { f = File(dir, "$base ($i)$ext"); i++ }
        return f
    }

    data class ChatRef(val id: String, val updatedAt: Long, val internal: Boolean = false)

    /**
     * Conversa que recebe o download: a do próprio browser quando a chave é um chat; senão (browser de login,
     * hub, chave derivada) o chat cujo id prefixa a chave ou, por fim, o chat do usuário atualizado mais recentemente.
     */
    fun targetSession(browserKey: String, chats: List<ChatRef>): String? {
        chats.firstOrNull { it.id == browserKey }?.let { return it.id }
        chats.filter { browserKey.startsWith(it.id) && browserKey.length > it.id.length && !browserKey[it.id.length].isLetterOrDigit() }
            .maxByOrNull { it.id.length }?.let { return it.id }
        return chats.filter { !it.internal }.maxByOrNull { it.updatedAt }?.id
    }

    /** Workspace visto pelo agente: /root/workspace/downloads/<nome>. */
    fun guestPath(guestWorkspace: String, name: String) = guestWorkspace.trimEnd('/') + "/downloads/" + name
}
