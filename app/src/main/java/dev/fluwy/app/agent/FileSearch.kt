package dev.fluwy.app.agent

import java.io.File

/** Busca de texto nos arquivos do workspace (o "grep" dos agentes): acha a linha certa sem ler arquivos inteiros. */
object FileSearch {
    const val MAX_FILE_BYTES = 5L * 1024 * 1024

    /** Padrão parece regex (alternância, classes, âncoras, curingas)? */
    fun looksLikeRegex(p: String): Boolean = Regex("""\\[dwsbDWS|.()\[\]]|\.\*|\.\+|\||^\^|\$$|\[[^\]]+\]""").containsMatchIn(p)

    /** grep BRE → regex real: `\|` vira alternância, `\(`/`\)` viram grupo. */
    fun normalizeRegex(p: String): String = p.replace("\\|", "|").replace("\\(", "(").replace("\\)", ")")

    /** Tentativas em ordem: o que o agente pediu primeiro, depois a outra leitura (literal ↔ regex). */
    fun candidates(pattern: String, regex: Boolean): List<Pair<String, Regex>> {
        val lit = "literal" to Regex(Regex.escape(pattern), RegexOption.IGNORE_CASE)
        val rx = listOf(pattern, normalizeRegex(pattern)).distinct().mapNotNull { p ->
            runCatching { "regex" to Regex(p, setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE)) }.getOrNull()
        }.filterNot { it.second.matches("") }  // "| Nome |" como regex casaria com tudo
        return if (regex) rx + lit else listOf(lit) + (if (looksLikeRegex(pattern)) rx else emptyList())
    }

    fun search(root: File, start: File, pattern: String, regex: Boolean, max: Int = 50): String {
        if (pattern.isBlank()) return "ERRO: informe pattern."
        for ((mode, rx) in candidates(pattern, regex)) {
            val out = run(root, start, rx, max) ?: continue
            val note = if ((mode == "regex") != regex) "\n[busca feita como $mode: o padrão foi interpretado ${if (mode == "regex") "como regex" else "literalmente"}.]" else ""
            return out + note
        }
        return "Nenhuma ocorrência de \"$pattern\" (tentado literal e regex). Não repita a mesma busca: confira o caminho com file_list ou leia o arquivo por partes com file_read(offset)."
    }

    private fun run(root: File, start: File, rx: Regex, max: Int): String? {
        val files = if (start.isFile) sequenceOf(start) else start.walkTopDown()
            .onEnter { d -> d == start || !(d.name.startsWith(".") && d.name != ".fluwy") && d.name != "node_modules" }
            .filter { it.isFile && it.length() in 1..MAX_FILE_BYTES && !(it.path.contains("/.fluwy/") && !it.path.contains("/.fluwy/out/")) }
        val hits = ArrayList<String>()
        var filesWithHits = 0
        var total = 0
        for (f in files) {
            if (isBinary(f)) continue
            var any = false
            f.bufferedReader().useLines { lines ->
                lines.forEachIndexed { i, line ->
                    if (rx.containsMatchIn(line)) {
                        total++; any = true
                        if (hits.size < max) hits.add("${f.relativeTo(root).path}:${i + 1}: ${line.trim().take(220)}")
                    }
                }
            }
            if (any) filesWithHits++
        }
        if (hits.isEmpty()) return null
        return hits.joinToString("\n") + if (total > hits.size) "\n[… $total ocorrências em $filesWithHits arquivo(s); mostrando $max. Refine o padrão ou o caminho.]"
            else "\n[$total ocorrência(s) em $filesWithHits arquivo(s). Leia o trecho com file_read(path, offset=linha-20, limit=60).]"
    }

    private fun isBinary(f: File): Boolean = f.inputStream().use { s ->
        val buf = ByteArray(1024); val n = s.read(buf); (0 until maxOf(n, 0)).any { buf[it] == 0.toByte() }
    }
}
