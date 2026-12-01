package dev.fluwy.app.agent.memfiles

/** Despacho dos comandos da ferramenta `memory` (view/create/str_replace/insert/delete/rename). */
object MemoryFilesTool {
    fun run(mf: MemoryFiles, command: String, path: String, fileText: String = "", oldStr: String = "", newStr: String = "",
            insertLine: Int? = null, insertText: String = "", newPath: String = "", viewRange: List<Int>? = null): String = when (command.trim()) {
        "view" -> mf.view(path.ifBlank { MemoryFiles.PREFIX }, viewRange?.getOrNull(0), viewRange?.getOrNull(1)?.takeIf { it > 0 })
        "create" -> mf.create(path, fileText)
        "str_replace" -> mf.strReplace(path, oldStr, newStr)
        "insert" -> mf.insert(path, insertLine ?: Int.MAX_VALUE, insertText)
        "delete" -> mf.delete(path)
        "rename" -> mf.rename(path, newPath)
        else -> "ERRO: command deve ser view, create, str_replace, insert, delete ou rename."
    }
}
