package dev.fluwy.app.agent

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Regras puras do envio de mídia pelo API Hub (whatsapp_send_file e afins): normaliza `attach` (caminho do workspace,
 * URL https, data URL, handle de arquivo) para `file_path`/`file`, nunca descarta campos de anexo em silêncio,
 * decide a conversão de áudio (voz = ogg/opus) e separa vários destinatários. Sem Android: testável na JVM.
 */
object WaMediaArgs {
    const val MAX_BYTES = 16L * 1024 * 1024
    const val MAX_STICKER_BYTES = 1L * 1024 * 1024
    const val MAX_RECIPIENTS = 20
    /** Pausa entre envios para vários destinatários (anti-spam). */
    const val PAUSE_MS = 4_000L
    /** Chaves que o modelo usa para anexo: todas viram file_path/file, nenhuma some. */
    private val ALIASES = listOf("attach", "attachment", "media", "image", "image_path", "path", "url", "file_url", "audio", "video", "document")

    val MEDIA_APIS = setOf("whatsapp_send_file")

    data class Norm(val args: JsonObject, val error: String? = null)

    private fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

    /** É uma referência remota/embutida (vai em `file`) e não um caminho do workspace (vai em `file_path`). */
    fun isInline(v: String) = v.startsWith("data:") || Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(v)

    /**
     * Move o anexo para `file`/`file_path`. Handle pix:… que chegou aqui não foi resolvido (expirado/inválido) → erro.
     * [slug] fora de [MEDIA_APIS] só ganha o mapeamento se tiver anexo; sem anexo devolve args iguais.
     */
    fun normalize(slug: String, args: JsonObject): Norm {
        val m = args.toMutableMap()
        if (m["file"].str() == null && m["file_path"].str() == null) {
            val key = (if (slug in MEDIA_APIS) ALIASES else listOf("attach")).firstOrNull { m[it].str() != null }
            if (key != null) {
                val v = m[key].str()!!
                if (v.startsWith("pix:")) return Norm(args, "attach=$v não foi resolvido (handle Pix expirado ou de outra conversa). Gere outro com pix_qr.")
                m.remove(key)
                if (isInline(v)) m["file"] = JsonPrimitive(v) else m["file_path"] = JsonPrimitive(v.removePrefix("file://"))
            }
        }
        if (m["file"].str() == null) m.remove("file")
        m.remove("as")
        if (slug in MEDIA_APIS && m["file"].str() == null && m["file_path"].str() == null)
            return Norm(JsonObject(m), "falta o arquivo: informe attach (pix:…, caminho do workspace ou URL https), file_path ou file (data URL).")
        return Norm(JsonObject(m))
    }

    /** MIME pelo nome do arquivo (mais confiável que o do sistema para webp/opus/mp3). */
    fun mimeOf(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"; "png" -> "image/png"; "webp" -> "image/webp"; "gif" -> "image/gif"
        "mp4", "m4v" -> "video/mp4"; "3gp" -> "video/3gpp"; "mov" -> "video/quicktime"; "webm" -> "video/webm"
        "mp3" -> "audio/mpeg"; "ogg", "opus", "oga" -> "audio/ogg"; "m4a", "aac" -> "audio/mp4"; "wav" -> "audio/wav"; "amr" -> "audio/amr"
        "pdf" -> "application/pdf"; "txt" -> "text/plain"; "csv" -> "text/csv"; "zip" -> "application/zip"
        "doc" -> "application/msword"; "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        else -> "application/octet-stream"
    }

    fun mimeOfDataUrl(d: String): String = d.removePrefix("data:").substringBefore(',').substringBefore(';').ifBlank { "application/octet-stream" }

    fun isTrue(e: JsonElement?) = e.str()?.lowercase() == "true"

    enum class Audio { AS_IS, CONVERT_TO_OPUS }

    /** Mensagem de voz (voice=true) exige ogg/opus; outro áudio (mp3, m4a, wav…) é convertido. Sem voice vai como arquivo. */
    fun audioPlan(mime: String, voice: Boolean): Audio =
        if (voice && mime.startsWith("audio/") && mime != "audio/ogg" && mime != "audio/opus") Audio.CONVERT_TO_OPUS else Audio.AS_IS

    /** Erro curto de tamanho por tipo (null = ok). */
    fun sizeError(bytes: Long, type: String): String? = when {
        type == "sticker" && bytes > MAX_STICKER_BYTES -> "figurinha maior que 1 MB (use webp 512x512)"
        bytes > MAX_BYTES -> "arquivo de ${bytes / (1024 * 1024)} MB passa do limite de 16 MB do WhatsApp"
        else -> null
    }

    /** Destinatários: `to` como lista JSON ou texto separado por vírgula/;/quebra de linha. Repetidos são removidos. */
    fun recipients(args: JsonObject): List<String> {
        val raw: List<String> = when (val t = args["to"]) {
            is JsonArray -> t.mapNotNull { it.str() }
            is JsonPrimitive -> t.contentOrNull.orEmpty().let { s ->
                if (s.trim().startsWith("[")) runCatching { (kotlinx.serialization.json.Json.parseToJsonElement(s) as JsonArray).mapNotNull { it.str() } }.getOrElse { listOf(s) }
                else s.split(',', ';', '\n')
            }
            else -> emptyList()
        }
        return raw.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    }

    /** Erro se a lista passa do limite; null = ok. */
    fun recipientsError(list: List<String>): String? =
        if (list.size > MAX_RECIPIENTS) "no máximo $MAX_RECIPIENTS destinatários por envio (recebi ${list.size}); envio em massa não é permitido." else null

    /** Resumo para a confirmação única do envio em lista. */
    fun multiSummary(slug: String, list: List<String>): String =
        "Enviar (${slug.removePrefix("whatsapp_send_").replace('_', ' ')}) pelo WhatsApp para ${list.size} destinatários: " +
            list.take(6).joinToString() + (if (list.size > 6) " e mais ${list.size - 6}" else "")
}
