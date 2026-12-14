package dev.fluwy.app.agent

import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap

/**
 * Seleção contextual de ferramentas e ajuste do orçamento de contexto do agente.
 *
 * Antes, TODA chamada ao modelo levava o esquema de TODAS as ferramentas (carteira, trading, aparelho,
 * devtools, criador de conectores, cada ferramenta de cada conector e MCP), além de knowledge/memórias
 * com orçamento fixo. Isso custava milhares de tokens de entrada por passo, mesmo numa tarefa simples.
 *
 * O orquestrador decide, a cada passo, o que entra no contexto:
 *  - FERRAMENTAS por grupos: núcleo sempre; grupos especializados só quando o pedido indica, quando já
 *    foram usados na tarefa ou quando o modelo pede com `tools_load`. Grupos ocultos aparecem num índice
 *    de 1 linha. Teto LRU: no máximo [MAX_GROUPS] grupos além do núcleo — o grupo sticky menos usado
 *    recentemente é despejado (volta ao índice e pode ser recarregado); grupo do pedido atual ou de
 *    ferramenta já usada neste passo nunca é despejado.
 *  - CONECTORES (uic_*) e servidores MCP (mcp_*): só os relevantes ao pedido/já usados; o resto no índice.
 *  - SKILLS: o índice mostra as mais relevantes primeiro, com teto.
 *  - ORÇAMENTOS de knowledge/memória encolhem conforme o histórico cresce (o total cabe no orçamento).
 */
object ToolContextPlanner {
    /** Grupos de ferramentas nativas (o nome do grupo é o que o modelo passa em tools_load). */
    val GROUPS: Map<String, Set<String>> = linkedMapOf(
        // Núcleo mínimo (sempre enviado). O resto vem por palavra-chave, uso, modo da sessão, tools_load ou tools_search.
        "core" to setOf("shell", "file_read", "file_write", "file_edit", "web_search", "web_fetch", "ask_user", "finish",
            "skill_load", "update_plan", "tools_search", "tools_load"),
        "files_extra" to setOf("file_list", "file_search", "show_file"),
        "browser" to setOf("browser_navigate", "browser_sessions", "browser_read", "browser_snapshot", "browser_click", "browser_type",
            "browser_scroll", "browser_back", "browser_wait_for", "browser_new_tab", "browser_select_tab", "browser_close_tab"),
        "ask" to setOf("ask_question", "ask_select", "ask_secure"),
        "memory" to setOf("notes_write", "notes_read", "exploration_note", "knowledge_search", "memory_save", "memory_search", "memory"),
        "skills" to setOf("skill_create", "skill_edit"),
        "ui" to setOf("show_cards", "show_ui", "notify", "reply_audio", "image_generate", "agent_set_avatar"),
        "web_extra" to setOf("web_map", "web_crawl", "webapi_list", "webapi_get", "webapi_call", "transcribe_audio"),
        "connectors" to setOf("conectores_listar", "conector_acoes", "conector_executar", "install_capability"),
        "plan" to setOf("complete_step"),
        "team" to setOf("create_section", "team_delegate", "team_plan", "team_review", "section_done", "team_reassign",
            "team_status", "team_message", "team_peer_message", "team_stop", "request_tools"),
        "webapi_builder" to setOf("webapi_probe", "webapi_test", "webapi_inspect", "webapi_promote", "webapi_save",
            "userscript_inspect", "userscript_test", "userscript_propose"),
        "web_dev" to setOf("browser_js", "browser_network", "browser_console", "browser_download", "element_tracker"),
        "self" to setOf("evolve"),
        "agents" to setOf("multi_agents"),
        "build" to setOf("build_team"),
        "workflow" to setOf("workflow_manage"),
        "schedule" to setOf("sleep", "set_schedule", "cron_add", "cron_update", "cron_list", "cron_remove", "trigger_create", "trigger_list", "trigger_delete", "chat_webhook_trigger", "webhook_list"),
        "webhooks" to setOf("webhook_list", "webhook_save", "webhook_test", "webhook_delete", "chat_webhook_trigger"),
        "channels" to setOf("send_file"),
        "cofre" to setOf("cofre_listar", "pix_qr"),
        "pages" to setOf("page_create", "page_update", "page_read", "page_list"),
        "live" to setOf("live_server"),
        "wallet" to setOf("wallet_request_transfer", "wallet_get_address", "wallet_get_balance", "wallet_list_tokens", "wallet_swap",
            "market_price", "market_candles", "market_liquidity", "market_discover", "market_token_info",
            "trade_set_rule", "trade_list", "trade_cancel", "trade_update_rule"),
        "device" to setOf(
            "device_notifications", "device_notify", "device_screenshot", "device_overlay",
            "device_bluetooth", "device_bluetooth_pair", "device_calendar_read", "device_calendar_create",
            "device_call_log", "device_contacts", "device_location",
            "device_dial", "device_microphone",
            "device_accessibility_open_app", "device_accessibility_read_screen",
            "device_accessibility_click", "device_accessibility_type",
            "device_accessibility_scroll", "device_accessibility_back",
            "device_accessibility_inspect_image", "device_accessibility_tap", "device_open_link", "device_notification_reply", "device_share_file"
        ),
        // Fluwy (assistente do app): só no chat fixo do Fluwy, carregado sempre lá.
        "app" to setOf("app_chats", "app_control"),
        "connector_builder" to setOf("connector_spec", "connector_validate", "connector_test", "connector_propose", "connector_edit_propose"),
    )

