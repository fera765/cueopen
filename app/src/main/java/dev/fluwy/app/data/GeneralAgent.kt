package dev.fluwy.app.data

/**
 * Agente geral único: o app tem um só agente (registro fixo [ID] em AppState.agents) e as especialidades
 * vêm de skills. Nas seções, o "membro" é o agente geral operando com uma skill carregada; o id virtual do
 * membro é `skill:<nome>` (não fica salvo em AppState.agents).
 */
object GeneralAgent {
    const val ID = "geral"
    const val SKILL_PREFIX = "skill:"

    fun default() = AgentProfile(id = ID, name = "Fluwy", face = "wink", useBrowser = true, useTerminal = true)

    fun memberId(skill: String) = SKILL_PREFIX + skill.trim()
    fun skillOf(id: String?): String? = id?.takeIf { it.startsWith(SKILL_PREFIX) }?.removePrefix(SKILL_PREFIX)?.ifBlank { null }

    /** Registro do agente geral no estado (cria um padrão se faltar). */
    fun of(state: AppState): AgentProfile = state.agents.firstOrNull { it.id == ID } ?: default()

    /**
     * Membro virtual de seção: cópia do agente geral com nome = skill. As instruções da skill entram no prompt
     * (ver AgentPrompts), não aqui; a autonomia/heartbeat continua só no registro geral.
     */
    fun virtualMember(general: AgentProfile, skill: String, avatar: dev.fluwy.app.agent.SkillAvatar.Avatar? = null): AgentProfile {
        val av = avatar ?: dev.fluwy.app.agent.SkillAvatar.preferred(skill)
        return general.copy(id = memberId(skill), name = skill, autonomous = false, homeSessionId = null, mission = "",
            face = av.face, color = av.color)
    }

    /** Avatar do membro: o definido numa seção (memberAvatars) ou o padrão coerente com a skill. */
    fun memberAvatar(state: AppState, skill: String): dev.fluwy.app.agent.SkillAvatar.Avatar =
        state.sections.firstNotNullOfOrNull { s -> dev.fluwy.app.agent.SkillAvatar.decode(s.memberAvatars[skill]) }
            ?: dev.fluwy.app.agent.SkillAvatar.preferred(skill)

    /** Resolve qualquer id de agente: membro virtual, o registro geral, ou o geral como padrão (chat comum). */
    fun resolve(state: AppState, id: String?): AgentProfile {
        val general = of(state)
        skillOf(id)?.let { return virtualMember(general, it, memberAvatar(state, it)) }
        return general
    }

    /**
     * Migração única (marcador Settings.generalAgentMigrated): apaga agentes criados pelo usuário e seções antigas
     * (com os chats delas), e limpa referências. Chats comuns e chats-base de agentes ficam, sem agente (= geral).
     * Depois do marcador, só garante que o registro geral existe e que não há outros agentes.
     */
    fun migrate(state: AppState): AppState {
        val general = state.agents.firstOrNull { it.id == ID } ?: default()
        if (state.settings.generalAgentMigrated) {
            return if (state.agents.size == 1 && state.agents[0].id == ID) state
            else state.copy(agents = listOf(general))
        }
        val oldAgentIds = state.agents.map { it.id }.filter { it != ID }.toSet()
        val sectionChats = state.sections.map { it.sessionId }.toSet()
        fun ref(id: String?) = if (id == null || id in oldAgentIds || skillOf(id) != null) null else id
        return state.copy(
            agents = listOf(general.copy(homeSessionId = general.homeSessionId?.takeIf { h -> state.sessions.any { it.id == h } })),
            sections = emptyList(),
            sessions = state.sessions
                .filterNot { it.sectionId != null || it.id in sectionChats }
                .map { if (it.agentId != null) it.copy(agentId = null) else it },
            scheduled = state.scheduled.map { if (it.agentId != null) it.copy(agentId = ref(it.agentId)) else it },
            memories = state.memories.map { if (it.agentId != null) it.copy(agentId = ref(it.agentId)) else it },
            browserLogins = state.browserLogins.map { l -> l.copy(allowedAgentIds = l.allowedAgentIds.filterNot { it in oldAgentIds }) },
            userScripts = state.userScripts.map { u -> u.copy(agentIds = u.agentIds.filterNot { it in oldAgentIds }) },
            settings = state.settings.copy(generalAgentMigrated = true),
        )
    }
}
