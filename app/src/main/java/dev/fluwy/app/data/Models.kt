package dev.fluwy.app.data

import dev.fluwy.app.uiconnector.custom.ConnectorValidationAttestation
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.UUID

fun newId(): String = UUID.randomUUID().toString().take(12)
fun now(): Long = System.currentTimeMillis()

@Serializable
enum class SessionStatus { IDLE, RUNNING, WAITING_USER, DONE, ERROR, STOPPED, SLEEPING }

@Serializable
enum class StepStatus { RUNNING, OK, ERROR }

/** Um card de resultado (produto, notícia, site…). Campos vazios simplesmente não aparecem. */
@Serializable
data class CardEntry(
    val title: String,
    val subtitle: String = "",
    val image: String = "",
    val price: String = "",
    val oldPrice: String = "",
    val source: String = "",
    val rating: String = "",
    val badge: String = "",
    val url: String = "",
    val date: String = "",
    val ref: String = "",
)

/** Um item da linha do tempo de uma tarefa (mensagem, passo de ferramenta, plano...). */
@Serializable
sealed class ChatItem {
    abstract val id: String
    abstract val time: Long

    @Serializable
    data class User(
        override val id: String = newId(),
        override val time: Long = now(),
        val text: String,
        val attachments: List<String> = emptyList(),
        /** Texto da resposta do agente citada ao responder; null em mensagens antigas/sem citação. */
        val replyTo: String? = null,
    ) : ChatItem()

    @Serializable
    data class Assistant(
        override val id: String = newId(),
        override val time: Long = now(),
        val text: String,
        val final: Boolean = false,
    ) : ChatItem()

    @Serializable
    data class Step(
        override val id: String = newId(),
        override val time: Long = now(),
        val tool: String,
        val title: String,
        val args: String,
        val result: String = "",
        val status: StepStatus = StepStatus.RUNNING,
    ) : ChatItem()

    @Serializable
    data class Plan(
        override val id: String = newId(),
        override val time: Long = now(),
        val goal: String,
        val phases: List<PlanPhase>,
    ) : ChatItem()

    /**
     * Resultados visuais estruturados (produtos, notícias, sites, buscas, serviços) vindos da ferramenta show_cards.
     * Renderizados pelo app a partir destes campos — nunca de HTML arbitrário. [selected] = índice escolhido (-1 = nenhum).
     */
    @Serializable
    data class Cards(
        override val id: String = newId(),
        override val time: Long = now(),
        val kind: String,
        val title: String = "",
        val items: List<CardEntry>,
        val selected: Int = -1,
    ) : ChatItem()

    /**
     * Lista dinâmica de seleção (ask_select): checkbox, busca, selecionar todos. Só os ids escolhidos voltam ao modelo.
     * state: pending | answered | dismissed
     */
    @Serializable
    data class Select(
        override val id: String = newId(),
        override val time: Long = now(),
        val title: String,
        val items: List<SelectOption>,
        val multi: Boolean = true,
        val selected: List<String> = emptyList(),
        val state: String = "pending",
    ) : ChatItem()

    /**
     * Cobrança Pix gerada pelo agente. NÃO guarda a chave nem o código: só o id da chave no Cofre e o valor. O QR e o
     * "copia e cola" são remontados na hora, no aparelho, a partir do Cofre criptografado (nunca passam pela IA,
     * pelo estado salvo nem pelo backup). [cents] = 0 → valor livre.
     */
    @Serializable
    data class PixQr(
        override val id: String = newId(),
        override val time: Long = now(),
        val keyId: String,
        val keyLabel: String = "",
        val cents: Long = 0,
        val description: String = "",
        val txid: String = "",
    ) : ChatItem()

    /** UI Kit (show_ui): blocos tipados desenhados nativamente; answers guarda a interação por id de bloco. */
    @Serializable
    data class UiKit(
        override val id: String = newId(),
        override val time: Long = now(),
        val title: String = "",
        /** JSON normalizado (lista de blocos) — lido de forma tolerante por dev.fluwy.app.uikit.UiKit. */
        val blocks: String = "[]",
        val answers: Map<String, String> = emptyMap(),
    ) : ChatItem()

    /** Resposta falada do agente (TTS no aparelho), com player no chat. */
    @Serializable
    data class Audio(
        override val id: String = newId(),
        override val time: Long = now(),
        val path: String,
        val text: String = "",
        val durationMs: Long = 0,
        val sourceItemId: String = "",
    ) : ChatItem()

    /** Arquivo/imagem gerado pelo agente, exibido inline no chat. */
    @Serializable
    data class Media(
        override val id: String = newId(),
        override val time: Long = now(),
        val path: String,
        val caption: String = "",
    ) : ChatItem()

