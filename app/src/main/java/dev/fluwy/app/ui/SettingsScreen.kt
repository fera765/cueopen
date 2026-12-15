package dev.fluwy.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import dev.fluwy.app.FluwyApp
import dev.fluwy.app.data.ThemeMode
import dev.fluwy.app.sandbox.Sandbox
import dev.fluwy.app.ui.theme.Fluwy
import dev.fluwy.app.ui.kit.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * Configurações no padrão Fluwy Kit (docs/design-system.md): cabeçalho de perfil e grupos curtos;
 * cada linha mostra o estado atual e abre uma subtela focada.
 */
@Composable
fun SettingsScreen(nav: NavController) {
    val app = FluwyApp.instance
    val st by app.store.state.collectAsStateWithLifecycle()
    val s = st.settings
    val c = Fluwy.c
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val agent = remember(st.agents) { app.store.generalAgent() }
    val providerName = dev.fluwy.app.llm.ProviderCatalog.byId(dev.fluwy.app.llm.ProviderCatalog.activeId(s))?.name ?: "Personalizado"
    val connected = st.connectors.count { it.connectedAt != null }
    val skills by app.skills.skills.collectAsState()
    val envCount = remember { dev.fluwy.app.vault.EnvVault(ctx).list().size }
    val np by dev.fluwy.app.notify.NotifyPrefs.state.collectAsStateWithLifecycle()
    val notifyOff = dev.fluwy.app.notify.NotifyRules.Kind.entries.count { it.key in np.disabled }
    val notifySummary = (if (notifyOff == 0) "Todas ativas" else "$notifyOff tipo(s) desligado(s)") + if (np.quietEnabled) " · silêncio %02d–%02d h".format(np.quietFrom, np.quietTo) else ""
    val approvalSummary = when {
        agent.confirmMode == "auto" -> "Autônomo" + if (agent.blockCategories.isNotEmpty()) " · ${agent.blockCategories.size} bloqueio(s)" else ""
        else -> "Pergunta em ${agent.confirmCategories.size} de 5 tipos" + if (agent.blockCategories.isNotEmpty()) " · ${agent.blockCategories.size} bloqueio(s)" else ""
    }
    Scaffold(containerColor = c.bg, topBar = { FluwyTopBar("Configurações", { nav.popBackStack() }) }) { pad ->
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(horizontal = KitSpace.screen, vertical = 4.dp)) {
            item {
                KitProfileHeader(s.userName.ifBlank { "Você" }, agent.name + " · tudo local no aparelho",
                    avatar = {
                        Box {
                            AgentFace(Color(agent.color), agent.face, 96.dp)
                            Box(Modifier.align(Alignment.TopEnd).size(30.dp).clip(CircleShape).background(c.surface2), contentAlignment = Alignment.Center) {
                                Icon(Icons.Rounded.Edit, "Trocar avatar", Modifier.size(16.dp), tint = c.ink)
                            }
                        }
                    }) { nav.navigate("settings/avatar") }
            }
            item { KitHeader("Conta") }
            item {
                KitGroup {
                    KitRow("Sobre você", Icons.Rounded.Person, KitHue.Blue, s.userName.ifBlank { "Defina como o agente te chama" }) { nav.navigate("settings/about") }
                    KitRow("Avatar do agente", Icons.Rounded.Face, KitHue.Pink, "Mascote e cor de ${agent.name}") { nav.navigate("settings/avatar") }
                    KitRow("Agente", Icons.Rounded.SmartToy, KitHue.Teal, agent.name + " · instruções, modelo e autonomia") { nav.navigate("settings/agent") }
                    KitRow("IA e uso", Icons.Rounded.Insights, KitHue.Indigo, "$providerName · passos ilimitados") { nav.navigate("settings/ai") }
                }
            }
            item { KitHeader("Ferramentas dos agentes") }
            item {
                KitGroup {
                    KitRow("Conectores e MCPs", Icons.Rounded.Cable, KitHue.Teal, if (connected > 0) "$connected conectado(s)" else "Conecte seus apps") { nav.navigate("connectors") }
                    KitRow("Skills", Icons.Rounded.AutoAwesome, KitHue.Violet, "${skills.count { it.enabled }} ativa(s)") { nav.navigate("skills") }
                    KitRow("Cofre", Icons.Rounded.Key, KitHue.Slate, if (envCount > 0) "$envCount variável(is) · cartões e Pix" else "Chaves, .env, cartões e Pix") { nav.navigate("vault") }
                    KitRow("Canais de envio", Icons.AutoMirrored.Rounded.Send, KitHue.Blue, "Telegram, Discord, Slack e WhatsApp") { nav.navigate("channels") }
                    KitRow("Computador", Icons.Rounded.Computer, KitHue.Slate, "Linux, terminal e arquivos") { nav.navigate("settings/device") }
                }
            }
            item { KitHeader("Inteligência") }
            item {
                KitGroup {
                    KitRow("Memória", Icons.Rounded.Psychology, KitHue.Violet, "${st.memories.size} itens") { nav.navigate("memory") }
                    KitRow("Aprendizado", Icons.Rounded.School, KitHue.Amber, "Lições e taxa de sucesso por ferramenta") { nav.navigate("settings/learning") }
                    KitRow("Evolução", Icons.Rounded.TrendingUp, KitHue.Green, "Mudanças da camada evolutiva") { nav.navigate("settings/evolution") }
                    KitRow("Prompts", Icons.Rounded.EditNote, KitHue.Brown, "Textos enviados aos modelos") { nav.navigate("prompts") }
                }
            }
            item { KitHeader("Preferências") }
            item {
                KitGroup {
                    KitRow("Aparência", Icons.Rounded.Palette, KitHue.Pink, themeLabel(s.theme) + " · ícone do app") { nav.navigate("settings/appearance") }
                    KitRow("Voz e assistente", Icons.Rounded.RecordVoiceOver, KitHue.Orange, "Voz do app e gesto do Android") { nav.navigate("settings/voice") }
                    KitRow("Notificações", Icons.Rounded.Notifications, KitHue.Red, notifySummary) { nav.navigate("settings/notifications") }
                    KitRow("Aprovações", Icons.Rounded.VerifiedUser, KitHue.Orange, approvalSummary) { nav.navigate("settings/approvals") }
                }
            }
            item { KitHeader("Sistema") }
            item {
                KitGroup {
                    KitRow("Carteira", Icons.Rounded.AccountBalanceWallet, KitHue.Violet, "Solana local") { nav.navigate("wallet") }
                    KitRow("Rede e proxy", Icons.Rounded.SettingsEthernet, KitHue.Blue, "Proxy, downloads e APIs externas") { nav.navigate("settings/network") }
                    KitRow("Diagnóstico", Icons.Rounded.BugReport, KitHue.Amber, "Logs, último erro e exportação") { nav.navigate("settings/diagnostics") }
                    KitRow("Dados e backup", Icons.Rounded.Backup, KitHue.Green, "Exportar, importar e limpar") { nav.navigate("settings/data") }
                }
            }
            item {
                Spacer(Modifier.height(18.dp))
                KitGroup { KitRow("Atualização", Icons.Rounded.SystemUpdate, KitHue.Green, "Enviar pacote .zip de melhorias (sem reinstalar o APK)") { nav.navigate("settings/update") } }
                Spacer(Modifier.height(18.dp))
                KitGroup { KitRow("Sair do app", Icons.AutoMirrored.Rounded.Logout, danger = true, sub = "Para agentes, agendas e terminal até abrir de novo") {
                    (ctx as? android.app.Activity)?.let { dev.fluwy.app.AppExit.exit(it) }
                } }
                Text("Fluwy Bot · sem login, tudo local no seu aparelho.", fontSize = 12.sp, color = c.ink3,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
    }
}

internal fun themeLabel(t: ThemeMode) = when (t) { ThemeMode.SYSTEM -> "Tema do sistema"; ThemeMode.LIGHT -> "Claro"; ThemeMode.DARK -> "Escuro" }

/** Moldura comum das subtelas de configuração. */
@Composable
internal fun SettingsPage(nav: NavController, title: String, content: @Composable ColumnScope.() -> Unit) {
    val c = Fluwy.c
    Scaffold(containerColor = c.bg, topBar = { FluwyTopBar(title, { nav.popBackStack() }) }) { pad ->
        Column(Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = KitSpace.screen).padding(bottom = 32.dp), content = content)
    }
}

@Composable
fun SettingsAboutScreen(nav: NavController) = SettingsPage(nav, "Sobre você") {
    val app = FluwyApp.instance
    val s by app.store.state.map { it.settings }.collectAsStateWithLifecycle(app.store.state.value.settings)
    KitHeader("Nome")
    FluwyField(s.userName, { v -> app.store.updateSettings { it.copy(userName = v) } }, "Como o agente te chama")
    KitNote("Usado nas respostas e no cabeçalho das Configurações. Fica só no aparelho.")
}

@Composable
fun SettingsAiScreen(nav: NavController) = SettingsPage(nav, "IA e uso") {
    val app = FluwyApp.instance
    val c = Fluwy.c
    val s by app.store.state.map { it.settings }.collectAsStateWithLifecycle(app.store.state.value.settings)
    KitHeader("Modelos")
    KitGroup {
        KitRow("Provedores", Icons.Rounded.Hub, KitHue.Indigo, "Ativo: " + (dev.fluwy.app.llm.ProviderCatalog.byId(dev.fluwy.app.llm.ProviderCatalog.activeId(s))?.name ?: "Personalizado") +
            " · " + (s.savedProviders.count { it.value.getOrNull(0).orEmpty().isNotBlank() } + if (s.apiKey.isNotBlank()) 1 else 0) + " com chave", chevron = true) { nav.navigate("providers") }
        KitRow("Uso e limites", Icons.Rounded.Insights, KitHue.Blue, "Chamadas e tokens por modelo", chevron = true) { nav.navigate("usage") }
        KitToggle("Desativar thinking", s.disableThinking, Icons.Rounded.Bolt, KitHue.Amber, "Sem raciocínio estendido: respostas mais rápidas") { v -> app.store.updateSettings { it.copy(disableThinking = v) } }
    }
    KitHeader("Execução")
    KitGroup {
        KitToggle("Modo persistente (continua sozinho)", s.persistentMode, Icons.Rounded.Bolt, KitHue.Green,
            "O Fluwy retoma automaticamente após limites/erros recuperáveis (teto do plano, provedor instável), sem precisar clicar continuar. Respeita o teto absoluto de segurança.") { v -> app.store.updateSettings { it.copy(persistentMode = v) } }
        KitBlock {
            Row { Text("Passos por execução", Modifier.weight(1f), fontWeight = FontWeight.Medium); Text("Ilimitado", color = c.ink3) }
            Text("Sem teto de passos: o agente vai até concluir a tarefa. O que evita desperdício são os guardas de loop (repetição sem progresso) e o orçamento de tokens, não um limite de passos.", fontSize = 12.sp, color = c.ink2)
        }
        KitBlock {
            Row { Text("Contexto antes de compactar", Modifier.weight(1f), fontWeight = FontWeight.Medium); Text("${s.contextBudget / 1000}k tokens", color = c.ink3) }
            Slider(s.contextBudget.toFloat(), { v -> app.store.updateSettings { it.copy(contextBudget = (v / 1000).toInt() * 1000) } }, valueRange = 8000f..120000f,
                colors = SliderDefaults.colors(thumbColor = c.ink, activeTrackColor = c.ink))
        }
        KitBlock { WorkerLimitsSettings(s) }
    }
}

@Composable
fun SettingsVoiceScreen(nav: NavController) = SettingsPage(nav, "Voz e assistente") {
    KitHeader("Assistente do Android")
    AssistantDefaultRoleLink(nav.context)
    KitHeader("Voz do app")
    VoiceSettingsSection()
}

@Composable
fun SettingsDeviceScreen(nav: NavController) = SettingsPage(nav, "Computador") {
    KitHeader("Linux")
    KitGroup {
        KitRow("Sandbox Linux", Icons.Rounded.Computer, KitHue.Slate, "Instalar, pacotes, reinstalar", chevron = true) { nav.navigate("sandbox") }
        KitRow("Terminal", Icons.Rounded.Terminal, KitHue.Slate, "Shell interativo no Alpine", chevron = true) { nav.navigate("terminal") }
        KitRow("Arquivos", Icons.Rounded.FolderOpen, KitHue.Orange, "/root no sandbox", chevron = true) { nav.navigate("files") }
    }
    KitHeader("Aparelho")
    var bankGuard by remember { mutableStateOf(dev.fluwy.app.device.BankApps.autoOff(nav.context)) }
    KitGroup {
        KitToggle("Proteger apps de banco", bankGuard, Icons.Rounded.AccountBalance, KitHue.Green,
            "Desliga a acessibilidade do Fluwy ao abrir app de banco (Nubank e outros recusam abrir com ela ligada)") {
            bankGuard = it; dev.fluwy.app.device.BankApps.setAutoOff(nav.context, it)
        }
    }
}

@Composable
fun SettingsNetworkScreen(nav: NavController) = SettingsPage(nav, "Rede e proxy") {
    KitHeader("Rede")
    KitGroup { KitRow("Proxy", Icons.Rounded.SettingsEthernet, KitHue.Blue, "Perfis para Browser, Terminal e Agent/API", chevron = true) { nav.navigate("proxy") } }
    KitGroup { KitRow("Proxy · Pool", Icons.Rounded.Dns, KitHue.Green, "Pool de proxies (via API Hub), validação, rotativo/estático", chevron = true) { nav.navigate("proxy/pool") } }
    KitHeader("Browser")
    run {
        val app = FluwyApp.instance
        val st by app.store.state.collectAsStateWithLifecycle()
        val c = Fluwy.c
        KitGroup {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Silenciar áudio do browser", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = c.ink)
                    Text("Vídeos e músicas que os agentes abrem não tocam som. Desligue só se quiser ouvir o áudio.", fontSize = 12.sp, color = c.ink2)
                }
                Switch(checked = st.settings.browserMuted, onCheckedChange = { on -> app.store.updateSettings { it.copy(browserMuted = on) } })
            }
        }
        KitGroup {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Brief proativo do Fluwy", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = c.ink)
                    Text("De tempos em tempos o Fluwy revisa suas conversas sozinho e te avisa o que concluiu, travou ou precisa da sua decisão.", fontSize = 12.sp, color = c.ink2)
                }
                Switch(checked = st.settings.proactiveBrief, onCheckedChange = { on -> app.store.updateSettings { it.copy(proactiveBrief = on) } })
            }
            if (st.settings.proactiveBrief) {
                Spacer(Modifier.height(8.dp))
                Text("A cada ${st.settings.proactiveBriefHours}h", fontSize = 13.sp, color = c.ink2)
                Slider(st.settings.proactiveBriefHours.toFloat(), { v -> app.store.updateSettings { it.copy(proactiveBriefHours = v.toInt().coerceIn(1, 72)) } }, valueRange = 1f..24f)
                Spacer(Modifier.height(8.dp))
                Text("Agir sozinho (só o que você liberar)", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = c.ink)
                Text(
                    "Sem nenhuma categoria ligada, o Fluwy só relata. Ligando, ele executa apenas ações de baixo risco e reversíveis da categoria, dentro do orçamento do dia, e registra o que fez. O resto vira proposta para a sua aprovação — ação irreversível nunca é executada sozinha.",
                    fontSize = 12.sp, color = c.ink2
                )
                dev.fluwy.app.agent.ProactiveMaestro.Category.entries.forEach { category ->
                    val soProp = category == dev.fluwy.app.agent.ProactiveMaestro.Category.PESQUISA
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(category.label, fontSize = 14.sp, color = c.ink)
                            if (soProp) Text(
                                "Pesquisa usa o modelo e gasta tokens, e não é reversível: mesmo ligada, o Fluwy só propõe e espera a sua aprovação.",
                                fontSize = 11.sp, color = c.ink3,
                            )
                        }
                        Switch(
                            checked = category.id in st.settings.proactiveAllowedCategories,
                            onCheckedChange = { on ->
                                app.store.updateSettings { s ->
                                    s.copy(proactiveAllowedCategories =
                                        if (on) (s.proactiveAllowedCategories + category.id).distinct()
                                        else s.proactiveAllowedCategories - category.id)
                                }
                            }
                        )
                    }
                }
                if (st.settings.proactiveAllowedCategories.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text("Até ${st.settings.proactiveMaxActionsPerDay} ação(ões) por dia", fontSize = 13.sp, color = c.ink2)
                    Slider(
                        st.settings.proactiveMaxActionsPerDay.toFloat(),
                        { v -> app.store.updateSettings { it.copy(proactiveMaxActionsPerDay = v.toInt().coerceIn(1, 10)) } },
                        valueRange = 1f..10f, steps = 8
                    )
                    Text("Até ${st.settings.proactiveMaxTokensPerDay / 1000} mil tokens por dia", fontSize = 13.sp, color = c.ink2)
                    Slider(
                        (st.settings.proactiveMaxTokensPerDay / 1000).toFloat(),
                        { v -> app.store.updateSettings { it.copy(proactiveMaxTokensPerDay = (v.toInt().coerceIn(10, 200)) * 1000L) } },
                        valueRange = 10f..200f, steps = 18
                    )
                }
            }
        }
    }
    KitHeader("Downloads do browser")
    dev.fluwy.app.ui.settings.BrowserDownloadSettings()
}

