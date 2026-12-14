package dev.fluwy.app.agent

import dev.fluwy.app.data.GeneralAgent
import dev.fluwy.app.data.Session

/**
 * Isolamento do exército de skills: cada especialista roda em contexto próprio e enxerga SOMENTE a sua skill.
 * Vale para agentes do build_team ([Session.specialistSkill] / [Session.squadParentId]) e membros de seção
 * (agentId `skill:<nome>`). Puro (testável na JVM).
 */
object SpecialistScope {
    fun skillOf(s: Session): String? = s.specialistSkill?.ifBlank { null } ?: GeneralAgent.skillOf(s.agentId)

    fun isSpecialist(s: Session): Boolean = s.squadParentId != null || skillOf(s) != null

    /** Skills visíveis no `<available_skills>` deste contexto: todas (chat comum), só a dele, ou nenhuma. */
    fun <T> visible(s: Session, all: List<T>, name: (T) -> String): List<T> {
        if (!isSpecialist(s)) return all
        val mine = skillOf(s) ?: return emptyList()
        return all.filter { name(it) == mine }
    }

    /** skill_load: o especialista só carrega a própria skill. */
    fun canLoad(s: Session, requested: String): Boolean = !isSpecialist(s) || requested.trim() == skillOf(s)

    /** Limites do exército: concorrência (1..8) e skills novas por exército (1..40), a partir das configurações. */
    fun concurrency(setting: Int, requested: Int? = null): Int = (requested ?: setting).coerceIn(1, 8)
    fun maxNewSkills(setting: Int): Int = setting.coerceIn(1, 40)

    // ------------------------------------------------------------------
    // Toolset reduzido do especialista/worker (isolamento de verdade):
    // fora do escopo, a ferramenta NEM APARECE no catálogo do worker —
    // não é só bloqueio na execução. O pai/usuário pode conceder ampliação
    // explícita e auditável (ExpansionRequest + aprovação humana); o modelo
    // pedir, sozinho, nunca amplia.
    // ------------------------------------------------------------------

    /** Grupos que um especialista nunca recebe, nem por concessão: gerar agentes, auto-modificar-se, criar skills. */
    val NEVER_GROUPS: Set<String> = setOf("agents", "build", "self", "skills", "connector_builder", "app")

    /** Ferramentas de controle sempre presentes para o worker reportar e encerrar. */
    val CONTROL_TOOLS: Set<String> = setOf("finish", "ask_user", "update_plan", "complete_step", "skill_load", "section_done", "team_peer_message", "request_tools")

    /** Grupos padrão de um especialista sem declaração própria: trabalho de leitura/produção, sem dinheiro/aparelho/agenda. */
    val DEFAULT_GROUPS: Set<String> = setOf("core", "files_extra", "plan", "memory", "browser", "web_extra", "ui", "pages")

    /** Categoria da skill (metadata.categoria) → grupos extras além do padrão. Conservador de propósito. */
    fun categoryGroups(category: String?): Set<String> {
        val c = category?.lowercase().orEmpty()
        return when {
            "finan" in c -> setOf("cofre") // cobrança Pix/QR; carteira continua fora (só por concessão humana)
            "vendas" in c || "clientes" in c -> setOf("connectors", "channels")
            "conte" in c || "marketing" in c -> setOf("channels")
            "pesquisa" in c -> setOf("web_dev")
            "produto" in c || "engenharia" in c -> setOf("web_dev")
            else -> emptySet()
        }
    }

    /**
     * Escopo de ferramentas de um especialista: grupos visíveis + ferramentas avulsas concedidas.
     * [allows] decide presença no catálogo; ferramenta de grupo negado nunca entra.
     */
    data class ToolScope(
        val groups: Set<String>,
        val extraTools: Set<String> = emptySet(),
        /** Quando a skill declarou `allowed-tools`: só estas (+ núcleo/controle/concessões), mesmo que o grupo seja maior. */
        val restrictedTools: Set<String>? = null,
    ) {
        fun allows(tool: String): Boolean {
            if (tool in CONTROL_TOOLS) return true
            val g = ToolContextPlanner.groupOf(tool)
            if (g != null && g in NEVER_GROUPS) return false
            if (tool in extraTools) return true
            if (restrictedTools != null) return tool in restrictedTools || g == "core"
            // Dinâmicas (mcp_/uic_) só com concessão avulsa explícita do pai/usuário.
            if (g == null) return false
            return g in groups
        }

        fun filter(catalog: List<String>): List<String> = catalog.filter { allows(it) }
    }