    /** Falha do provedor de modelos depois das tentativas automáticas: card com detalhes e ações reais. */
    @Serializable
    data class LlmRecovery(
        override val id: String = newId(),
        override val time: Long = now(),
        val provider: String,
        val model: String,
        val category: String,
        val detail: String = "",
        val attempts: Int = 1,
        val advice: String = "",
        val permanent: Boolean = false,
        /** Quando o app vai tentar de novo sozinho (null = não vai). */
        val resumeAt: Long? = null,
        val round: Int = 0,
        /** waiting | resolved | cancelled */
        val state: String = "waiting",
        /** Teto de falhas seguidas atingido: turno parado, sem retomada automática (só "Tentar de novo"). */
        val stopped: Boolean = false,
    ) : ChatItem()

    /** User Script criado pela IA (padrão Tampermonkey), aguardando o usuário tocar em Instalar. */
    @Serializable
    data class UserScriptProposal(
        override val id: String = newId(),
        override val time: Long = now(),
        val name: String,
        val version: String = "",
        val description: String = "",
        val where: String = "",
        val code: String,
        val installed: Boolean = false,
        val scriptId: String? = null,
    ) : ChatItem()

    /** Conector UI aprovado em dry-run offline, aguardando o usuário tocar em Instalar. */
    @Serializable
    data class ConnectorProposal(
        override val id: String = newId(),
        override val time: Long = now(),
        val connectorId: String,
        val name: String,
        val description: String,
        val host: String,
        val tools: List<String> = emptyList(),
        @SerialName("json") val yaml: String,
        val installed: Boolean = false,
        /** Capacidades declaradas no YAML; o dry-run não as executa e a autorização cabe ao usuário. */
        val capabilities: List<String> = emptyList(),
        /** Campo legado para compatibilidade com cards antigos; o builder atual não guarda credenciais. */
        val loginSecrets: Map<String, String> = emptyMap(),
        /** Prova persistida do dry-run offline, vinculada ao SHA-256 canônico da definição YAML. */
        val validation: ConnectorValidationAttestation? = null,
    ) : ChatItem()

    /** Alterações de configuração propostas por IA para um único UI Connector, aguardando aplicação humana. */
    @Serializable
    data class ConnectorEditProposal(
        override val id: String = newId(),
        override val time: Long = now(),
        val connectorId: String,
        val connectorName: String,
        val summary: String,
        val settings: Map<String, String> = emptyMap(),
        val enabled: Boolean? = null,
        val agentRequired: Boolean? = null,
        /** Definição funcional sanitizada (nunca contém valores protegidos), pronta para revisão no card. */
        val definitionYaml: String? = null,
        /** Fingerprint não reversível da configuração vista ao propor; bloqueia aplicação sobre estado desatualizado. */
        val baseFingerprint: String,
        val applied: Boolean = false,
    ) : ChatItem()

    /** Perguntas de múltipla escolha do agente (ask_question): aparece só quando há uma dúvida real. */
    @Serializable
    data class Question(
        override val id: String = newId(),
        override val time: Long = now(),
        val questions: List<QuestionSpec>,
        /** Respostas por pergunta (vazio = pulou). */
        val answers: List<List<String>> = emptyList(),
        /** pending | answered | dismissed */
        val state: String = "pending",
    ) : ChatItem()

    /**
     * Formulário SEGURO (ask_secure): API key, token, e-mail/senha, campos de formulário. Só os NOMES dos
     * campos ficam aqui (e no histórico); os valores vão direto para o cofre do aparelho, nunca para a IA.
     */
    @Serializable
    data class SecureForm(
        override val id: String = newId(),
        override val time: Long = now(),
        val title: String,
        val reason: String = "",
        val fields: List<SecureField>,
        /** pending | submitted | cancelled */
        val state: String = "pending",
        val submitted: List<String> = emptyList(),
        /** Agente da seção que pediu o formulário (exibido no chat do coordenador); null = este chat. */
        val forSessionId: String? = null,
        val forAgentName: String? = null,
    ) : ChatItem()

    /**
     * Pedido de confirmação antes de uma ação sensível (comprar/pagar, apagar, enviar/publicar,
     * transferir, conta). A aprovação vale UMA vez para a mesma chamada (ferramenta + argumentos).
     */
    @Serializable
    data class Approval(
        override val id: String = newId(),
        override val time: Long = now(),
        val tool: String,
        /** Chave da chamada (ferramenta + argumentos normalizados) — nunca contém segredos resolvidos. */
        val callKey: String,
        val category: String,
        val summary: String,
        /** pending | approved | denied | used */
        val state: String = "pending",
    ) : ChatItem()

    /**
     * Card de autorização da Seção: o usuário escolhe o que o time pode usar (browser, terminal,
     * carteira, conectores, acesso ao Android, confirmações) e ativa. Só então o coordenador começa.
     */
    @Serializable
    data class SectionSetup(
        override val id: String = newId(),
        override val time: Long = now(),
        val sectionId: String,
        val sectionName: String,
        val agentNames: List<String> = emptyList(),
        /** pending | activated | cancelled */
        val state: String = "pending",
        val suggestedCaps: List<String> = emptyList(),
        val suggestWallet: Boolean = false,
        val suggestAuto: Boolean = false,
    ) : ChatItem()

