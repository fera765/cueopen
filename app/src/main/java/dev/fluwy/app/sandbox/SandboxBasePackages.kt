package dev.fluwy.app.sandbox

/** Lista de pacotes do Linux do app, só nomes válidos do apk (nada de opções ou comandos). */
object SandboxBasePackages {
    private val valid = Regex("^[a-z0-9][a-z0-9+._-]*$")
    fun parse(packages: String): List<String> = packages.trim().split(Regex("\\s+")).filter { valid.matches(it) }.distinct()
}