    private val GROUP_OF: Map<String, String> = GROUPS.flatMap { (g, ts) -> ts.map { it to g } }.toMap()

    /** Grupo de uma ferramenta nativa (o primeiro onde aparece), ou null se não classificada. */
    fun groupOf(tool: String): String? = GROUP_OF[tool]

    /** Rótulo pt-BR (namespace/categoria) de cada grupo de [GROUPS]: cobre TODAS as 27 chaves. */
    val CATEGORY: Map<String, String> = mapOf(
        "core" to "Núcleo",
        "files_extra" to "Arquivos",
        "browser" to "Navegador",
        "ask" to "Perguntas",
        "memory" to "Memória",
        "skills" to "Habilidades",
        "ui" to "Interface",
        "web_extra" to "Web avançada",
        "connectors" to "Conectores",
        "plan" to "Plano",
        "team" to "Equipe",
        "webapi_builder" to "Construtor de APIs",
        "web_dev" to "Desenvolvimento web",
        "self" to "Autoevolução",
        "agents" to "Subagentes",
        "build" to "Exército de agentes",
        "workflow" to "Fluxos",
        "schedule" to "Agendamentos",
        "webhooks" to "Webhooks",
        "channels" to "Mensagens",
        "cofre" to "Cofre",
        "pages" to "Páginas",
        "live" to "Publicação",
        "wallet" to "Carteira",
        "device" to "Aparelho",
        "app" to "Assistente do app",
        "connector_builder" to "Construtor de conectores",
    )

    /** Categoria (namespace) pt-BR de uma ferramenta nativa, ou null se não classificada. */
    fun categoryOf(tool: String): String? = groupOf(tool)?.let { CATEGORY[it] }

