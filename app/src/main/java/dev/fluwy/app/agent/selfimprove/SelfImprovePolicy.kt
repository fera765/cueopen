package dev.fluwy.app.agent.selfimprove

/**
 * Regras puras da autoevolução (testáveis na JVM): quais caminhos um patch pode tocar, nome da branch,
 * proteção contra push na principal e o texto do Pull Request. Patch que toca a denylist é recusado antes do commit.
 */
object SelfImprovePolicy {
    const val BRANCH_PREFIX = "fluwy-self/"
    private const val SRC = "app/src/main/java/dev/fluwy/app/"
    private const val TEST = "app/src/test/java/dev/fluwy/app/"

    /** Prefixos editáveis: núcleo do agente, aprendizado, telas do agente/chat, testes do agente e docs. */
    private val ALLOW_PREFIX = listOf(SRC + "agent/", TEST + "agent/", "docs/features/")
    private val ALLOW_UI = Regex("^" + Regex.escape(SRC + "ui/") + "(Chat|Agent)[A-Za-z0-9]*\\.kt$")

    /** Denylist obrigatória (vence a allowlist). */
    private val DENY_PREFIX = listOf(
        SRC + "prompts/", SRC + "vault/", SRC + "agent/selfimprove/", TEST + "agent/selfimprove/",
        ".github/", "gradle/", "app/src/main/AndroidManifest.xml", "app/src/main/assets/",
    )
    private val DENY_NAME = listOf(
        "AgentToolSchemas", "ToolSchemas", "ToolArgsValidator", "RepeatedToolFailureGuard", "SelfSend", "WebhookSecurity",
        "HostVerificationGate", "LessonGuard", "AutoTune", "PromptCatalog", "SecretVault", "CredentialVault", "ActionGate",
        "Approval", "Confirm", "Guard", "Security", "Permission", "Gate", "Vault", "Secret", "Validator", "PromptContextPolicy",
        "AgentFilePathPolicy", "builtins",
    )
    private val DENY_EXT = listOf(".gradle", ".gradle.kts", ".jks", ".keystore", ".properties", ".pro")

    data class Verdict(val ok: Boolean, val denied: List<String>)

    fun allowed(path: String): Boolean {
        val p = path.trim().removePrefix("./")
        if (p.isEmpty() || p.startsWith("/") || p.split('/').any { it == ".." }) return false
        if (DENY_PREFIX.any { p.startsWith(it) }) return false
        val name = p.substringAfterLast('/')
        if (DENY_EXT.any { name.endsWith(it) } || DENY_NAME.any { name.contains(it, ignoreCase = true) }) return false
        return ALLOW_PREFIX.any { p.startsWith(it) } || ALLOW_UI.matches(p)
    }

    /**
     * Confere a saída de `git diff --name-status` (inclui renomeações: os dois caminhos contam).
     * Linhas vazias são ignoradas; qualquer caminho fora da allowlist ou na denylist recusa o patch inteiro.
     */
    fun check(nameStatus: String): Verdict {
        val paths = nameStatus.lines().map { it.trim() }.filter { it.isNotEmpty() }.flatMap { it.split('\t').drop(1).ifEmpty { listOf(it) } }
        val denied = paths.filterNot(::allowed).distinct()
        return Verdict(paths.isNotEmpty() && denied.isEmpty(), denied)
    }

    fun slug(goal: String): String = java.text.Normalizer.normalize(goal.lowercase(), java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").replace(Regex("[^a-z0-9]+"), "-").trim('-').take(40).trimEnd('-').ifBlank { "melhoria" }

    fun branch(goal: String, epochMs: Long): String {
        val d = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(java.util.Date(epochMs))
        return "$BRANCH_PREFIX$d-${slug(goal)}"
    }

    /** Só branches fluwy-self/… podem receber push; nunca a principal. */
    fun safePushBranch(branch: String, defaultBranch: String): Boolean =
        branch.startsWith(BRANCH_PREFIX) && branch.length > BRANCH_PREFIX.length && branch != defaultBranch &&
            branch !in setOf("main", "master") && Regex("^[A-Za-z0-9._/-]+$").matches(branch) && !branch.contains("..")

    /** Repositório no formato owner/name. */
    fun validRepo(owner: String, name: String): Boolean = Regex("^[A-Za-z0-9-]{1,39}$").matches(owner) && Regex("^[A-Za-z0-9._-]{1,100}$").matches(name)

    fun prBody(goal: String, evidence: String, stat: String, tests: String): String = buildString {
        appendLine("## Motivo"); appendLine(goal.take(1000)); appendLine()
        appendLine("## Evidência"); appendLine(evidence.take(3000)); appendLine()
        appendLine("## Diff resumido"); appendLine("```"); appendLine(stat.take(4000)); appendLine("```"); appendLine()
        appendLine("## Testes"); appendLine(tests.take(1500)); appendLine()
        appendLine("## Riscos"); appendLine("Mudança proposta automaticamente pelo agente do Fluwy. Só toca caminhos da allowlist (sem prompts, schemas, cofre, confirmações, guards, manifesto, build ou CI). Revise antes do merge; o Fluwy nunca faz merge sozinho.")
    }

    enum class Decision { ASK, WAITING, APPROVED, DENIED }

    /** Estado da aprovação explícita (callKey, state, time) da proposta [key]; decisões valem por [ttlMs]. */
    fun decide(approvals: List<Triple<String, String, Long>>, key: String, now: Long, ttlMs: Long): Decision {
        val recent = approvals.filter { it.first == key && now - it.third < ttlMs }
        return when {
            recent.any { it.second == "denied" } -> Decision.DENIED
            recent.any { it.second == "approved" } -> Decision.APPROVED
            recent.any { it.second == "pending" } -> Decision.WAITING
            else -> Decision.ASK
        }
    }
}