    /**
     * Pedido de ampliação de escopo do especialista/worker (SpecialistScope.ExpansionRequest):
     * o worker pede um grupo ou ferramenta extra e o pai/usuário decide no card. O modelo nunca
     * se auto-concede: a concessão só vale com aprovação humana registrada.
     */
    @Serializable
    data class ExpansionRequest(
        override val id: String = newId(),
        override val time: Long = now(),
        val sessionId: String,
        val group: String? = null,
        val tool: String? = null,
        val reason: String = "",
        /** pending | approved | denied */
        val state: String = "pending",
    ) : ChatItem()

    @Serializable
    data class Error(
        override val id: String = newId(),
        override val time: Long = now(),
        val text: String,
    ) : ChatItem()
}

/** Registro de auditoria de uma concessão de escopo aprovada pela pessoa para um especialista/worker. */
@Serializable
data class ScopeGrant(
    val at: Long,
    val by: String,
    val group: String? = null,
    val tool: String? = null,
    val reason: String = "",
)

@Serializable
data class SelectOption(val id: String, val label: String, val sub: String = "")

@Serializable
data class QuestionOption(val label: String, val description: String = "")

@Serializable
data class QuestionSpec(
    val question: String,
    val header: String = "",
    val options: List<QuestionOption>,
    val multiSelect: Boolean = false,
    /** Mostra "Outra resposta" com campo de texto. */
    val allowOther: Boolean = true,
)

/** Campo do formulário seguro. type: password | token | api_key | email | text | number | url */
@Serializable
data class SecureField(val name: String, val label: String, val type: String = "password", val required: Boolean = true, val hint: String = "")

@Serializable
data class PlanPhase(
    val title: String,
    val done: Boolean = false,
    /** Critério objetivo de "pronto" desta fase (o que comprova que ela foi concluída). */
    val criterion: String = "",
    /** Índices de fases das quais esta depende (devem estar concluídas antes). */
    val dependsOn: List<Int> = emptyList(),
    /** Evidência registrada da conclusão (arquivo, link, resultado). */
    val evidence: String = "",
)

/** Mensagem crua no formato OpenAI/OpenRouter, preservada para continuar a conversa. */
@Serializable
data class LlmMessage(
    val role: String,
    val content: String? = null,
    val toolCallsJson: String? = null,
    val toolCallId: String? = null,
    val name: String? = null,
)

@Serializable
data class Session(
    val id: String = newId(),
    val title: String = "Nova tarefa",
    val agentId: String? = null,
    val createdAt: Long = now(),
    val updatedAt: Long = now(),
    val status: SessionStatus = SessionStatus.IDLE,
    val items: List<ChatItem> = emptyList(),
    val llm: List<LlmMessage> = emptyList(),
    val pinned: Boolean = false,
    val scheduledTaskId: String? = null,
    val favorite: Boolean = false,
    /** Resumo estruturado de tudo que já saiu da janela de contexto (compactação). */
    val summary: String = "",
    val compactions: Int = 0,
    /** Modo contínuo/monitoramento: o agente alterna trabalho e `sleep` até o usuário pausar. */
    val continuous: Boolean = false,
    /** Respostas do agente também em áudio (TTS no aparelho). */
    val voiceReplies: Boolean = false,
    val wakeAt: Long? = null,
    val wakeReason: String = "",
    val tokensIn: Long = 0,
    val tokensOut: Long = 0,
    val tokensCached: Long = 0,
    val llmCalls: Int = 0,
    /** Modelo usado na chamada mais recente desta sessão. */
    val modelUsed: String? = null,
    /** Custo estimado acumulado em USD apenas para chamadas com preço conhecido. */
    val costUsd: Double = 0.0,
    val hasPricedUsage: Boolean = false,
    val autoCompact: Boolean = true,
    /** Sessão aberta pelo criador de UI Connectors: só nela as ferramentas connector_* existem. */
    val connectorBuilder: Boolean = false,
    /** Conectores (ids MCP e ids de UI Connector) desabilitados SÓ neste chat: o agente não os enxerga aqui. Padrão: todos habilitados. */
    val disabledConnectors: Set<String> = emptySet(),
    /** Sessão aberta pelo "Criar com IA" dos User Scripts: ferramentas userscript_test/userscript_propose. */
    val scriptBuilder: Boolean = false,
    /** Conversa que cria Web APIs do hub. */
    val webApiBuilder: Boolean = false,
    /** Seção (time de Agents) a que este chat pertence; null = chat comum. */
    val sectionId: String? = null,
    /** Chat de edição vinculado a um único UI Connector; não habilita ferramentas gerais nem outros conectores. */
    val connectorEditId: String? = null,
    /** Fingerprint da configuração apresentada ao abrir o chat de edição. */
    val connectorEditFingerprint: String? = null,
    /** Agente do exército de build: trabalha no MESMO workspace deste chat (o líder). */
    val squadParentId: String? = null,
    /** Este chat já usou o exército de agentes neste projeto (pasta no sandbox): toda edição seguinte passa pelo time. */
    val squadProject: String? = null,
    /** Chat de "Editar com IA" de uma skill: cada mensagem vira um pedido ao skill-creator em modo edição. */
    val skillEditName: String? = null,    /** Especialista do exército: a ÚNICA skill carregada neste contexto (null = chat comum). */
    val specialistSkill: String? = null,
    /** Chat de edição com IA vinculado a UM item (Web API, skill, fluxo, conector): só ele pode ser salvo/alterado. */
    val editTarget: EditTarget? = null,
    /** Falhas/sucessos de ferramentas (bloqueio de chamada idêntica, hosts bloqueados, args preservados na compactação). */
    val toolLedger: ToolLedger = ToolLedger(),
    /** Chat do estúdio de vídeo (Fluwy Video): recebe a persona do HyperFrames, header e splash. Chat comum no mais. */
    val videoMode: Boolean = false,
    /** Grupos de ferramentas concedidos a este especialista/worker por aprovação humana (ampliação de escopo). */
    val grantedGroups: List<String> = emptyList(),
    /** Ferramentas avulsas concedidas a este especialista/worker por aprovação humana. */
    val grantedTools: List<String> = emptyList(),
    /** Auditoria das concessões de escopo aprovadas (quem, quando, o quê, por quê). */
    val scopeGrants: List<ScopeGrant> = emptyList(),
)

