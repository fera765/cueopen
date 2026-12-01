package dev.fluwy.app.agent.memfiles

import java.io.File

/**
 * Memória em arquivos por tópico, no formato da "memory tool" da Anthropic: diretório virtual `/memories` com os
 * comandos view, create, str_replace, insert, delete e rename. Guarda aprendizados duráveis (preferências, decisões,
 * lições) entre conversas. Seguro: só dentro de `/memories`, só .md/.txt, limites de tamanho e nada sensível.
 */
class MemoryFiles(val root: File) {
    companion object {
        const val PREFIX = "/memories"
        const val MAX_FILE = 8_000
        const val MAX_TOTAL = 200_000
        const val MAX_FILES = 200
        private val NAME = Regex("[\\p{L}\\p{N} ._-]+")
    }

    init { root.mkdirs() }

    /** `/memories/a/b.md` → arquivo; null se inválido. */
    fun resolve(path: String): File? {
        val p = path.trim().replace('\\', '/').trimEnd('/')
        if (p != PREFIX && !p.startsWith("$PREFIX/")) return null
        val rel = p.removePrefix(PREFIX).trimStart('/')
        if (rel.isEmpty()) return root
        val parts = rel.split('/')
        if (parts.any { it.isBlank() || it == "." || it == ".." || !NAME.matches(it) }) return null
        val f = File(root, rel).canonicalFile
        return f.takeIf { it.path.startsWith(root.canonicalPath) }
    }

    private fun isText(f: File) = f.name.endsWith(".md") || f.name.endsWith(".txt")
    fun virtual(f: File): String = PREFIX + "/" + f.relativeTo(root).path.replace('\\', '/')

    fun files(): List<File> = root.walkTopDown().filter { it.isFile && isText(it) }.sortedBy { it.path }.toList()

    fun view(path: String, from: Int? = null, to: Int? = null): String {
        val f = resolve(path) ?: return err(path)
        if (f.isDirectory) {
            val list = files().filter { it.path.startsWith(f.path) }
            return if (list.isEmpty()) "Diretório ${if (f == root) PREFIX else virtual(f)} vazio." else
                "Arquivos em ${if (f == root) PREFIX else virtual(f)}:\n" + list.joinToString("\n") { "- ${virtual(it)} (${it.length()} B) — ${firstLine(it)}" }
        }
        if (!f.isFile) return "ERRO: ${path} não existe. Use view /memories para listar."
        val lines = f.readLines()
        val a = (from ?: 1).coerceAtLeast(1); val b = (to ?: lines.size).coerceAtMost(lines.size)
        return (a..b).joinToString("\n") { "%4d\t%s".format(it, lines[it - 1]) }.ifBlank { "(arquivo vazio)" }
    }

    fun create(path: String, text: String): String {
        val f = resolve(path) ?: return err(path)
        if (!isText(f)) return "ERRO: use arquivos .md ou .txt (ex.: /memories/preferencias.md)."
        check(text, f)?.let { return it }
        if (!f.exists() && files().size >= MAX_FILES) return "ERRO: limite de $MAX_FILES arquivos; junte tópicos ou apague os obsoletos."
        f.parentFile?.mkdirs(); f.writeText(text.trimEnd() + "\n")
        return "Arquivo ${virtual(f)} gravado (${f.length()} B)."
    }

    fun strReplace(path: String, old: String, new: String): String {
        val f = resolve(path)?.takeIf { it.isFile } ?: return "ERRO: ${path} não existe."
        val t = f.readText()
        val n = if (old.isEmpty()) 0 else t.windowed(old.length, 1).count { it == old }
        if (n == 0) return "ERRO: texto não encontrado em $path (confira com view)."
        if (n > 1) return "ERRO: o texto aparece $n vezes; inclua mais contexto para ser único."
        val out = t.replace(old, new)
        check(out, f)?.let { return it }
        f.writeText(out); return "Trecho substituído em ${virtual(f)}."
    }

    fun insert(path: String, line: Int, text: String): String {
        val f = resolve(path)?.takeIf { it.isFile } ?: return "ERRO: ${path} não existe (use create)."
        val lines = f.readLines().toMutableList()
        val at = line.coerceIn(0, lines.size)
        lines.addAll(at, text.trimEnd('\n').lines())
        val out = lines.joinToString("\n") + "\n"
        check(out, f)?.let { return it }
        f.writeText(out); return "Inserido na linha $at de ${virtual(f)}."
    }

    fun delete(path: String): String {
        val f = resolve(path) ?: return err(path)
        if (f == root) return "ERRO: não é possível apagar /memories inteiro."
        if (!f.exists()) return "ERRO: ${path} não existe."
        f.deleteRecursively(); return "Apagado: $path."
    }

    fun rename(from: String, to: String): String {
        val a = resolve(from)?.takeIf { it.exists() } ?: return "ERRO: ${from} não existe."
        val b = resolve(to) ?: return err(to)
        if (b.exists()) return "ERRO: ${to} já existe."
        if (a.isFile && !isText(b)) return "ERRO: destino precisa ser .md ou .txt."
        b.parentFile?.mkdirs()
        return if (a.renameTo(b)) "Renomeado: $from → $to." else "ERRO: não foi possível renomear."
    }

    /** Índice compacto (caminho + 1ª linha) para o prompt: o agente sabe o que existe sem ler tudo. */
    fun index(max: Int = 30): String = files().take(max).joinToString("\n") { "- ${virtual(it)} — ${firstLine(it)}" }

    private fun firstLine(f: File): String {
        val lines = f.readLines()
        var i = 0
        if (lines.firstOrNull()?.trim() == "---") { i = 1; while (i < lines.size && lines[i].trim() != "---") i++; i++ }
        return lines.drop(i).firstOrNull { it.isNotBlank() }?.trim()?.removePrefix("#")?.trim().orEmpty().take(80)
    }

    private fun check(text: String, f: File): String? {
        SensitiveText.blockReason(text)?.let { return "RECUSADO: o texto parece conter $it. A memória não guarda dados sensíveis; reescreva sem eles." }
        if (text.length > MAX_FILE) return "ERRO: arquivo passaria de $MAX_FILE caracteres; resuma ou divida por tópico."
        val total = files().filter { it != f }.sumOf { it.length() } + text.length
        if (total > MAX_TOTAL) return "ERRO: memória cheia (${MAX_TOTAL / 1000} KB). Apague ou condense arquivos antigos."
        return null
    }

    private fun err(path: String) = "ERRO: caminho inválido \"${path.take(120)}\". Use caminhos dentro de /memories (ex.: /memories/preferencias.md)."
}
