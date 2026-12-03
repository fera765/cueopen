package dev.fluwy.app.triggers.guided

/**
 * Assistente reutilizável de criação guiada (gatilho de chat OU fluxo) — Kotlin puro. A sequência de etapas é do
 * código: origem → alvo (lista real da fonte + "Outro"/"Qualquer") → condição (sugestões) → ação (sugestões) →
 * resumo/confirmação. O modelo não precisa encadear perguntas nem pedir dados brutos; só preenche lacunas no fim.
 */
object GuidedSetup {
    enum class Kind(val label: String) { TRIGGER("gatilho"), FLOW("fluxo") }
    enum class Src(val label: String) { WHATSAPP("WhatsApp"), GMAIL("Gmail"), WEBAPI("Web API"), CONNECTOR("Conector"), WEBHOOK("Webhook do Hub") }
    enum class StepId { SOURCE, TARGET, OTHER, CONDITION, ACTION, CONFIRM, DONE }

    const val OTHER = "__outro__"
    const val ANY = "__qualquer__"
    const val CONFIRM = "Confirmar"; const val ADJUST = "Ajustar"; const val CANCEL = "Cancelar"

    data class Opt(val value: String, val label: String, val sub: String = "")

    data class Draft(
        val kind: Kind,
        val source: Src? = null,
        /** null = ainda não respondido; "" = qualquer. */
        val target: String? = null,
        val targetLabel: String = "",
        val wantOther: Boolean = false,
        val condition: String? = null,
        val action: String? = null,
        val confirmed: Boolean = false,
        val cancelled: Boolean = false,
    )

    /** Etapa a mostrar. [dynamic] = as opções vêm de uma fonte real (lista de seleção), não de sugestões fixas. */
    data class Step(val id: StepId, val title: String, val question: String, val options: List<Opt>, val dynamic: Boolean = false, val allowOther: Boolean = false)

    fun next(d: Draft): StepId = when {
        d.cancelled || d.confirmed -> StepId.DONE
        d.source == null -> StepId.SOURCE
        d.wantOther -> StepId.OTHER
        d.target == null -> StepId.TARGET
        d.condition == null -> StepId.CONDITION
        d.action == null -> StepId.ACTION
        else -> StepId.CONFIRM
    }

    /** Fonte de opções reais da etapa TARGET (resolvida pelo executor). */
    fun targetSource(s: Src): String = when (s) {
        Src.WHATSAPP -> "whatsapp_chats"; Src.GMAIL -> "gmail_recent"; Src.WEBAPI -> "webapi_list"
        Src.CONNECTOR -> "connector_list"; Src.WEBHOOK -> "webhook_list"
    }

    fun step(d: Draft, dynamicOptions: List<Opt> = emptyList()): Step {
        val what = d.kind.label; val flow = d.kind == Kind.FLOW
        return when (next(d)) {
            StepId.SOURCE -> if (flow) Step(StepId.SOURCE, "Gatilho do fluxo (1º nó)", "Qual evento inicia o fluxo?", sources())
                else Step(StepId.SOURCE, "Origem", "De onde vem o evento que acorda este chat?", sources())
            StepId.TARGET -> Step(StepId.TARGET, targetTitle(d.source!!), targetTitle(d.source), withExtras(dynamicOptions), dynamic = true)
            StepId.OTHER -> Step(StepId.OTHER, targetTitle(d.source!!), "Digite ${otherHint(d.source)}", listOf(Opt(ANY, "Qualquer um")), allowOther = true)
            StepId.CONDITION -> Step(StepId.CONDITION, if (flow) "Condição (nó Se)" else "Condição", if (flow) "O fluxo segue só quando…" else "Quando o $what deve disparar?", conditions(d.source!!), allowOther = true)
            StepId.ACTION -> Step(StepId.ACTION, if (flow) "Ações do fluxo" else "Ação", if (flow) "Que nós de ação o fluxo executa?" else "O que fazer quando disparar?", actions(d.source!!, d.kind), allowOther = true)
            StepId.CONFIRM -> Step(StepId.CONFIRM, "Confirmar", "Criar este $what?\n" + summary(d),
                listOf(Opt(CONFIRM, CONFIRM, "Cria como está no resumo"), Opt(ADJUST, ADJUST, "Refazer condição e ação"), Opt(CANCEL, CANCEL, "Não criar")))
            StepId.DONE -> Step(StepId.DONE, "", "", emptyList())
        }
    }

    /** Lista real + "Qualquer" + "Outro" (sempre presentes, mesmo se a fonte falhar). */
    fun withExtras(opts: List<Opt>): List<Opt> =
        opts.filter { it.value != OTHER && it.value != ANY }.distinctBy { it.value } + Opt(ANY, "Qualquer um") + Opt(OTHER, "Outro…", "digitar")

    fun targetTitle(s: Src) = when (s) {
        Src.WHATSAPP -> "Qual conversa ou grupo?"; Src.GMAIL -> "Qual remetente ou marcador?"; Src.WEBAPI -> "Qual Web API?"
        Src.CONNECTOR -> "Qual conta conectada?"; Src.WEBHOOK -> "Qual webhook?"
    }
    private fun otherHint(s: Src) = when (s) {
        Src.WHATSAPP -> "o nome ou número da conversa"; Src.GMAIL -> "o e-mail do remetente ou o marcador"
        else -> "o nome/slug"
    }

