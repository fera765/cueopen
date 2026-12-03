package dev.fluwy.app.vault

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import java.io.File

/**
 * Resolve `{attach:"pix:…", as:"image"|"code"|"both"}` nos argumentos de uma ferramenta de envio, DENTRO do app,
 * logo antes da execução: o código vai para o campo de texto e a imagem vira data URL (API Hub) ou arquivo
 * temporário no cache privado (apagado após o envio). A IA nunca recebe chave nem código.
 */
object PixAttach {
    const val TMP_DIR = "pix_tmp"
    private val TEXT_KEYS = listOf("text", "message", "body_text", "body", "content", "caption")
    private val FILE_KEYS = listOf("file_path", "path", "attachment", "file", "image_path", "media")

    const val SEND_FILE = "whatsapp_send_file"
    const val SEND_TEXT = "whatsapp_send_text"
    private val MEDIA_KEYS = listOf("file", "file_path", "path", "type", "voice", "filename")

    data class Found(val handle: String, val mode: String, val nested: Boolean)
    data class Rewritten(val args: JsonObject, val tempFile: File?)

    /** Acha o anexo Pix no topo ou em `args` (webapi_call). */
    fun find(a: JsonObject): Found? {
        fun from(o: JsonObject, nested: Boolean): Found? {
            val h = o["attach"]?.prim()?.trim()?.takeIf { PixHandles.HANDLE.matches(it) } ?: return null
            val mode = o["as"]?.prim()?.lowercase()?.takeIf { it in setOf("image", "code", "both") } ?: "both"
            return Found(h, mode, nested)
        }
        return from(a, false) ?: nestedArgs(a)?.let { from(it, true) }
    }

    fun nestedArgs(a: JsonObject): JsonObject? = when (val x = a["args"]) {
        is JsonObject -> x
        is JsonPrimitive -> x.contentOrNull?.let { runCatching { Json.parseToJsonElement(it).jsonObject }.getOrNull() }
        else -> null
    }

    /**
     * Reescreve [a] para [tool]. [png] gera a imagem só se preciso; [tmp] grava o PNG no cache (canais que exigem arquivo).
     * No API Hub (webapi_call) a imagem vai como data URL em `file`, sem arquivo algum.
     */
    fun rewrite(tool: String, a: JsonObject, f: Found, code: String, png: () -> ByteArray, tmp: (ByteArray) -> File): Rewritten {
        val hub = tool == "webapi_call"
        val useNested = f.nested || (hub && nestedArgs(a) != null)
        val t = (if (useNested) nestedArgs(a) ?: JsonObject(emptyMap()) else a).toMutableMap()
        t.remove("attach"); t.remove("as")
        var file: File? = null
        if (f.mode != "image") {
            val k = TEXT_KEYS.firstOrNull { it in t } ?: if (f.mode == "both" && hub) "caption" else "text"
            val cur = t[k]?.prim().orEmpty()
            t[k] = JsonPrimitive(if (cur.isBlank()) code else "$cur\n\n$code")
        }
        if (f.mode != "code") {
            val bytes = png()
            if (hub) {
                t.remove("file_path"); t.remove("path")
                t["file"] = JsonPrimitive("data:image/png;base64," + java.util.Base64.getEncoder().encodeToString(bytes))
                if ("filename" !in t) t["filename"] = JsonPrimitive("pix.png")
            } else {
                file = tmp(bytes)
                t[FILE_KEYS.firstOrNull { it in t } ?: "file_path"] = JsonPrimitive(file.absolutePath)
            }
        }
        // Só o código pelo whatsapp_send_file: vira mensagem de texto (whatsapp_send_text), sem arquivo.
        val toText = hub && f.mode == "code" && a["api"]?.prim() == SEND_FILE
        if (toText) { t["text"] = t.remove("caption") ?: JsonPrimitive(code); MEDIA_KEYS.forEach { t.remove(it) } }
        val inner = JsonObject(t)
        val out = if (!useNested) inner else {
            val m = a.toMutableMap(); m.remove("attach"); m.remove("as")
            if (toText) m["api"] = JsonPrimitive(SEND_TEXT)
            m["args"] = if (a["args"] is JsonPrimitive) JsonPrimitive(inner.toString()) else inner
            JsonObject(m)
        }
        return Rewritten(out, file)
    }

    /** Grava o PNG em `cache/pix_tmp` (nunca no workspace). */
    fun writeTemp(cacheDir: File, handle: String, bytes: ByteArray): File {
        val dir = File(cacheDir, TMP_DIR).apply { mkdirs() }
        return File(dir, handle.removePrefix("pix:") + "_" + System.nanoTime() + ".png").apply { writeBytes(bytes) }
    }

    /** Limpeza na inicialização: nenhum QR sobra no aparelho. */
    fun cleanup(cacheDir: File) { runCatching { File(cacheDir, TMP_DIR).deleteRecursively() } }

    /** Mascara um código copia-e-cola que apareça em texto (ex.: tool_result). */
    fun mask(text: String, code: String, handle: String): String = if (code.length < 20) text else text.replace(code, "‹$handle›")

    private fun JsonElement.prim(): String? = (this as? JsonPrimitive)?.contentOrNull
}
