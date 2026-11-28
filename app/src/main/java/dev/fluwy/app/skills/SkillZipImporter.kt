package dev.fluwy.app.skills

import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipInputStream

/**
 * Importa uma skill de um .zip com validação completa antes de gravar qualquer coisa:
 * SKILL.md na raiz ou numa única pasta de topo, frontmatter válido, nome livre, limites de tamanho/quantidade,
 * sem zip-slip (caminhos absolutos ou com ".."), sem links simbólicos e sem binários executáveis inesperados.
 */
object SkillZipImporter {
    const val MAX_ZIP_BYTES = 20L * 1024 * 1024
    const val MAX_TOTAL_BYTES = 30L * 1024 * 1024
    const val MAX_FILE_BYTES = 5L * 1024 * 1024
    const val MAX_FILES = 300

    private val BLOCKED_EXT = setOf("exe", "dll", "so", "dylib", "apk", "dex", "jar", "class", "bin", "elf", "msi", "bat", "cmd", "com", "scr")
    private val IGNORED = Regex("(^|/)(__MACOSX/|\\.DS_Store$|Thumbs\\.db$)")

    sealed class Result {
        data class Ok(val name: String, val files: List<String>, val warnings: List<String>) : Result()
        data class Failed(val errors: List<String>) : Result()
    }

    fun safeRelative(path: String): Boolean {
        if (path.isBlank() || path.startsWith("/") || path.startsWith("\\") || path.contains('\\') || path.contains('\u0000')) return false
        if (Regex("^[A-Za-z]:").containsMatchIn(path)) return false
        return path.split('/').none { it == ".." || it == "." }
    }

    /** Valida e instala em [root]/<nome>. [exists] diz se já há skill com esse nome (colisão). */
    fun import(zip: ByteArray, root: File, exists: (String) -> Boolean): Result {
        val v = validate(zip)
        if (v is Validated.Bad) return Result.Failed(v.errors)
        v as Validated.Good
        if (exists(v.name) || File(root, v.name).exists())
            return Result.Failed(listOf("Já existe uma skill chamada \"${v.name}\". Apague ou renomeie a atual (ou mude o 'name' no SKILL.md) e importe de novo."))
        val tmp = File(root, ".import-${System.nanoTime()}")
        return try {
            v.files.forEach { (rel, bytes) ->
                val f = File(tmp, rel)
                check(f.canonicalPath.startsWith(tmp.canonicalPath + File.separator)) { "caminho fora da pasta: $rel" }
                f.parentFile?.mkdirs(); f.writeBytes(bytes)
            }
            check(tmp.renameTo(File(root, v.name))) { "não consegui mover a pasta da skill" }
            Result.Ok(v.name, v.files.keys.sorted(), v.warnings)
        } catch (e: Exception) {
            tmp.deleteRecursively()
            Result.Failed(listOf("Falha ao gravar a skill: ${e.message}"))
        }
    }

    sealed class Validated {
        data class Good(val name: String, val files: Map<String, ByteArray>, val warnings: List<String>) : Validated()
        data class Bad(val errors: List<String>) : Validated()
    }