    /** Palavras do pedido que ativam cada grupo (sem acento, minúsculas). */
    private val TRIGGERS: Map<String, List<String>> = mapOf(
        "cofre" to listOf("pix", "qr code", "qrcode", "qr", "cobranc", "cobrar", "cofre", "copia e cola", "receber pagamento", "chave pix", "cartao", "cartão"),
        "web_dev" to listOf("javascript", "console", "network", "rede do site", "requisic", "devtools", "api do site", "scrap", "raspar", "depur", "debug", "xhr", "fetch", "cookie", "dom", "userscript", "user script", "tampermonkey"),
        "agents" to listOf("subagente", "sub-agente", "multi agente", "multiagente", "paralel", "em paralelo", "varios agentes", "workers", "pesquisa ampla", "wide research"),
        "schedule" to listOf("monitor", "acompanh", "a cada", "agend", "todo dia", "toda segunda", "amanhã às", "às ", "toda hora", "de hora em hora", "continu", "periodic", "lembr", "aguard", "espera", "minutos", "vela", "quando chegar", "quando receber", "sempre que", "gatilho", "trigger", "novo e-mail", "novos e-mails", "avise quando", "me avise"),
        // Só pedidos explícitos de Fluwy Pages; "crie uma página html/site" continua sendo arquivo comum.
        "pages" to listOf("fluwy pages", "pages", "page_", "kanban", "quadro", "painel", "dashboard", "checklist", "tracker", "acompanhamento"),
        // Live Server: só quando o usuário pede para publicar/expor (não em qualquer menção a site).
        "live" to listOf("publique", "publicar", "publica o", "publica a", "publicacao", "deploy", "coloque no ar", "colocar no ar", "por no ar", "ponha no ar",
            "link publico", "url publica", "endereco publico", "expor", "exponha", "hospede", "hospedar", "deixe online", "deixar online", "acessar de fora",
            "compartilhar o site", "live server", "go live",
            "despublique", "tirar do ar", "tire do ar", "tira do ar", "derrube o site", "derrubar o site", "parar o site", "pare o site", "parar o app", "pare o app",
            "desligar o site", "desligue o site", "unpublish"),
        "webhooks" to listOf("webhook", "web hook", "api hub", "gatilho de webhook", "evento", "eventos"),
        "workflow" to listOf("fluxo", "workflow", "automacao", "automatize", "automatizar", "n8n", "todo dia", "toda semana", "a cada", "agendar fluxo"),
        // Exército de agentes: qualquer pedido de desenvolver software (front-end ou back-end).
        "build" to listOf("um site", "o site", "site de", "website", "landing", "pagina web", "web app", "app web", "aplicativo web", "frontend", "front-end",
            "backend", "back-end", "api", "sistema web", "software", "programe", "programar", "desenvolva", "desenvolver", "codifique", "exercito de agentes", "build_team"),
        "channels" to listOf("telegram", "discord", "slack", "envie o arquivo", "enviar o arquivo", "mande o arquivo", "mandar o arquivo", "envie a imagem", "mande a imagem", "enviar imagem", "mandar imagem", "envie o pdf", "mande o pdf", "enviar o relatório", "mande o relatório"),
        "wallet" to listOf("carteira", "wallet", "solana", "sol ", "token", "swap", "saldo", "comprar", "vender", "day trade", "daytrade", "trade", "cripto", "crypto", "memecoin", "stop loss", "take profit", "liquidez", "pump", "jupiter", "usdc"),
        "device" to listOf("notifica", "whatsapp", "zap", "telegram", "instagram", "messenger", "direct", "responda", "responder", "mensagem", "spotify", "youtube", "uber", "99", "ifood", "abra o app", "abrir o app", "print da tela", "captura de tela", "screenshot", "balao", "overlay", "celular", "aparelho", "bluetooth", "dispositivo pareado", "dispositivos pareados", "dispositivos proximos", "calendario", "ligaçao", "ligacao", "chamada", "contato", "contacts", "contact list", "address book", "agenda telefonica", "agenda de contatos", "telefone", "numero do contato", "localizaçao", "localizacao", "microfone", "navegar no aplicativo", "navegar nos apps", "abrir aplicativo", "abrir app", "acessar app", "acessar aplicativo", "outro aplicativo", "instagram", "whatsapp", "spotify"),
        "browser" to listOf("navegue", "navegar", "naveg", "no site", "o site", "um site", "site ", "abra o link", "acesse", "acessar", "entre no", "entrar no",
            "clique", "clicar", "login", "logar", "formulario", "preencha", "preencher", "http", "www.", ".com", "browser", "navegador"),
        "files_extra" to listOf("arquivo", "arquivos", "pasta", "workspace", "procure no projeto", "mostre o arquivo", "abra o arquivo", "liste os arquivos"),
        "ask" to listOf("pergunte", "me pergunte", "opcoes", "escolher", "escolha entre", "senha", "credencia", "token de acesso", "api key", "chave de api"),
        "memory" to listOf("lembr", "memoria", "anote", "anotac", "notas", "guarde", "salve isso", "conhecimento", "o que voce sabe", "meu nome", "prefir", "prefer"),
        "skills" to listOf("skill", "habilidade"),
        "ui" to listOf("imagem", "foto", "logo", "ilustra", "desenhe", "avatar", "audio", "áudio", "em voz", "notifique", "me avise", "avise",
            "produto", "preco", "compar", "noticia", "cards", "card", "hotel", "voo", "restaurante", "onde comprar",
            "grafico", "tabela", "progresso", "painel", "dashboard", "kpi", "indicador", "metrica", "estatistica", "linha do tempo", "timeline",
            "checklist", "enquete", "votacao", "resumo visual", "relatorio visual", "diff", "contagem regressiva", "cronometro", "galeria", "mapa"),
        "web_extra" to listOf("mapear", "mapeie", "crawl", "rastrear", "todas as paginas", "web api", "webapi", "scraper", "raspar", "site inteiro"),
        "connectors" to listOf("conector", "conectad", "integrac", "integracao", "app conectado", "instalar", "instale", "mcp", "set up", "setup", "skill.md"),
        "team" to listOf("secao", "seção", "equipe", "time de agentes", "squad"),
        // Só CRIAR/editar conector abre o construtor; "use o conector…" vai direto para as ferramentas do conector.
        "connector_builder" to listOf("crie um conector", "criar um conector", "criar conector", "crie o conector", "novo conector", "construa um conector", "construir um conector", "create a connector", "build a connector", "edite o conector", "editar o conector"),
    )

