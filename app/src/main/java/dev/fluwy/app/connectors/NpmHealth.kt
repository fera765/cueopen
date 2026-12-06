package dev.fluwy.app.connectors

/** Reconhece o npm do Alpine corrompido nas mensagens do mini-hub. */
object NpmHealth {
    fun isBroken(message: String): Boolean {
        val m = message.lowercase()
        val insideNpm = "node_modules/npm/" in m || "npm-cli.js" in m
        return (insideNpm && ("module_not_found" in m || "cannot find module" in m)) || "npm: not found" in m || "spawn npm enoent" in m
    }

    /** Mensagem curta para o agente/usuário em vez do stack trace do npm. */
    fun explain(message: String): String =
        if (isBroken(message)) dev.fluwy.app.prompts.Prompts.render("hub.npm_broken",
            mapOf("what" to message.substringBefore(":").trim().ifBlank { "falha ao instalar" }))
        else message
}
