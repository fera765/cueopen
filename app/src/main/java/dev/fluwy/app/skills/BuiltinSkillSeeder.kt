package dev.fluwy.app.skills

import java.io.File
import java.security.MessageDigest

/**
 * Copia as skills nativas (assets/skills/<nome>/) para a pasta de skills do app.
 *
 * Embarcado: `assets/skills/index.txt` lista uma linha por arquivo (`<nome>/<caminho>`); a primeira linha é
 * `version=<n>`. Cada skill copiada ganha o marcador [SkillPackage.BUILTIN_MARKER] com o hash do conteúdo embarcado.
 * Numa versão nova, a skill só é sobrescrita se o usuário não a editou (hash atual da pasta = hash do marcador).
 * Skills nativas que o usuário apagou não voltam (lista `removed` do estado).
 */
class BuiltinSkillSeeder(private val root: File, private val assets: Assets) {
    interface Assets {
        fun read(path: String): ByteArray?
    }

    data class Report(val installed: List<String>, val updated: List<String>, val keptEdited: List<String>)

    fun indexVersion(): String? = index()?.first

    /** Instala/atualiza. [removed] = nativas apagadas pelo usuário. */
    fun seed(removed: Set<String>): Report {
        val (_, entries) = index() ?: return Report(emptyList(), emptyList(), emptyList())
        val bySkill = entries.groupBy({ it.substringBefore('/') }, { it.substringAfter('/') })
        val installed = mutableListOf<String>(); val updated = mutableListOf<String>(); val kept = mutableListOf<String>()
        for ((name, files) in bySkill) {
            if (!SkillFrontmatter.isValidName(name) || name in removed) continue
            val content = files.associateWith { f -> assets.read("skills/$name/$f") ?: ByteArray(0) }
            val newHash = hash(content)
            val dir = File(root, name)
            val marker = File(dir, SkillPackage.BUILTIN_MARKER)
            when {
                !dir.exists() -> { write(dir, content, newHash); installed += name }
                !marker.isFile -> kept += name // pasta do usuário com o mesmo nome: nunca sobrescreve
                marker.readText().trim() == newHash -> Unit
                hash(currentFiles(dir)) == marker.readText().trim() -> { dir.deleteRecursively(); write(dir, content, newHash); updated += name }
                else -> kept += name
            }
        }
        return Report(installed, updated, kept)
    }

    private fun index(): Pair<String, List<String>>? {
        val text = assets.read("skills/index.txt")?.toString(Charsets.UTF_8) ?: return null
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val version = lines.firstOrNull { it.startsWith("version=") }?.substringAfter('=') ?: return null
        val files = lines.filterNot { it.startsWith("version=") }
            .filter { SkillZipImporter.safeRelative(it) && it.contains('/') }
        return version to files
    }

    private fun write(dir: File, content: Map<String, ByteArray>, h: String) {
        content.forEach { (rel, bytes) -> File(dir, rel).apply { parentFile?.mkdirs(); writeBytes(bytes) } }
        File(dir, SkillPackage.BUILTIN_MARKER).writeText(h)
    }

    private fun currentFiles(dir: File): Map<String, ByteArray> = dir.walkTopDown()
        .filter { it.isFile && it.name != SkillPackage.BUILTIN_MARKER }
        .associate { it.relativeTo(dir).invariantSeparatorsPath to it.readBytes() }

    companion object {
        fun hash(files: Map<String, ByteArray>): String {
            val md = MessageDigest.getInstance("SHA-256")
            files.toSortedMap().forEach { (k, v) -> md.update(k.toByteArray()); md.update(0); md.update(v); md.update(0) }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