    data class Input(
        val sessionId: String,
        /** Texto recente do usuário + resumo (o que o pedido indica). */
        val query: String,
        /** Nomes das ferramentas já chamadas nesta tarefa. */
        val usedTools: Set<String>,
        val builder: Boolean,
        /** Grupos que o agente tem permissão de usar (null = sem restrição extra). */
        val allowedGroups: Set<String>? = null,
        /** Conectores UI disponíveis: id → (nome, descrição). */
        val connectors: Map<String, Pair<String, String>> = emptyMap(),
        /** Servidores MCP: prefixo (ex.: "mcp_github") → nome. */
        val mcpServers: Map<String, String> = emptyMap(),
        /** Palavras que ligam cada servidor MCP ao pedido (prefixo → palavras normalizadas). */
        val mcpKeywords: Map<String, Set<String>> = emptyMap(),
        /** Tokens estimados do histórico atual e orçamento de contexto. */
        val historyTokens: Int = 0,
        val contextBudget: Int = 24_000,
    )

    data class Plan(
        val groups: Set<String>,
        val connectors: Set<String>,
        val mcp: Set<String>,
        val hiddenGroups: List<String>,
        val hiddenConnectors: List<String>,
        val hiddenMcp: List<String>,
        val knowledgeChars: Int,
        val memoryChars: Int,
        val skillsShown: Int,
    ) {
        /** Fica no esquema enviado ao modelo? */
        fun keepTool(name: String, connectorIdOf: (String) -> String?, mcpPrefixOf: (String) -> String?): Boolean {
            if (name.startsWith("uic_")) return connectorIdOf(name)?.let { it in connectors } ?: true
            if (name.startsWith("mcp_")) return mcpPrefixOf(name)?.let { it in mcp } ?: true
            val g = GROUP_OF[name] ?: return true // ferramenta nova não classificada: nunca esconder
            return g in groups
        }

        /** Linha do system prompt com o que está disponível sob demanda (barata: só nomes). */
        fun index(connectorNames: Map<String, String>, mcpNames: Map<String, String>): String {
            val parts = ArrayList<String>()
            if (hiddenGroups.isNotEmpty()) parts += hiddenGroups.joinToString { "$it [${CATEGORY[it] ?: it}] (${GROUPS[it].orEmpty().take(2).joinToString("/")}…)" }
            if (hiddenConnectors.isNotEmpty()) parts += "connector:" + hiddenConnectors.joinToString { "$it (${connectorNames[it] ?: it})" }
            if (hiddenMcp.isNotEmpty()) parts += "mcp:" + hiddenMcp.joinToString { "$it (${mcpNames[it] ?: it})" }
            return if (parts.isEmpty()) "" else
                dev.fluwy.app.prompts.Prompts.render("tools.hidden_index", mapOf("items" to parts.joinToString(" · ")))
        }
    }

    /** Teto de grupos carregados além do núcleo (LRU despeja o sticky menos usado recentemente). */
    const val MAX_GROUPS = 8

    /** Grupos/conectores pedidos pelo modelo via tools_load (sticky, com teto LRU em [plan]). */
    private val loaded = ConcurrentHashMap<String, MutableSet<String>>()

    /** Ordem de uso recente por sessão (mais antigo → mais recente), p/ o despejo LRU. */
    private val loadedOrder = ConcurrentHashMap<String, MutableList<String>>()

    private fun touch(sessionId: String, names: Collection<String>) {
        if (names.isEmpty()) return
        val order = loadedOrder.getOrPut(sessionId) { ArrayList() }
        synchronized(order) { names.forEach { order.remove(it); order.add(it) } }
    }

