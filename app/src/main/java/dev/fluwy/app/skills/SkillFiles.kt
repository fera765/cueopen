package dev.fluwy.app.skills

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Operações de arquivo dentro da pasta de uma skill (gerenciador e editor). Todo caminho é relativo à pasta e
 * validado: nada sai dela (sem `..`, absolutos ou links), e o marcador interno das nativas não aparece.
 */
object SkillFiles {
    data class Node(val path: String, val name: String, val depth: Int, val isDir: Boolean, val size: Long)

    const val MAX_EDIT_BYTES = 1_000_000L

    /** Resolve [rel] dentro de [root] ou null se for inseguro. "" = a própria pasta. */
    fun resolve(root: File, rel: String): File? {
        val clean = rel.trim().trim('/')
        if (clean.isEmpty()) return root
        if (!SkillZipImporter.safeRelative(clean)) return null
        if (clean.split('/').any { it == SkillPackage.BUILTIN_MARKER }) return null
        val f = File(root, clean)
        val base = root.canonicalFile
        val canon = runCatching { f.canonicalFile }.getOrNull() ?: return null
        return if (canon == base || canon.path.startsWith(base.path + File.separator)) f else null
    }

    /** Nome de arquivo/pasta válido (um segmento, sem barras nem caracteres de controle). */
    fun validName(name: String): Boolean {
        val n = name.trim()
        return n.isNotEmpty() && n.length <= 120 && n != "." && n != ".." && n != SkillPackage.BUILTIN_MARKER &&
            n.none { it == '/' || it == '\\' || it.code < 32 }
    }

    /** Árvore em profundidade (pastas antes de arquivos, ordem alfabética). */
    fun tree(root: File): List<Node> {
        val out = ArrayList<Node>()
        fun walk(dir: File, depth: Int) {
            val kids = dir.listFiles()?.filter { it.name != SkillPackage.BUILTIN_MARKER && !java.nio.file.Files.isSymbolicLink(it.toPath()) }.orEmpty()
                .sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() }))
            for (k in kids) {
                out += Node(k.relativeTo(root).invariantSeparatorsPath, k.name, depth, k.isDirectory, if (k.isFile) k.length() else 0)
                if (k.isDirectory) walk(k, depth + 1)
            }
        }
        walk(root, 0)
        return out
    }

    fun createFile(root: File, parent: String, name: String, content: String = ""): Result<String> = runCatching {
        require(validName(name)) { "Nome inválido." }
        val dir = resolve(root, parent)?.takeIf { it.isDirectory } ?: error("Pasta inválida.")
        val f = File(dir, name.trim())
        require(resolve(root, f.relativeTo(root).invariantSeparatorsPath) != null) { "Caminho inválido." }
        require(!f.exists()) { "Já existe um item com esse nome." }
        f.writeText(content)
        f.relativeTo(root).invariantSeparatorsPath
    }

    fun createFolder(root: File, parent: String, name: String): Result<String> = runCatching {
        require(validName(name)) { "Nome inválido." }
        val dir = resolve(root, parent)?.takeIf { it.isDirectory } ?: error("Pasta inválida.")
        val f = File(dir, name.trim())
        require(!f.exists()) { "Já existe um item com esse nome." }
        require(f.mkdirs()) { "Não consegui criar a pasta." }
        f.relativeTo(root).invariantSeparatorsPath
    }

    fun rename(root: File, path: String, newName: String): Result<String> = runCatching {
        require(validName(newName)) { "Nome inválido." }
        require(path.trim('/') != SkillPackage.SKILL_MD) { "O SKILL.md não pode ser renomeado." }
        val f = resolve(root, path)?.takeIf { it != root && it.exists() } ?: error("Item não encontrado.")
        val dest = File(f.parentFile, newName.trim())
        require(!dest.exists()) { "Já existe um item com esse nome." }
        require(f.renameTo(dest)) { "Não consegui renomear." }
        dest.relativeTo(root).invariantSeparatorsPath
    }

    fun delete(root: File, path: String): Result<Unit> = runCatching {
        require(path.trim('/') != SkillPackage.SKILL_MD) { "O SKILL.md é obrigatório e não pode ser apagado." }
        val f = resolve(root, path)?.takeIf { it != root && it.exists() } ?: error("Item não encontrado.")
        require(f.deleteRecursively()) { "Não consegui apagar." }
    }

    fun read(root: File, path: String): Result<String> = runCatching {
        val f = resolve(root, path)?.takeIf { it.isFile } ?: error("Arquivo não encontrado.")
        require(f.length() <= MAX_EDIT_BYTES) { "Arquivo grande demais para o editor (máx. 1 MB)." }
        val bytes = f.readBytes()
        require(bytes.none { it == 0.toByte() }) { "Arquivo binário: não dá para editar como texto." }
        String(bytes, Charsets.UTF_8)
    }

    fun write(root: File, path: String, text: String): Result<Unit> = runCatching {
        val f = resolve(root, path)?.takeIf { it != root && !it.isDirectory } ?: error("Caminho inválido.")
        require(text.length <= MAX_EDIT_BYTES) { "Texto grande demais (máx. 1 MB)." }
        f.parentFile?.mkdirs()
        val tmp = File(f.parentFile, ".${f.name}.tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(f)) { f.writeText(text); tmp.delete() }
    }

    /**
     * Exclusões do package_skill.py da Anthropic: `__pycache__`/`node_modules` em qualquer nível, `*.pyc`, `.DS_Store`,
     * `evals/` só na raiz da skill; mais o marcador interno das skills nativas.
     */
    fun excludedFromPackage(rel: String): Boolean {
        val parts = rel.trim('/').split('/')
        val last = parts.last()
        return parts.any { it == "__pycache__" || it == "node_modules" } || parts.first() == "evals" ||
            last == ".DS_Store" || last.endsWith(".pyc") || last == SkillPackage.BUILTIN_MARKER
    }

    /** Exporta a skill como `.skill`/.zip com a pasta `<nome>/` na raiz (mesmo formato do package_skill.py da Anthropic). */
    fun zip(pkgDir: File): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            tree(pkgDir).filter { !excludedFromPackage(it.path) }.forEach { n ->
                val entry = pkgDir.name + "/" + n.path + if (n.isDir) "/" else ""
                z.putNextEntry(ZipEntry(entry))
                if (!n.isDir) File(pkgDir, n.path).inputStream().use { it.copyTo(z) }
                z.closeEntry()
            }
        }
        return bos.toByteArray()
    }
}