/** Alvo único de um chat de "edição com IA": [kind] = webapi|skill|workflow|connector; [id] = slug/nome/id. */
@Serializable
data class EditTarget(val kind: String, val id: String)

/** Memória de longo prazo (global ou de um Agent), recuperada por relevância — não toda de uma vez. */
@Serializable
data class MemoryItem(
    val id: String = newId(),
    val text: String,
    val agentId: String? = null,
    val tags: List<String> = emptyList(),
    val createdAt: Long = now(),
    val lastUsedAt: Long = now(),
    val uses: Int = 0,
    /** Segundo cérebro: título da nota (vazio = derivado do texto), categoria e ligações explícitas (ids). */
    val title: String = "",
    val kind: String = "",
    val links: List<String> = emptyList(),
    /** Origem do fato: "agente" (memory_save), "auto" (extração), "usuario" (tela); vazio = antigo. */
    val source: String = "",
    /** Sessão em que o fato foi salvo (quando conhecida). */
    val sessionId: String? = null,
    /** Grupo explícito de compartilhamento (seção/projeto/time); null preserva o escopo global/Agent legado. */
    val shareGroupId: String? = null,
)

@Serializable
data class AgentProfile(
    val id: String = newId(),
    val name: String,
    val face: String = "wink",
    val color: Long = 0xFFFF6B3D,
    val instructions: String = "",
    val model: String? = null,
    val skillIds: List<String> = emptyList(),
    val memory: List<String> = emptyList(),
    val useBrowser: Boolean = true,
    /** Permite tarefas que usam Browser continuarem em segundo plano, separado do acesso normal ao Browser. */
    val browserAutonomy: Boolean = false,
    /** Marca se o toggle de autonomia do Browser foi quem adicionou o consentimento BACKGROUND. */
    val browserAutonomyGrantedBackground: Boolean = false,
    val useTerminal: Boolean = true,
    /** Hub de conectores (Activepieces) disponível para este agente. No chat normal ele é sempre ativo. */
    val useConnectorHub: Boolean = true,
    val createdAt: Long = now(),
    // ---- Autonomia 24/7 (heartbeat) ----
    val autonomous: Boolean = false,
    val mission: String = "",
    val heartbeatMinutes: Int = 30,
    val activeStartHour: Int = 0,
    val activeEndHour: Int = 24,
    // Orçamento diário de tokens (guarda de custo). 300k parava um day-trader em ~30 min de forma
    // SILENCIOSA; elevado para um teto generoso adequado a ciclos frequentes 24/7.
    val dailyTokenBudget: Long = 20_000_000,
    val homeSessionId: String? = null,
    val lastBeatAt: Long? = null,
    val beats: Int = 0,
    val actions: Int = 0,
    val tokensDay: String = "",
    val tokensToday: Long = 0,
    val notifyOnAction: Boolean = true,
    /** Permissões do dispositivo liberadas PARA ESTE agente (ids em DeviceCaps). */
    val deviceCaps: List<String> = emptyList(),
    /** UI Connectors (SDK próprio, ex.: "iqoption") ativados PARA ESTE agente. */
    val uiConnectorIds: List<String> = emptyList(),
    /**
     * Confirmações: "ask" = pergunta antes das categorias em [confirmCategories]; "auto" = 100% autônomo,
     * executa tudo sem perguntar. Padrão seguro para agentes novos e antigos.
     */
    val confirmMode: String = "ask",
    /** Categorias que exigem confirmação no modo "ask" (ids de ActionGate.Category). */
    val confirmCategories: List<String> = listOf("purchase", "delete", "send", "transfer", "account"),
    /** Categorias que o agente NUNCA pode executar (bloqueio vale até no modo "auto"). */
    val blockCategories: List<String> = emptyList(),
    /** Ciclos autônomos com falha em sequência; ao chegar no limite a autonomia é desligada. */
    val consecutiveFailures: Int = 0,
)

