package dev.fluwy.app.agent

/**
 * file_list numa pasta que não existe (diag: agente procurando downloads/ que nunca foi criada): pastas de saída
 * conhecidas são criadas vazias; as demais devolvem a listagem real do workspace (não um erro que gera novas tentativas). Puro.
 */
object FileListMissingDir {
    private val KNOWN = setOf("downloads", "download", "webapi_files", "output", "outputs", "uploads", "exports", "tmp", "files", "arquivos", "imagens", "images")

    /** Cria a pasta quando é uma pasta de saída conhecida, dentro do workspace e com no máximo 2 níveis. */
    fun shouldCreate(path: String): Boolean {
        val parts = path.trim().removePrefix("/root/workspace").trim('/').split('/').filter { it.isNotBlank() }
        if (parts.isEmpty() || parts.size > 2 || parts.any { it == ".." || it.startsWith(".") }) return false
        return parts.first().lowercase() in KNOWN
    }
}