    fun validate(zip: ByteArray): Validated {
        val errors = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        if (zip.size > MAX_ZIP_BYTES) return Validated.Bad(listOf("O .zip tem ${zip.size / 1024 / 1024} MB; o limite é ${MAX_ZIP_BYTES / 1024 / 1024} MB."))
        val raw = LinkedHashMap<String, ByteArray>()
        var total = 0L
        try {
            ZipInputStream(ByteArrayInputStream(zip)).use { zin ->
                while (true) {
                    val e = zin.nextEntry ?: break
                    val path = e.name
                    if (IGNORED.containsMatchIn(path)) continue
                    if (!safeRelative(path.trimEnd('/'))) { errors += "Caminho perigoso no .zip: \"$path\" (absoluto ou com '..')."; continue }
                    if (isSymlink(e)) { errors += "Links simbólicos não são permitidos: \"$path\"."; continue }
                    if (e.isDirectory) continue
                    if (raw.size >= MAX_FILES) { errors += "O .zip tem mais de $MAX_FILES arquivos."; break }
                    val bytes = readLimited(zin, MAX_FILE_BYTES)
                    if (bytes == null) { errors += "\"$path\" passa de ${MAX_FILE_BYTES / 1024 / 1024} MB."; continue }
                    total += bytes.size
                    if (total > MAX_TOTAL_BYTES) { errors += "O conteúdo descompactado passa de ${MAX_TOTAL_BYTES / 1024 / 1024} MB."; break }
                    if (raw.put(path, bytes) != null) errors += "Arquivo repetido no .zip: \"$path\"."
                }
            }
        } catch (e: Exception) {
            return Validated.Bad(listOf("Não consegui ler o .zip (arquivo corrompido ou não é zip): ${e.message}"))
        }
        if (raw.isEmpty() && errors.isEmpty()) errors += "O .zip está vazio."
        if (errors.isNotEmpty()) return Validated.Bad(errors)

        // SKILL.md na raiz ou numa única pasta de topo.
        val prefix = when {
            "SKILL.md" in raw -> ""
            else -> {
                val tops = raw.keys.map { it.substringBefore('/', "") }.toSet()
                val top = tops.singleOrNull()
                if (top.isNullOrEmpty() || "$top/SKILL.md" !in raw)
                    return Validated.Bad(listOf("Não achei o SKILL.md: ele deve ficar na raiz do .zip ou dentro de uma única pasta (ex.: minha-skill/SKILL.md)."))
                "$top/"
            }
        }
        val files = raw.filterKeys { it.startsWith(prefix) }.mapKeys { it.key.removePrefix(prefix) }
        if (raw.size != files.size) errors += "Há arquivos fora da pasta da skill; deixe tudo dentro de uma só pasta."
        files.forEach { (rel, bytes) ->
            val ext = rel.substringAfterLast('.', "").lowercase()
            if (ext in BLOCKED_EXT) errors += "Tipo de arquivo não permitido: \"$rel\" (binário executável)."
            else if (isNativeBinary(bytes)) errors += "\"$rel\" é um binário executável (ELF/PE/Mach-O); só scripts e textos são aceitos."
            if (rel.split('/').any { it.startsWith(".env") || it == ".git" }) errors += "Arquivo sensível não permitido: \"$rel\"."
        }
        val parsed = SkillFrontmatter.parse(files.getValue("SKILL.md").toString(Charsets.UTF_8))
        errors += parsed.errors.map { "SKILL.md: $it" }
        if (prefix.isNotEmpty() && parsed.name.isNotEmpty() && prefix.trimEnd('/') != parsed.name)
            warnings += "A pasta do .zip (${prefix.trimEnd('/')}) difere do name (${parsed.name}); a skill será salva como ${parsed.name}."
        files.keys.filter { it.startsWith(".") || it.contains("/.") }.forEach { warnings += "Arquivo oculto incluído: $it" }
        return if (errors.isEmpty()) Validated.Good(parsed.name, files, warnings) else Validated.Bad(errors.distinct())
    }

    /** Relatório legível para a UI. */
    fun report(r: Result): String = when (r) {
        is Result.Ok -> "Skill \"${r.name}\" instalada (${r.files.size} arquivo(s))." +
            if (r.warnings.isEmpty()) "" else "\nAvisos:\n" + r.warnings.joinToString("\n") { "• $it" }
        is Result.Failed -> "Não foi possível importar a skill:\n" + r.errors.joinToString("\n") { "• $it" }
    }

    // Link simbólico: modo Unix S_IFLNK no extra field 0x756e (ASi Unix), o único que o cabeçalho local carrega.
    private fun isSymlink(e: java.util.zip.ZipEntry): Boolean {
        val extra = e.extra ?: return false
        var i = 0
        while (i + 4 <= extra.size) {
            val id = (extra[i].toInt() and 0xff) or ((extra[i + 1].toInt() and 0xff) shl 8)
            val len = (extra[i + 2].toInt() and 0xff) or ((extra[i + 3].toInt() and 0xff) shl 8)
            if (id == 0x756e && i + 10 <= extra.size) {
                val mode = (extra[i + 8].toInt() and 0xff) or ((extra[i + 9].toInt() and 0xff) shl 8)
                if (mode and 0xF000 == 0xA000) return true
            }
            i += 4 + len
        }
        return false
    }

    private fun isNativeBinary(b: ByteArray): Boolean {
        if (b.size < 4) return false
        val elf = b[0] == 0x7f.toByte() && b[1] == 'E'.code.toByte() && b[2] == 'L'.code.toByte() && b[3] == 'F'.code.toByte()
        val pe = b[0] == 'M'.code.toByte() && b[1] == 'Z'.code.toByte()
        val macho = (b[0] == 0xcf.toByte() || b[0] == 0xce.toByte()) && b[1] == 0xfa.toByte() && b[2] == 0xed.toByte() && b[3] == 0xfe.toByte()
        return elf || pe || macho
    }

    private fun readLimited(zin: ZipInputStream, max: Long): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var n: Int
        while (zin.read(buf).also { n = it } > 0) {
            out.write(buf, 0, n)
            if (out.size() > max) return null
        }
        return out.toByteArray()
    }
}