/**
 * Seção: um time criado a partir de um pedido em linguagem natural. O coordenador é o agente geral no chat da
 * seção; cada membro (ids `skill:<nome>` em [agentIds]) é o agente geral operando com aquela skill carregada.
 */
@Serializable
data class Section(
    val id: String = newId(),
    val name: String,
    val description: String = "",
    val coordinatorAgentId: String,
    val agentIds: List<String> = emptyList(),
    /** Ordem de exibição dos agentes na barra lateral (arrastar e soltar). Só visual: não muda papel nem configuração. */
    val memberOrder: List<String> = emptyList(),
    /** Chat principal da seção (com o coordenador). */
    val sessionId: String,
    /** false até o usuário ativar as permissões no card de autorização. */
    val configured: Boolean = false,
    /** Primeira tarefa a enviar ao coordenador quando a seção for ativada. */
    val firstTask: String = "",
    val createdAt: Long = now(),
    /** Chat onde a seção foi criada: seus dados seguros e o pedido original são herdados pela seção. */
    val originSessionId: String? = null,
    /** Plano persistido (team_plan): tarefas, dependências e estados. Sobrevive ao fechamento do app. */
    val planGoal: String = "",
    val plan: List<SectionTask> = emptyList(),
    /** Item ChatItem.Plan do chat do coordenador que espelha o plano (progresso real). */
    val planItemId: String? = null,
    /** Agent que constrói o app visual da seção num contexto próprio (em segundo plano). */
    /** Pedido no prompt de criação: trabalhar sem intervenção (pré-marca "100% autônomo" no card). */
    val autonomous: Boolean = false,
    /** Repetição pedida no prompt (minutos; 1440 = uma vez por dia; 0 = sem repetição). O app agenda sozinho na ativação. */
    val scheduleMinutes: Int = 0,
    /** Seção arquivada: parada e fora da lista principal, com tudo preservado para restaurar depois. */
    val archived: Boolean = false,
    val appAgentId: String = "",
    /** Card de ativação: "100% autônomo" vale só para esta seção (o agente geral continua com as confirmações globais). */
    val fullAuto: Boolean = false,
    val useBrowser: Boolean = true,
    val useTerminal: Boolean = true,
    /** Regras do usuário para o coordenador (antes ficavam nas instruções do agente coordenador). */
    val coordinatorRules: String = "",
    /** Contrato de dados do app (chaves de state.data e formato), definido por quem construiu o app. */
    val appContract: String = "",
    /** Avatar de cada membro (nome da skill → "mascote|corARGBhex"), definido na criação; ver SkillAvatar. */
    val memberAvatars: Map<String, String> = emptyMap(),
)

/** Estados de uma tarefa do plano. REVIEW = o agente entregou e o coordenador precisa validar. */
@Serializable
enum class TaskStatus { PENDING, RUNNING, REVIEW, DONE, FAILED, BLOCKED, CANCELLED }

@Serializable
data class SectionTask(
    val id: String,
    val agentId: String,
    val agentName: String,
    val task: String,
    val dependsOn: List<String> = emptyList(),
    val status: TaskStatus = TaskStatus.PENDING,
    val attempts: Int = 0,
    val result: String = "",
    val note: String = "",
    val startedAt: Long? = null,
    val endedAt: Long? = null,
)

/** Conector MCP remoto (OAuth público com registro dinâmico de cliente, sem API key). */
@Serializable
data class Connector(
    val id: String,
    val name: String,
    val url: String,
    val description: String = "",
    val needsAuth: Boolean = true,
    val enabled: Boolean = true,
    val clientId: String? = null,
    val clientSecret: String? = null,
    val accessToken: String? = null,
    val refreshToken: String? = null,
    val expiresAt: Long? = null,
    val tokenEndpoint: String? = null,
    val toolsJson: String? = null,
    val connectedAt: Long? = null,
    val lastError: String? = null,
    /** Política por ferramenta, como no Executor: "allow" (sempre liberada), "ask" (pede aprovação), "block" (bloqueada). Sem entrada = padrão do app. */
    val toolPolicy: Map<String, String> = emptyMap(),
    /** Hub local: "hub:activepieces". Null = conector MCP personalizado. */
    val gatewayRef: String? = null,
    /** Resumo das contas/apps conectados no hub (cache para o prompt: o agente não precisa listar de novo). */
    val inventory: String? = null,
)

@Serializable
enum class Repeat { ONCE, HALF_HOUR, HOURLY, DAILY, WEEKLY }