    fun conditions(s: Src): List<Opt> = when (s) {
        Src.WHATSAPP -> listOf(Opt("", "Qualquer mensagem nova"), Opt("mensagem contém pedido|orçamento|preço", "Quando pedirem orçamento/preço"), Opt("mensagem com mídia", "Quando mandarem foto/áudio/arquivo"))
        Src.GMAIL -> listOf(Opt("", "Qualquer e-mail novo"), Opt("assunto contém urgente", "Assunto com \"urgente\""), Opt("tem anexo", "E-mails com anexo"))
        else -> listOf(Opt("", "Qualquer item novo"), Opt("status mudou", "Quando o status mudar"))
    }

    fun actions(s: Src, k: Kind): List<Opt> = when (s) {
        Src.WHATSAPP -> listOf(Opt("Resuma a mensagem e me avise", "Resumir e me avisar"), Opt("Prepare um rascunho de resposta para eu aprovar", "Rascunho de resposta para aprovar"),
            Opt("Responda sozinho com base no contexto", "Responder sozinho"))
        Src.GMAIL -> listOf(Opt("Resuma o e-mail e me avise", "Resumir e me avisar"), Opt("Prepare um rascunho de resposta para eu aprovar", "Rascunho de resposta"))
        else -> listOf(Opt("Resuma o que mudou e me avise", "Resumir e me avisar"), Opt("Analise e sugira o próximo passo", "Analisar e sugerir"))
    }.let { if (k == Kind.FLOW) it + Opt("Salve numa planilha/nota", "Registrar numa planilha/nota") else it }

    /** Aplica a resposta (rótulo ou valor da opção, ou texto livre) à etapa [at]. */
    fun apply(d: Draft, at: StepId, answer: String, options: List<Opt> = emptyList()): Draft {
        val a = answer.trim()
        val opt = options.firstOrNull { it.value == a } ?: options.firstOrNull { it.label.equals(a, true) }
        return when (at) {
            StepId.SOURCE -> {
                val s = Src.values().firstOrNull { it.name.equals(a, true) || it.label.equals(a, true) } ?: detectSource(a)
                if (s == null) d else d.copy(source = s)
            }
            StepId.TARGET -> when (opt?.value ?: a) {
                OTHER -> d.copy(wantOther = true)
                ANY, "" -> d.copy(target = "", targetLabel = "qualquer")
                else -> d.copy(target = opt?.value ?: a, targetLabel = opt?.label ?: a)
            }
            StepId.OTHER -> if (opt?.value == ANY || a.isEmpty()) d.copy(wantOther = false, target = "", targetLabel = "qualquer")
                else d.copy(wantOther = false, target = a, targetLabel = a)
            StepId.CONDITION -> d.copy(condition = opt?.value ?: a)
            StepId.ACTION -> d.copy(action = (opt?.value ?: a).ifBlank { "Resuma e me avise" })
            StepId.CONFIRM -> when {
                a.equals(CONFIRM, true) -> d.copy(confirmed = true)
                a.equals(ADJUST, true) -> d.copy(condition = null, action = null)
                else -> d.copy(cancelled = true)
            }
            StepId.DONE -> d
        }
    }

    /** Ordem das origens: API Hub (Web API, WhatsApp, webhooks do Hub) → conectores → Gmail. */
    fun sources(): List<Opt> = listOf(Src.WEBAPI, Src.WHATSAPP, Src.WEBHOOK, Src.CONNECTOR, Src.GMAIL).map { Opt(it.name, it.label) }

    fun summary(d: Draft): String = if (d.kind == Kind.FLOW) flowSummary(d) else "Origem: ${d.source?.label ?: "?"}" +
        "\nAlvo: ${d.targetLabel.ifBlank { d.target?.ifBlank { "qualquer" } ?: "?" }}" +
        "\nQuando: ${d.condition?.ifBlank { "qualquer evento novo" } ?: "?"}" +
        "\nFazer: ${d.action ?: "?"}"

    /** Fluxo: nós na ordem em que o workflow_json deve ser montado (gatilho → condição → ação). */
    fun flowSummary(d: Draft): String = "Tipo: fluxo (workflow)" +
        "\nNó 1 gatilho: ${d.source?.label ?: "?"} · ${d.targetLabel.ifBlank { d.target?.ifBlank { "qualquer" } ?: "?" }}" +
        (d.condition?.takeIf { it.isNotBlank() }?.let { "\nNó 2 se: $it" } ?: "") +
        "\nNó ${if (d.condition.isNullOrBlank()) 2 else 3} ação: ${d.action ?: "?"}"

    /** Origem citada no pedido (ex.: "quando chegar mensagem no WhatsApp…") pula a 1ª etapa. */
    fun detectSource(text: String): Src? {
        val t = text.lowercase()
        return when {
            "whatsapp" in t || "zap" in t -> Src.WHATSAPP
            "gmail" in t || "e-mail" in t || "email" in t -> Src.GMAIL
            "web api" in t || "webapi" in t -> Src.WEBAPI
            "conector" in t -> Src.CONNECTOR
            "webhook" in t -> Src.WEBHOOK
            else -> null
        }
    }
}
