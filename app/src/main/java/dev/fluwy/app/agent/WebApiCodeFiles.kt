package dev.fluwy.app.agent

import java.io.File

/** Escolha do arquivo de código para webapi_test/webapi_save quando o modelo não informa code nem code_file. */
object WebApiCodeFiles {
    private const val RECENT_MS = 30 * 60_000L

    /** Arquivos .js da área de trabalho alterados nos últimos 30 min (fora de pastas internas e node_modules). */
    fun recentJs(workspace: File, now: Long): List<File> = workspace.walkTopDown()
        .onEnter { d -> d == workspace || (!d.name.startsWith(".") && d.name != "node_modules") }
        .maxDepth(4)
        .filter { it.isFile && it.extension == "js" && now - it.lastModified() <= RECENT_MS }
        .toList()

    fun missingCodeError(tool: String, candidates: List<String>): String = buildString {
        append("ERRO: $tool não foi executada — faltou o código da função. Envie `code` (código curto) ou `code_file` (caminho de um .js na área de trabalho).")
        if (candidates.isNotEmpty()) append(" Arquivos .js recentes: ").append(candidates.joinToString { "\"$it\"" })
            .append(". Exemplo: chame $tool de novo com code_file=\"${candidates.first()}\" e os mesmos url_template/args.")
        else append(" Escreva o código com file_write (ex.: path=\"minha_api.js\") e chame $tool com code_file=\"minha_api.js\".")
    }
}