@Composable
fun SettingsDiagnosticsScreen(nav: NavController) = SettingsPage(nav, "Diagnóstico") {
    val c = Fluwy.c
    val scope = rememberCoroutineScope()
            var crash by remember { mutableStateOf<String?>(null) }
            var logBytes by remember { mutableLongStateOf(-1L) }
            var logTail by remember { mutableStateOf("") }
            var logRefresh by remember { mutableIntStateOf(0) }
            val diagnosticContext = remember(nav) { nav.context.applicationContext }
            LaunchedEffect(logRefresh) {
                val diagnosticSnapshot = withContext(Dispatchers.IO) {
                    val crashText = dev.fluwy.app.diag.ErrorLog.lastCrashFile(diagnosticContext).takeIf { it.exists() }?.readText()
                    val bytes = dev.fluwy.app.diag.ErrorLog.sizeBytes(diagnosticContext)
                    val tail = dev.fluwy.app.diag.ErrorLog.readAll(diagnosticContext).takeLast(2500)
                    Triple(crashText, bytes, tail)
                }
                crash = diagnosticSnapshot.first
                logBytes = diagnosticSnapshot.second
                logTail = diagnosticSnapshot.third
            }
            val lastCrash = crash
            if (lastCrash != null) {
                KitHeader("Último erro")
                Text(lastCrash.take(3000), Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0xFF0F1115)).padding(12.dp),
                    color = Color(0xFFFF8A8A), fontFamily = FontFamily.Monospace, fontSize = 10.sp)
            }
            KitHeader("Logs")
            SettingsLink(Icons.Rounded.BugReport, "Logs de erro", "Ver, filtrar e copiar as falhas registradas") { nav.navigate("error_logs") }
            Text(
                "Registra as FALHAS e a ATIVIDADE do app: cada ferramenta executada (argumentos, status, tempo e resultado), cada chamada de Web API do API Hub (URL, etapa, tempo), cada chamada ao modelo, além de conectores, hub, Linux, browser e crashes — com um resumo de falhas por ferramenta. O texto das conversas não entra. Baixe o diagnóstico completo e envie aqui no Claude para eu corrigir.",
                fontSize = 12.sp, color = c.ink2
            )
            if (logBytes < 0L) {
                FluwyCard { Text("Carregando logs…", color = c.ink2, fontSize = 13.sp) }
            } else {
                if (logBytes == 0L) FluwyCard { Text("Nenhum erro registrado até agora. O diagnóstico completo ainda inclui conectores, hub e Linux.", color = c.ink2, fontSize = 13.sp) }
                else {
                    Text("${logBytes / 1024 + 1} KB registrados", fontSize = 12.sp, color = c.ink3)
                    if (logTail.isNotBlank()) Text(
                        logTail, Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0xFF0F1115)).padding(12.dp),
                        color = Color(0xFFFFB38A), fontFamily = FontFamily.Monospace, fontSize = 10.sp
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(modifier = Modifier.weight(1f), onClick = {
                        runCatching {
                            val f = dev.fluwy.app.diag.ErrorLog.exportAll(nav.context)
                            val uri = androidx.core.content.FileProvider.getUriForFile(nav.context, nav.context.packageName + ".files", f)
                            val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(android.content.Intent.EXTRA_STREAM, uri)
                                putExtra(android.content.Intent.EXTRA_SUBJECT, "Fluwy Bot — diagnóstico completo")
                                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            nav.context.startActivity(android.content.Intent.createChooser(send, "Baixar / enviar log de erros").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                    }) { Icon(Icons.Rounded.Download, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Baixar / enviar") }
                    OutlinedButton(modifier = Modifier.weight(1f), onClick = {
                        val context = nav.context.applicationContext
                        scope.launch {
                            val text = withContext(Dispatchers.IO) { dev.fluwy.app.diag.ErrorLog.exportAll(context).readText() }
                            val clip = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                            clip.setPrimaryClip(android.content.ClipData.newPlainText("Fluwy Bot log de erros", text))
                        }
                    }) { Icon(Icons.Rounded.ContentCopy, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Copiar") }
                }
            }
            if (logBytes >= 0L && (logBytes > 0L || lastCrash != null)) TextButton(onClick = {
                val context = nav.context.applicationContext
                scope.launch {
                    withContext(Dispatchers.IO) { dev.fluwy.app.diag.ErrorLog.clear(context) }
                    logRefresh++
                }
            }) {
                Text("Limpar logs e último erro", color = c.err)
            }
            KitHeader("Exportar conversas")
            Text("JSON completo da interação dos chats — mensagens, chamadas de ferramenta, resultados, schemas das funções, agentes e times de build — para enviar e rastrear falhas. Não inclui chaves de API, cofre, carteira nem logins.",
                fontSize = 12.sp, color = c.ink2)
            OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = {
                val context = nav.context
                scope.launch {
                    runCatching {
                        val f = withContext(Dispatchers.IO) { dev.fluwy.app.diag.ChatDataExport.export(context) }
                        val uri = androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".files", f)
                        val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                            type = "application/json"
                            putExtra(android.content.Intent.EXTRA_STREAM, uri)
                            putExtra(android.content.Intent.EXTRA_SUBJECT, "Fluwy Bot — dados dos chats")
                            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(android.content.Intent.createChooser(send, "Baixar / enviar dados").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                }
            }) { Icon(Icons.Rounded.Download, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Baixar dados (JSON)") }
}

@Composable
fun SettingsDataScreen(nav: NavController) = SettingsPage(nav, "Dados e backup") {
    val app = FluwyApp.instance
    val c = Fluwy.c
    var confirmClear by remember { mutableStateOf(false) }
    KitHeader("Backup")
    DataTransferSection(nav)
    KitHeader("Limpeza")
    KitGroup { KitRow("Apagar todas as tarefas", Icons.Rounded.DeleteSweep, danger = true, sub = "Agents, skills e knowledge são mantidos") { confirmClear = true } }
    if (confirmClear) AlertDialog(onDismissRequest = { confirmClear = false }, title = { Text("Apagar tarefas?") },
        text = { Text("Remove o histórico de todas as tarefas. Arquivos do workspace continuam em /root/workspace.") },
        confirmButton = { TextButton({ app.store.update { it.copy(sessions = emptyList()) }; confirmClear = false }) { Text("Apagar", color = c.err) } },
        dismissButton = { TextButton({ confirmClear = false }) { Text("Cancelar") } })
}

@Composable
internal fun AssistantDefaultRoleLink(context: android.content.Context) {
    var refresh by remember { mutableIntStateOf(0) }
    val active = remember(refresh) { dev.fluwy.app.assistant.AndroidAssistantRole.isDefaultAssistant(context) }
    val roleHeld = remember(refresh) { dev.fluwy.app.assistant.AndroidAssistantRole.isRoleHeld(context) }
    val roleRequestAvailable = remember(refresh) { dev.fluwy.app.assistant.AndroidAssistantRole.isRoleRequestAvailable(context) }
    var showSetupHelp by remember { mutableStateOf(false) }
    var setupFeedback by remember { mutableStateOf<String?>(null) }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) refresh++
        }
        lifecycle.lifecycle.addObserver(observer)
        onDispose { lifecycle.lifecycle.removeObserver(observer) }
    }
    val roleLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        refresh++
        val nowActive = dev.fluwy.app.assistant.AndroidAssistantRole.isDefaultAssistant(context)
        val nowRoleHeld = dev.fluwy.app.assistant.AndroidAssistantRole.isRoleHeld(context)
        setupFeedback = when {
            nowActive -> "O Android confirmou Fluwy como assistente ativo."
            nowRoleHeld -> "Fluwy foi selecionado, mas o serviço ainda não confirmou atividade. Se a invocação falhar, consulte Configurações > Logs de erros."
            // A tela de Configurações sempre volta como "cancelada": o que vale é o estado real.
            else -> "Fluwy ainda não é o assistente. Na tela do Android, toque em \"Assistente digital padrão\" (ou \"App assistente\") e escolha Fluwy. Toque de novo aqui se precisar."
        }
    }
    SettingsLink(
        icon = Icons.Rounded.RecordVoiceOver,
        title = when {
            active -> "Fluwy é o assistente ativo"
            roleHeld -> "Fluwy está selecionado, mas inativo"
            else -> "Definir Fluwy como assistente"
        },
        sub = if (active)
            "Use o gesto do Android. Se a sessão não abrir, consulte Configurações > Logs de erros. O conteúdo só segue para um rascunho quando você tocar em Continuar."
        else if (roleHeld)
            "O papel foi concedido, mas o VoiceInteractionService ainda não está ativo. Toque para reabrir as opções do sistema e conferir."
        else if (roleRequestAvailable)
            "Abre a tela do Android: toque em \"Assistente digital padrão\" e escolha Fluwy. Depois, segure o botão home (ou deslize do canto) para chamar o Fluwy."
        else
            "Toque para abrir as opções do sistema. Se necessário, escolha Apps padrão > Assistente digital; a disponibilidade depende do Android/fabricante.",
        tint = Fluwy.c.accent,
    ) {
        setupFeedback = null
        var launched = false
        for (intent in dev.fluwy.app.assistant.AndroidAssistantRole.requestIntents(context)) {
            val launch = runCatching { roleLauncher.launch(intent) }
            if (launch.isSuccess) {
                launched = true
                break
            }
            runCatching {
                dev.fluwy.app.diag.ErrorLog.log(
                    "assistant",
                    "Falha ao abrir opções de assistente (${launch.exceptionOrNull()?.javaClass?.simpleName ?: "erro desconhecido"}).",
                )
            }
        }
        if (!launched) {
            setupFeedback = "Não foi possível abrir o seletor de assistente neste dispositivo."
            showSetupHelp = true
        }
    }
    setupFeedback?.let {
        Text(it, Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 8.dp), fontSize = 12.sp, color = Fluwy.c.ink2)
    }
    if (showSetupHelp) AlertDialog(
        onDismissRequest = { showSetupHelp = false },
        title = { Text("Como ativar o assistente") },
        text = { Text("Este Android não disponibilizou a seleção direta. Nas Configurações, tente Apps > Apps padrão > Assistente digital. A seleção só é aplicada quando você confirma no sistema; alguns fabricantes podem não oferecer esse recurso para apps de terceiros.") },
        confirmButton = {
            TextButton(onClick = {
                showSetupHelp = false
                dev.fluwy.app.assistant.AndroidAssistantRole.generalSettingsIntent(context)?.let { intent ->
                    val started = runCatching { roleLauncher.launch(intent); true }.getOrDefault(false)
                    if (!started) showSetupHelp = true
                } ?: run { showSetupHelp = true }
            }) { Text("Abrir Configurações") }
        },
        dismissButton = { TextButton(onClick = { showSetupHelp = false }) { Text("Fechar") } },
    )
}

/** Atalho isolado no padrão do Kit (grupo de uma linha). Telas novas: use KitGroup + KitRow direto. */
@Composable
internal fun SettingsLink(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, sub: String, tint: Color = Fluwy.c.ink, onClick: () -> Unit) {
    val c = Fluwy.c
    dev.fluwy.app.ui.kit.KitGroup {
        dev.fluwy.app.ui.kit.KitRow(title, icon, dev.fluwy.app.ui.kit.KitHue.of(title), sub, danger = tint == c.err, chevron = true, onClick = onClick)
    }
}