    fun load(sessionId: String, names: List<String>): List<String> {
        val set = loaded.getOrPut(sessionId) { ConcurrentHashMap.newKeySet() }
        val ok = names.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        set += ok
        touch(sessionId, ok)
        return ok
    }

    fun loadedFor(sessionId: String): Set<String> = loaded[sessionId].orEmpty()
    fun forget(sessionId: String) { loaded.remove(sessionId); loadedOrder.remove(sessionId); catalogs.remove(sessionId) }

    /** Catálogo completo (esquemas) que o agente pode usar nesta sessão — base de tools_search e da autocorreção. */
    private val catalogs = ConcurrentHashMap<String, kotlinx.serialization.json.JsonArray>()
    fun rememberCatalog(sessionId: String, tools: kotlinx.serialization.json.JsonArray) { catalogs[sessionId] = tools }
    fun catalogFor(sessionId: String): kotlinx.serialization.json.JsonArray? = catalogs[sessionId]

    /** Grupos que o próprio modo da sessão exige (fluxos internos contam com essas ferramentas sem pedir). */
    fun modeGroups(
        scriptOrApiBuilder: Boolean = false, section: Boolean = false, squadWorker: Boolean = false, connectorEdit: Boolean = false,
        connectorBuilder: Boolean = false, voice: Boolean = false, scheduled: Boolean = false, compacted: Boolean = false,
    ): List<String> = buildList {
        if (scriptOrApiBuilder) addAll(listOf("web_dev", "webapi_builder", "browser", "web_extra", "files_extra"))
        if (section) addAll(listOf("team", "pages", "plan", "files_extra", "memory"))
        if (squadWorker) addAll(listOf("files_extra", "browser", "web_extra", "web_dev", "plan"))
        if (connectorEdit) addAll(listOf("browser", "connector_builder"))
        if (connectorBuilder) addAll(listOf("web_extra", "files_extra"))
        if (voice) add("ui")
        if (scheduled) addAll(listOf("ui", "memory"))
        if (compacted) add("memory") // retomar pelas notas depois da compactação
    }.distinct()

    fun norm(s: String): String = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

    private fun words(s: String) = norm(s).split(Regex("[^a-z0-9]+")).filter { it.length >= 4 }.toSet()

    /** Gatilhos curtos ("dom", "sol") só valem como palavra inteira — "domingo" não ativa devtools. */
    private fun hit(q: String, t: String): Boolean {
        val k = t.trim()
        return if (k.length <= 4) Regex("(?<![a-z0-9])" + Regex.escape(k) + "(?![a-z0-9])").containsMatchIn(q) else q.contains(t)
    }

