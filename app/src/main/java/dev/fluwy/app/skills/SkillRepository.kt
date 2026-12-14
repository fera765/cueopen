package dev.fluwy.app.skills

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Biblioteca de skills: uma pasta por skill em [root] (filesDir/skills/<nome>/). O estado (desativadas e nativas
 * apagadas) fica em [stateFile], fora da pasta montada no sandbox. Sem dependência de Android: testável na JVM.
 */
class SkillRepository(val root: File, private val stateFile: File) {
    @Serializable
    data class State(val disabled: Set<String> = emptySet(), val removedBuiltins: Set<String> = emptySet(), val seededVersion: String = "")

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val _skills = MutableStateFlow<List<SkillPackage>>(emptyList())
    val skills: StateFlow<List<SkillPackage>> = _skills.asStateFlow()

    init { root.mkdirs(); refresh() }

    @Synchronized
    fun state(): State = runCatching { json.decodeFromString(State.serializer(), stateFile.readText()) }.getOrDefault(State())

    @Synchronized
    private fun saveState(s: State) { stateFile.parentFile?.mkdirs(); stateFile.writeText(json.encodeToString(State.serializer(), s)) }

    @Synchronized
    fun refresh() {
        val st = state()
        _skills.value = (root.listFiles()?.toList().orEmpty())
            .filter { it.isDirectory && !it.name.startsWith(".") }
            .mapNotNull { d -> SkillPackage.read(d, File(d, SkillPackage.BUILTIN_MARKER).isFile, d.name !in st.disabled) }
            .sortedBy { it.name }
    }

    fun enabled(): List<SkillPackage> = skills.value.filter { it.enabled && it.valid }

    fun find(name: String): SkillPackage? {
        val n = name.trim().removePrefix("@").removePrefix("${SkillPackage.GUEST_ROOT}/").trimEnd('/').lowercase()
        return skills.value.firstOrNull { it.name == n }
            ?: skills.value.firstOrNull { it.name == n.replace(Regex("[\\s_]+"), "-") }
    }

    @Synchronized
    fun setEnabled(name: String, on: Boolean) {
        val st = state()
        saveState(st.copy(disabled = if (on) st.disabled - name else st.disabled + name))
        refresh()
    }

    /** Apaga a skill. Nativa apagada não volta nas próximas atualizações. */
    @Synchronized
    fun delete(name: String): Boolean {
        val sk = find(name) ?: return false
        sk.dir.deleteRecursively()
        val st = state()
        saveState(st.copy(disabled = st.disabled - sk.name, removedBuiltins = if (sk.builtIn) st.removedBuiltins + sk.name else st.removedBuiltins))
        refresh()
        return true
    }

    /** Copia/atualiza as nativas quando a versão embarcada muda. */
    @Synchronized
    fun seedBuiltins(seeder: BuiltinSkillSeeder): BuiltinSkillSeeder.Report? {
        val st = state()
        val version = seeder.indexVersion() ?: return null
        if (version == st.seededVersion && skills.value.isNotEmpty()) return null
        val r = seeder.seed(st.removedBuiltins)
        saveState(state().copy(seededVersion = version))
        refresh()
        return r
    }

    @Synchronized
    fun importZip(bytes: ByteArray): SkillZipImporter.Result =
        SkillZipImporter.import(bytes, root) { n -> find(n) != null }.also { refresh() }

    /** Cria uma skill nova a partir do SKILL.md escrito no editor (ver [SkillDraft]). */
    @Synchronized
    fun createFromEditor(skillMd: String): SkillDraft.Result =
        SkillDraft.create(root, skillMd) { n -> find(n) != null }.also { refresh() }

    /**
     * Instala uma skill gerada pelo skill-creator. Nome repetido ganha sufixo (-2, -3…) e o frontmatter é ajustado.
     * [enabled] = false guarda como rascunho desativado. Devolve o nome final, ou null se a pasta não pôde ser gravada.
     */
    @Synchronized fun installGenerated(files: Map<String, String>, enabled: Boolean, sessionId: String? = null): String? {
        val md = files["SKILL.md"] ?: return null
        val base = SkillFrontmatter.parse(md).name.takeIf { SkillFrontmatter.isValidName(it) } ?: return null
        val name = uniqueName(base)
        val renamed = if (name == base) md else md.replaceFirst(Regex("(?m)^name:[ \\t]*.*$"), "name: $name")
        val fixed = if (sessionId.isNullOrBlank()) renamed else withSessionKey(renamed, sessionId)
        val tmp = File(root, ".gen-${System.nanoTime()}")
        try {
            tmp.mkdirs()
            (files + ("SKILL.md" to fixed)).forEach { (p, c) ->
                val f = File(tmp, p)
                if (!f.canonicalPath.startsWith(tmp.canonicalPath + File.separator)) return null
                f.parentFile?.mkdirs(); f.writeText(c)
            }
            if (!tmp.renameTo(File(root, name))) return null
        } finally { if (tmp.exists()) tmp.deleteRecursively() }
        val st = state()
        saveState(st.copy(disabled = if (enabled) st.disabled - name else st.disabled + name))
        refresh()
        return name
    }