@Serializable
data class ScheduledTask(
    val id: String = newId(),
    val title: String,
    val prompt: String,
    val agentId: String? = null,
    val repeat: Repeat = Repeat.DAILY,
    val startAt: Long = now(),
    val enabled: Boolean = true,
    val lastRunAt: Long? = null,
    val lastSessionId: String? = null,
    /** Última execução terminou sem resultado (erro ou resposta vazia). */
    val lastFailed: Boolean = false,
    /** Chat de origem; excluir esse chat também encerra somente esta agenda. */
    val sourceSessionId: String? = null,
    /** Expressão cron de 5 campos (minuto hora dia mês dia-da-semana); vazia = usa [repeat]. */
    val cron: String = "",
    /** Fuso IANA (ex.: America/Sao_Paulo); vazio = fuso do aparelho. */
    val timeZone: String = "",
    /** Janela de "não executar" em horas locais [quietStartHour, quietEndHour); -1 = desligada. */
    val quietStartHour: Int = -1,
    val quietEndHour: Int = -1,
    val missedPolicy: MissedPolicy = MissedPolicy.RUN_ONCE,
    /** Próximo disparo calculado (null = nenhum). */
    val nextRunAt: Long? = null,
    /** Execução em andamento desde (dedup: impede duas execuções em paralelo). */
    val runningSince: Long? = null,
    /** Histórico das últimas execuções (mais recente primeiro). */
    val runs: List<ScheduledRun> = emptyList(),
)

/** O que fazer com disparos perdidos (aparelho desligado, Doze): rodar uma vez ou pular. */
@Serializable
enum class MissedPolicy { RUN_ONCE, SKIP }

@Serializable
enum class RunStatus { OK, QUIET, FAILED, SKIPPED }

@Serializable
data class ScheduledRun(
    val startedAt: Long,
    val durationMs: Long = 0,
    val status: RunStatus = RunStatus.OK,
    val error: String = "",
    val sessionId: String? = null,
    val manual: Boolean = false,
    /** Resultado da execução (resposta final, sem partes internas) — o feed da tarefa. */
    val summary: String = "",
)

@Serializable
data class KnowledgeItem(
    val id: String = newId(),
    val title: String,
    val content: String,
    val enabled: Boolean = true,
    val createdAt: Long = now(),
)

@Serializable
enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** Pacotes da instalação base do sandbox; migra apenas o default antigo, sem tocar em listas personalizadas. */
object SandboxPackageDefaults {
    const val DEFAULT = "bash curl wget git grep ripgrep python3 py3-pip py3-yaml nodejs npm ffmpeg yt-dlp"
    private val PREVIOUS_DEFAULTS = listOf("bash curl wget git python3 py3-pip nodejs npm", "bash curl wget git python3 py3-pip py3-yaml nodejs npm", "bash curl wget git grep ripgrep python3 py3-pip py3-yaml nodejs npm")

    fun migrate(packages: String): String {
        fun normalized(value: String) = value.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.sorted()
        return if (PREVIOUS_DEFAULTS.any { normalized(packages) == normalized(it) }) DEFAULT else packages
    }
}