    fun plan(i: Input): Plan {
        val all = GROUPS.keys
        val allowed = i.allowedGroups?.plus("core") ?: all
        val q = " " + norm(i.query) + " "
        val sticky = loadedFor(i.sessionId)
        val publicMarketResearch = listOf("polymarket", "mercado preditivo", "prediction market").any { hit(q, it) }
        val solanaWalletAction = listOf("solana", "sol ", "saldo", "transfer", "swap", "jupiter", "token", "day trade", "daytrade", "liquidez").any { hit(q, it) }
        val groups = LinkedHashSet<String>().apply { add("core") }
        for (g in all) {
            if (g == "core" || g !in allowed) continue
            val byWord = TRIGGERS[g].orEmpty().any { hit(q, it) } &&
                !(g == "wallet" && publicMarketResearch && !solanaWalletAction)
            val byUse = i.usedTools.any { GROUP_OF[it] == g }
            val byLoad = g in sticky
            val byBuilder = g == "connector_builder" && i.builder
            // Plano criado: complete_step passa a ser necessário.
            val byPlan = g == "plan" && "update_plan" in i.usedTools
            if (byWord || byUse || byLoad || byBuilder || byPlan) groups.add(g)
        }
        // Conectores: nome/id/descrição batem com o pedido, já usados, ou carregados.
        val qWords = words(i.query)
        val usedConn = i.usedTools.filter { it.startsWith("uic_") }.map { it.removePrefix("uic_") }
        // "Use o conector…" sem dizer qual: todos os conectores entram (são poucos) e o modelo escolhe no 1º passo.
        val useConnector = ConnectorRouting.wantsToUseConnector(q)
        val conns = i.connectors.filter { (id, nd) ->
            useConnector ||
            run {
            val nameHit = q.contains(" " + norm(id)) || norm(nd.first).split(Regex("\\s+")).filter { it.length >= 3 }.any { q.contains(it) }
            val descHit = words(nd.first + " " + nd.second).intersect(qWords).size >= 2
            nameHit || descHit || usedConn.any { it.startsWith(id + "_") } || "connector:$id" in sticky || id in sticky
            }
        }.keys
        // Pedido cita um app conectado (ou pede um conector): as ferramentas genéricas de conector também entram.
        if ("connectors" in allowed && (useConnector || conns.isNotEmpty())) groups.add("connectors")
        // Teto LRU: grupos do pedido atual (gatilho/modo/plano) e de ferramentas já usadas neste passo
        // são protegidos; o excedente sticky menos usado recentemente volta ao índice (recarregável).
        val protectedGroups = HashSet<String>().apply {
            add("core")
            for (g in groups) {
                val byWord = TRIGGERS[g].orEmpty().any { hit(q, it) } &&
                    !(g == "wallet" && publicMarketResearch && !solanaWalletAction)
                val byUse = i.usedTools.any { GROUP_OF[it] == g }
                if (byWord || byUse || (g == "connector_builder" && i.builder) || (g == "plan" && "update_plan" in i.usedTools)) add(g)
            }
            if (useConnector || conns.isNotEmpty()) add("connectors")
        }
        touch(i.sessionId, protectedGroups.filter { it in sticky })
        if (groups.size - 1 > MAX_GROUPS) {
            val order = loadedOrder[i.sessionId].orEmpty()
            val evictable = groups.filter { it !in protectedGroups }
                .sortedBy { g -> order.indexOf(g).let { if (it < 0) -1 else it } }
            val stickySet = loaded[i.sessionId]
            for (g in evictable) {
                if (groups.size - 1 <= MAX_GROUPS) break
                groups.remove(g)
                stickySet?.remove(g)
                loadedOrder[i.sessionId]?.let { synchronized(it) { it.remove(g) } }
            }
        }
        val usedMcp = i.usedTools.filter { it.startsWith("mcp_") }
        val mcp = i.mcpServers.filter { (pfx, name) ->
            useConnector || q.contains(norm(name)) || i.mcpKeywords[pfx].orEmpty().any { hit(q, it) } ||
                usedMcp.any { it.startsWith(pfx) } || "mcp:${pfx.removePrefix("mcp_")}" in sticky || pfx in sticky
        }.keys
        // Orçamento: o histórico consome o contexto; knowledge e memórias dividem a sobra.
        val free = (i.contextBudget - i.historyTokens).coerceAtLeast(0)
        val factor = when {
            free > i.contextBudget * 0.6 -> 1.0
            free > i.contextBudget * 0.3 -> 0.6
            else -> 0.35
        }
        return Plan(
            groups = groups,
            connectors = conns,
            mcp = mcp,
            hiddenGroups = (all - groups).filter { it in allowed },
            hiddenConnectors = (i.connectors.keys - conns).toList(),
            hiddenMcp = (i.mcpServers.keys - mcp).map { it.removePrefix("mcp_") },
            knowledgeChars = (4500 * factor).toInt(),
            memoryChars = (2400 * factor).toInt(),
            skillsShown = if (factor >= 1.0) 80 else 30,
        )
    }

    /**
     * Interpreta os nomes de tools_load: grupo nativo, "connector:<id>" ou "mcp:<servidor>".
     * Devolve (aceitos, desconhecidos).
     */
    fun resolveLoad(names: List<String>, connectorIds: Set<String>, mcpNames: Set<String>): Pair<List<String>, List<String>> {
        val ok = ArrayList<String>(); val bad = ArrayList<String>()
        for (raw in names) {
            val n = raw.trim().lowercase()
            when {
                n in GROUPS -> ok += n
                n.startsWith("connector:") && n.removePrefix("connector:") in connectorIds -> ok += n
                n in connectorIds -> ok += "connector:$n"
                n.startsWith("mcp:") && n.removePrefix("mcp:") in mcpNames -> ok += n
                n in mcpNames -> ok += "mcp:$n"
                else -> bad += raw
            }
        }
        return ok to bad
    }
}