    /** Arquivos de texto editáveis da skill (caminho relativo → conteúdo); ignora ocultos e arquivos acima de [maxBytes]. */
    fun readFiles(name: String, maxBytes: Long = 200_000): Map<String, String>? {
        val sk = find(name) ?: return null
        return sk.dir.walkTopDown().filter { f -> f.isFile && f.length() <= maxBytes && f.relativeTo(sk.dir).invariantSeparatorsPath.split('/').none { it.startsWith(".") } }
            .associate { it.relativeTo(sk.dir).invariantSeparatorsPath to it.readText() }
    }

    /**
     * Substitui arquivos de uma skill instalada (skill-editor): grava [files] e apaga [removed]; o resto (ocultos como
     * o marcador de nativa, arquivos grandes) fica como está. Cópia de segurança: se algo
     * falhar no meio, a versão anterior volta inteira.
     */
    @Synchronized
    fun replaceFiles(name: String, files: Map<String, String>, removed: Set<String> = emptySet()): Boolean {
        val sk = find(name) ?: return false
        val bak = File(root, ".bak-${System.nanoTime()}")
        return try {
            sk.dir.copyRecursively(bak, overwrite = true)
            removed.forEach { p -> File(sk.dir, p).takeIf { it.canonicalPath.startsWith(sk.dir.canonicalPath + File.separator) }?.delete() }
            files.forEach { (p, c) ->
                val f = File(sk.dir, p)
                require(f.canonicalPath.startsWith(sk.dir.canonicalPath + File.separator)) { "caminho fora da skill: $p" }
                f.parentFile?.mkdirs(); f.writeText(c)
            }
            true
        } catch (t: Throwable) {
            sk.dir.deleteRecursively(); bak.copyRecursively(sk.dir, overwrite = true)
            false
        } finally { bak.deleteRecursively(); refresh() }
    }

    /** Skills "de sessão" cujo sessionId pertence a [sessionIds] (chat atual + filhos do exército). */
    fun sessionSkills(sessionIds: Set<String>): List<SkillPackage> =
        skills.value.filter { it.sessionScoped && it.sessionId in sessionIds }

    /** Promove uma skill de sessão a skill do app: remove a chave `session` do frontmatter do SKILL.md. */
    @Synchronized
    fun promote(name: String) {
        val sk = find(name) ?: return
        val md = sk.skillMd.takeIf { it.isFile } ?: return
        md.writeText(withoutSessionKey(md.readText()))
        refresh()
    }

    /** Apaga as skills de sessão desses chats que NÃO foram promovidas (as promovidas já não têm a marca `session`). */
    @Synchronized
    fun deleteSessionSkills(sessionIds: Set<String>) {
        sessionSkills(sessionIds).map { it.name }.forEach { delete(it) }
    }

    /** Garante a linha `session: <id>` no frontmatter YAML do SKILL.md (insere ou substitui). */
    private fun withSessionKey(md: String, sessionId: String): String {
        val cleaned = withoutSessionKey(md)
        val fm = Regex("^\\uFEFF?---[ \\t]*\\r?\\n").find(cleaned)
            ?: return "---\nsession: $sessionId\n---\n\n" + cleaned.trimStart()
        return cleaned.replaceFirst(fm.value, fm.value + "session: $sessionId\n")
    }

    /** Remove a linha `session: ...` do frontmatter (promoção). */
    private fun withoutSessionKey(md: String): String =
        md.replaceFirst(Regex("(?m)^session:[ \\t]*.*\\r?\\n"), "")

    fun uniqueName(base: String): String {
        fun taken(n: String) = find(n) != null || File(root, n).exists()
        if (!taken(base)) return base
        var i = 2
        while (true) {
            val suffix = "-$i"
            val n = base.take(SkillFrontmatter.NAME_MAX - suffix.length).trimEnd('-') + suffix
            if (!taken(n)) return n
            i++
        }
    }
}