@Serializable
data class Settings(
    val apiKey: String = "",
    val baseUrl: String = "https://openrouter.ai/api/v1",
    val model: String = "deepseek/deepseek-v4-flash",
    val fastModel: String = "deepseek/deepseek-v4-flash",
    /** Modelo usado automaticamente quando o modelo do agente ou o rápido batem limite de requisições (429). Vazio = desligado. */
    val fallbackModel: String = "",
    /** Exército de skills: especialistas/criações de skill simultâneos (padrão seguro para celular) e skills novas por exército. */
    val armyConcurrency: Int = 3,
    val armyMaxNewSkills: Int = 12,
    /** Workers (multi_agents/exército): orçamento de tokens por worker (0 = ilimitado) e minutos sem progresso até encerrar. */
    val workerTokenBudget: Long = 0,
    val workerIdleMinutes: Int = 10,
    // ---- Canais de envio de arquivos (credenciais ficam só no aparelho e nunca vão para o modelo)
    val telegramBotToken: String = "",
    val telegramChatId: String = "",
    val discordWebhookUrl: String = "",
    val slackBotToken: String = "",
    val slackChannelId: String = "",
    /** Configuração do OpenRouter guardada ao trocar para "Personalizado" (e vice-versa), para nada se perder. */
    val savedProviders: Map<String, List<String>> = emptyMap(),
    /** Provedor ativo (id do ProviderCatalog ou "custom"); vazio = deduzido da Base URL (instalações antigas). */
    val activeProvider: String = "",
    /** Provedores alternativos em ordem: entram quando o ativo falha (limite ou erro após 3 tentativas). */
    val fallbackProviders: List<String> = emptyList(),
    /**
     * Modo persistente: o Fluwy retoma o trabalho sozinho após limites/erros recuperáveis (ex.: teto de uso do plano,
     * instabilidade do provedor), sem precisar clicar "continuar". Respeita sempre o teto absoluto de segurança
     * (AgentRunBudget) e continua parando em erros que dependem do usuário (chave inválida, sem crédito, aprovação).
     */
    val persistentMode: Boolean = true,
    /** Client ID público do app OAuth registrado pelo usuário (login por código), por provedor. */
    val oauthClients: Map<String, String> = emptyMap(),
    /** Renovação do login por código, por provedor: [refresh_token, expira_em_ms]. */
    val oauthTokens: Map<String, List<String>> = emptyMap(),
    /** Workspace do OpenCode (org_…), usado para ler o uso do plano Go; capturado sozinho de mensagens de erro do OpenCode. */
    val opencodeOrgId: String = "",
    val disableThinking: Boolean = true,
    val maxSteps: Int = 1000,
    val theme: ThemeMode = ThemeMode.SYSTEM,
    /** Ícone escolhido em Aparência (id de AppIconCatalog); a splash desenha este ícone. */
    val appIcon: String = "Classic",
    val autoApproveCommands: Boolean = true,
    val sandboxPackages: String = SandboxPackageDefaults.DEFAULT,
    val userName: String = "",
    val notifyOnDone: Boolean = true,
    /** Orçamento de contexto (tokens estimados) antes de compactar. */
    val contextBudget: Int = 24_000,
    val keepRecentMessages: Int = 10,
    /** Migração única do consentimento de background dos agentes autônomos preexistentes. */
    val deviceBackgroundConsentMigrated: Boolean = false,
    /** Migração para o agente geral único já rodou (apagou agentes e seções antigas). */
    val generalAgentMigrated: Boolean = false,
    /** IDs refer to profiles held by the encrypted proxy store, never credentials. */
    val browserProxyId: String? = null,
    val terminalProxyId: String? = null,
    val agentApiProxyId: String? = null,
    /** Browser do Fluwy mudo por padrão: vídeos/músicas que os agentes abrem não tocam som e não atrapalham o usuário.
     *  Só sai do mudo quando o usuário pedir (desliga esta opção). */
    val browserMuted: Boolean = true,
    /** Maestro proativo (estilo Duet + Grok Bot): a cada [proactiveBriefHours], o Fluwy revisa as sessões e monta um
     *  brief do que concluiu, travou ou precisa da sua decisão, e te notifica. Opt-in (desligado por padrão). */
    val proactiveBrief: Boolean = false,
    val proactiveBriefHours: Int = 6,
    /** Último brief proativo entregue (epoch ms); 0 = nunca. */
    val lastProactiveBriefAt: Long = 0,
    /** Categorias que o usuário liberou para o maestro proativo AGIR sozinho (ids de
     *  ProactiveMaestro.Category: organizar, lembrete, rascunho, pesquisa, arquivo, agenda).
     *  Vazio (padrão) = o maestro só relata, nunca executa. Id desconhecido é descartado. */
    val proactiveAllowedCategories: List<String> = emptyList(),
    /** Orçamento diário do maestro proativo: ações executadas e tokens gastos por dia. */
    val proactiveMaxActionsPerDay: Int = 3,
    val proactiveMaxTokensPerDay: Long = 50_000,
    /** Dia (yyyy-MM-dd) do orçamento proativo em curso; zera os contadores quando muda. */
    val proactiveUsageDay: String = "",
    /** Ações do maestro proativo já executadas no dia corrente. */
    val proactiveUsageActions: Int = 0,
    /** Tokens gastos pelo maestro proativo no dia corrente. */
    val proactiveUsageTokens: Long = 0,
    /** Ids de itens/sessões que o maestro proativo já tratou (para não repetir). */
    val proactiveHandledIds: List<String> = emptyList(),
    /** Modelo de transcrição de áudio (endpoint OpenAI-compatível /audio/transcriptions). Ex.: "whisper-1" (OpenAI),
     *  "whisper-large-v3" (Groq). Usado pela ferramenta transcribe_audio do agente. */
    val sttModel: String = "whisper-1",
)

@Serializable
data class AppState(
    val sessions: List<Session> = emptyList(),
    val agents: List<AgentProfile> = emptyList(),
    val scheduled: List<ScheduledTask> = emptyList(),
    val knowledge: List<KnowledgeItem> = emptyList(),
    val memories: List<MemoryItem> = emptyList(),
    val connectors: List<Connector> = emptyList(),
    /** Seções criadas pelo usuário no chat: um time de Agents com coordenador e chat próprio. */
    val sections: List<Section> = emptyList(),
    val settings: Settings = Settings(),
    val onboarded: Boolean = false,
    /** Seção Browser: sessões de login salvas (só metadados; cookies ficam no perfil do WebView). */
    val browserLogins: List<BrowserLogin> = emptyList(),
    /** Seção Browser: scripts do usuário injetados nos browsers dos agentes, por domínio. */
    val userScripts: List<UserScript> = emptyList(),
    /** Web API Hub: APIs criadas pelo usuário/IA e ajustes das nativas (mesmo slug sobrepõe a nativa). */
    val webApis: List<WebApi> = emptyList(),
    /** Fluwy Pages: páginas que os agentes criam e atualizam (documento, kanban, checklist, tabela, HTML). */
    val pages: List<dev.fluwy.app.pages.FluwyPage> = emptyList(),
)