    /** Pedido de ampliação feito pelo worker: registrado para o pai/usuário decidir; não concede nada por si. */
    data class ExpansionRequest(val group: String? = null, val tool: String? = null, val reason: String = "")

    /**
     * Escopo do especialista desta sessão, ou null no chat comum (sem restrição).
     * - Skill que declara `allowed-tools` (frontmatter): o escopo é a interseção declarada + núcleo + controle.
     *   Skill gerada não pode declarar (SpecialistSkillSpec proíbe): ela não concede permissão a si mesma.
     * - Sem declaração: grupos padrão + grupos da categoria da skill.
     * - [grantedGroups]/[grantedTools]: concessões já aprovadas pelo pai/usuário (auditáveis no chamador).
     */
    fun toolScope(
        s: Session,
        skillAllowedTools: List<String> = emptyList(),
        skillCategory: String? = null,
        grantedGroups: Set<String> = emptySet(),
        grantedTools: Set<String> = emptySet(),
    ): ToolScope? {
        if (!isSpecialist(s)) return null
        val grants = grantedGroups - NEVER_GROUPS
        if (skillAllowedTools.isNotEmpty()) {
            val declared = skillAllowedTools.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
            // Grupos derivados servem de pré-filtro do planner; quem manda na presença é restrictedTools.
            val groups = declared.mapNotNull { ToolContextPlanner.groupOf(it) }.toSet() + "core" + grants
            return ToolScope(groups - NEVER_GROUPS, grantedTools, restrictedTools = declared)
        }
        return ToolScope((DEFAULT_GROUPS + categoryGroups(skillCategory) + grants) - NEVER_GROUPS, grantedTools)
    }

    /** Grupos para o planner (Input.allowedGroups): null = chat comum, sem recorte de especialista. */
    fun allowedGroups(
        s: Session,
        skillAllowedTools: List<String> = emptyList(),
        skillCategory: String? = null,
        grantedGroups: Set<String> = emptySet(),
    ): Set<String>? = toolScope(s, skillAllowedTools, skillCategory, grantedGroups)?.groups

    /** Catálogo visível ao worker: o que não está no escopo não aparece (nem para tools_search). */
    fun visibleTools(s: Session, catalog: List<String>, scope: ToolScope?): List<String> =
        if (scope == null || !isSpecialist(s)) catalog else scope.filter(catalog)

    /**
     * Aplica uma concessão SOMENTE com aprovação humana registrada. Pedido do modelo, sem aprovação,
     * devolve o escopo intacto; grupo negado nunca é concedido.
     */
    fun grant(scope: ToolScope, request: ExpansionRequest, humanApproved: Boolean): ToolScope {
        if (!humanApproved) return scope
        val g = request.group?.trim()?.lowercase()?.takeIf { it.isNotEmpty() && it !in NEVER_GROUPS && it in ToolContextPlanner.GROUPS }
        val t = request.tool?.trim()?.takeIf { it.isNotEmpty() }
        if (g == null && t == null) return scope
        return scope.copy(
            groups = if (g != null) scope.groups + g else scope.groups,
            // Grupo concedido entra ferramenta a ferramenta: vale também no escopo restrito declarado.
            extraTools = scope.extraTools + (if (g != null) ToolContextPlanner.GROUPS[g].orEmpty() else emptySet()) + listOfNotNull(t),
        )
    }

    /** Arquivos mostrados no cartão "Skill carregada": SKILL.md, conhecimento/, assets/, scripts/ e o resto, nessa ordem. */
    fun orderedFiles(files: List<String>): List<String> {
        fun rank(p: String) = when {
            p == "SKILL.md" -> 0
            p.startsWith("conhecimento/") -> 1
            p.startsWith("assets/") -> 2
            p.startsWith("scripts/") -> 3
            else -> 4
        }
        return files.filterNot { it.startsWith("evals/") }.sortedWith(compareBy<String>({ rank(it) }, { it }))
    }
}
