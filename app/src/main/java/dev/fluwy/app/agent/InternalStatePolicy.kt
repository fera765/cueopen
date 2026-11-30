package dev.fluwy.app.agent

/**
 * Arquivos internos do app em .fluwy/ (runs.json, compactions…) não servem para "entender o estado": o contexto
 * já traz <exploration_log>, notas e plano. Pura: devolve o caminho interno citado (ou null). .fluwy/out/ e logs
 * de comando continuam livres.
 */
object InternalStatePolicy {
    private val REF = Regex("""(?:^|[\s"'=/(])(\.fluwy/[^\s"'|;&)<>]*)""")
    private val ALLOWED = Regex("""^\.fluwy/(out(/|$)|logs?(/|$)|cmd[^/]*\.log$|commands?(/|$))""")
    val TOOLS = setOf("file_read", "file_list", "file_search", "shell")

    fun internalRef(tool: String, args: Map<String, String>): String? {
        if (tool !in TOOLS) return null
        val text = listOfNotNull(args["path"], args["file"], args["dir"], args["pattern"], args["command"], args["cmd"]).joinToString(" ")
        val refs = REF.findAll(" $text").map { it.groupValues[1].trimEnd('/', '*') }.toList() +
            (if (Regex("""(^|[\s"'/])\.fluwy/?$""").containsMatchIn(text.trim())) listOf(".fluwy") else emptyList())
        return refs.firstOrNull { !ALLOWED.containsMatchIn(it) && it != ".fluwy/out" }
    }
}