/**
 * Sessão de login salva. NÃO guarda senha nem cookie: o login fica no perfil persistente do WebView
 * (armazenamento do próprio Chromium). Aqui ficam domínio, estado, uso e quais agentes podem usá-la.
 */
@Serializable
data class BrowserLogin(
    val id: String = newId(),
    val name: String,
    val url: String,
    val domain: String,
    val createdAt: Long = now(),
    val lastVerifiedAt: Long? = null,
    val lastUsedAt: Long? = null,
    val useCount: Int = 0,
    /** active | expired | revoked */
    val status: String = "active",
    /** Vazio = todos os agentes podem usar. */
    val allowedAgentIds: List<String> = emptyList(),
)

/** Parâmetro de uma Web API do hub (vira argumento da ferramenta para a LLM). */
@Serializable
data class WebApiParam(val name: String, val type: String = "string", val description: String = "", val required: Boolean = false, val default: String = "")

/**
 * Web API Scraper: uma "API" feita sobre um site. Roda num WebView próprio (fora do browser das sessões), com a mesma
 * sessão/cookies e o mesmo proxy. [urlTemplate] é um template literal JS com `args` (ex.: `https://site/busca?q=${enc(args.q)}`);
 * [code] é o corpo de uma função async (args, api) que lê a página carregada e devolve um objeto JSON.
 */
@Serializable
data class WebApi(
    val id: String = newId(),
    val slug: String,
    val name: String,
    val description: String = "",
    val urlTemplate: String,
    val code: String,
    val params: List<WebApiParam> = emptyList(),
    /** Seletor CSS que indica que a página está pronta (opcional). */
    val waitFor: String = "",
    /** Abre o site como navegador de computador (alguns sites só paginam na versão desktop). */
    val desktop: Boolean = false,
    /** Bibliotecas JS injetadas antes do código (URLs https; baixadas e guardadas pelo app). Ex.: WA-JS no WhatsApp Web. */
    val inject: List<String> = emptyList(),
    /** Ação com efeito fora do app (ex.: enviar mensagem): o agente só chama quando o usuário pediu explicitamente. */
    val sensitive: Boolean = false,
    /** "browser" (padrão: WebView + code) ou "http" (requisição direta declarada em [http], sem WebView). */
    val mode: String = "browser",
    val http: WebApiHttpSpec? = null,
    /** Schema de saída validado na criação guiada (campo → tipo dos itens de results). */
    val outputSchema: Map<String, String> = emptyMap(),
    /** Cache curto (s) de respostas idênticas (mesmos args) para leituras; 0 = sem cache. Reduz requisições ao site. */
    val cacheTtlS: Int = 30,
    /** Ciclo de vida (WebApiLifecycle): draft/tested/active/broken; vazio = API antiga (ativa). */
    val state: String = "",
    /** Versão da definição (sobe quando template/código/http/params mudam). */
    val version: Int = 1,
    /** Falhas seguidas que contam como quebra (zera no sucesso). */
    val failStreak: Int = 0,
    /** Teste de contrato (args de exemplo + asserts) rodado antes de salvar/promover. */
    val contract: dev.fluwy.app.browser.WebApiContract? = null,
    val enabled: Boolean = true,
    val builtin: Boolean = false,
    val source: String = "manual",
    val runs: Int = 0,
    val errors: Int = 0,
    val lastError: String = "",
    val lastRunAt: Long? = null,
    val updatedAt: Long = System.currentTimeMillis(),
)

@Serializable
data class UserScript(
    val id: String = newId(),
    val name: String,
    val description: String = "",
    val code: String,
    /** Domínios onde roda (ex.: facebook.com, *.exemplo.com). Vazio = não roda em lugar nenhum. */
    val domains: List<String> = emptyList(),
    /** Só roda se a URL contiver este trecho (opcional). */
    val pathContains: String = "",
    /** Maior roda primeiro. */
    val priority: Int = 0,
    val enabled: Boolean = true,
    /** Vazio = todos os agentes. */
    val agentIds: List<String> = emptyList(),
    val runs: Int = 0,
    val errors: Int = 0,
    val consecutiveErrors: Int = 0,
    val lastError: String = "",
    val lastRunAt: Long? = null,
    /** Últimas execuções: "hh:mm host · ok|erro: …" */
    val history: List<String> = emptyList(),
    // ── Metadados extraídos do cabeçalho // ==UserScript== (padrão Tampermonkey) ──
    val namespace: String = "",
    val version: String = "",
    val author: String = "",
    val matches: List<String> = emptyList(),
    val includes: List<String> = emptyList(),
    val excludes: List<String> = emptyList(),
    val grants: List<String> = emptyList(),
    val requires: List<String> = emptyList(),
    /** Código baixado dos @require na instalação (roda antes do script). */
    val requireCode: String = "",
    /** document-start | document-end | document-idle */
    val runAt: String = "document-idle",
    /** manual | arquivo | ia */
    val source: String = "manual",
    val installedAt: Long = now(),
)
