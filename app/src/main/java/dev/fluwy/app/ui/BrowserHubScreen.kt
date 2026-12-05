package dev.fluwy.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import dev.fluwy.app.FluwyApp
import dev.fluwy.app.browser.BrowserFeatures
import dev.fluwy.app.browser.BrowserHost
import dev.fluwy.app.browser.BrowserPolicies
import dev.fluwy.app.data.AgentProfile
import dev.fluwy.app.data.BrowserLogin
import dev.fluwy.app.data.UserScript
import dev.fluwy.app.ui.theme.Fluwy
import kotlinx.coroutines.launch

private fun ago(t: Long?): String {
    if (t == null) return "nunca"
    val m = (System.currentTimeMillis() - t) / 60_000
    return when { m < 1 -> "agora"; m < 60 -> "há $m min"; m < 1440 -> "há ${m / 60} h"; else -> "há ${m / 1440} d" }
}

/** Seção Browser: browsers dos agentes, sessões de login globais, User Scripts e configurações. */
@Composable
fun BrowserHubScreen(nav: NavController) {
    val c = Fluwy.c
    var tab by remember { mutableIntStateOf(0) }
    val tabs = listOf("Browsers", "Sessões", "API Hub", "Scripts", "Configurações")
    Scaffold(containerColor = c.bg, topBar = { FluwyTopBar("Browser", { nav.popBackStack() }) }) { pad ->
        Column(Modifier.padding(pad)) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                tabs.forEachIndexed { i, t -> Chip(t, selected = tab == i) { tab = i } }
            }
            when (tab) {
                0 -> AgentBrowsersTab(nav)
                1 -> LoginsTab(nav)
                2 -> WebApiHubTab(nav)
                3 -> UserScriptsTab(nav)
                else -> BrowserSettingsTab()
            }
        }
    }
}

@Composable
private fun AgentBrowsersTab(nav: NavController) {
    val app = FluwyApp.instance
    val st by app.store.state.collectAsStateWithLifecycle()
    val c = Fluwy.c
    val open = remember(st.sessions.size) { app.openBrowsers().filterKeys { it != BrowserFeatures.LOGIN_BROWSER_KEY && !dev.fluwy.app.browser.WebApiPool.isPoolKey(it) && it != dev.fluwy.app.browser.WebApiRunner.WA_KEY && it != dev.fluwy.app.lince.LinceRender.KEY } }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Text("Cada chat/agente tem o PRÓPRIO browser (abas, histórico e estado independentes). Só as sessões de login e os User Scripts abaixo são globais, e cada um respeita os agentes autorizados.",
                fontSize = 13.sp, color = c.ink2, lineHeight = 18.sp)
        }
        if (open.isEmpty()) item { EmptyState(Icons.Rounded.Language, "Nenhum browser aberto", "Os browsers aparecem aqui quando um agente navega.") }
        items(open.entries.toList(), key = { it.key }) { (sid, host) ->
            val ui by host.ui.collectAsStateWithLifecycle()
            val s = st.sessions.firstOrNull { it.id == sid }
            val agent = s?.agentId?.let { id -> st.agents.firstOrNull { it.id == id } }
            FluwyCard(onClick = { nav.navigate("computer/$sid?tab=browser") }) {
                Text(agent?.name ?: s?.title ?: "Chat", fontWeight = FontWeight.SemiBold, color = c.ink)
                Text(ui.url.ifBlank { "(sem página)" }, fontSize = 12.sp, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis, fontFamily = FontFamily.Monospace)
                if (ui.loading) Text("carregando…", fontSize = 11.sp, color = c.accent)
            }
        }
    }
}

@Composable
private fun LoginsTab(nav: NavController) {
    val app = FluwyApp.instance
    val st by app.store.state.collectAsStateWithLifecycle()
    val c = Fluwy.c
    val scope = rememberCoroutineScope()
    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<BrowserLogin?>(null) }
    var counts by remember { mutableStateOf(mapOf<String, Int>()) }
    // Estado real: confere os cookies do perfil para cada sessão ao abrir a aba.
    LaunchedEffect(st.browserLogins.map { it.id to it.status }) {
        counts = st.browserLogins.associate { it.id to BrowserFeatures.cookieCount(it.domain) }
        st.browserLogins.forEach { l ->
            val n = counts[l.id] ?: 0
            val status = if (l.status == "revoked") "revoked" else if (n > 0) "active" else "expired"
            if (status != l.status || l.lastVerifiedAt == null || System.currentTimeMillis() - (l.lastVerifiedAt) > 60_000)
                app.store.editBrowserLogin(l.id) { it.copy(status = status, lastVerifiedAt = System.currentTimeMillis()) }
        }
    }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Text("Faça login uma vez num site e salve a sessão: os agentes autorizados entram já logados, cada um no próprio browser. A senha nunca passa pela IA nem fica salva pelo app.",
                fontSize = 13.sp, color = c.ink2, lineHeight = 18.sp)
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton("Adicionar sessão", Icons.Rounded.Add) { adding = true }
                if (st.browserLogins.isNotEmpty()) PillButton("Sair de todas", Icons.Rounded.Logout) {
                    scope.launch { st.browserLogins.forEach { l -> BrowserFeatures.revoke(l.domain); app.store.editBrowserLogin(l.id) { it.copy(status = "revoked") } } }
                }
            }
        }
        if (st.browserLogins.isEmpty()) item { EmptyState(Icons.Rounded.Key, "Nenhuma sessão salva", "Toque em Adicionar sessão, informe o site e entre na sua conta.") }
        items(st.browserLogins, key = { it.id }) { l ->
            val n = counts[l.id]
            FluwyCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(l.name, fontWeight = FontWeight.SemiBold, color = c.ink)
                        Text(l.domain, fontSize = 12.sp, color = c.ink3, fontFamily = FontFamily.Monospace)
                    }
                    val (label, color) = when (l.status) {
                        "active" -> "ativa" to c.ok
                        "revoked" -> "revogada" to c.ink3
                        else -> "expirada" to c.accent
                    }
                    Box(Modifier.clip(CircleShape).background(c.surface2).padding(horizontal = 10.dp, vertical = 4.dp)) { Text(label, fontSize = 11.sp, color = color) }
                }
                Spacer(Modifier.height(6.dp))
                val agents = if (l.allowedAgentIds.isEmpty()) "todos os agentes" else l.allowedAgentIds.mapNotNull { id -> st.agents.firstOrNull { it.id == id }?.name }.joinToString()
                Text("Cookies no perfil: ${n ?: "…"} · usada ${l.useCount}× · último uso ${ago(l.lastUsedAt)}", fontSize = 12.sp, color = c.ink2)
                Text("Pode usar: $agents", fontSize = 12.sp, color = c.ink2)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton({ nav.navigate("browserlogin/${l.id}") }) { Text(if (l.status == "active") "Abrir/atualizar login" else "Entrar de novo") }
                    TextButton({ editing = l }) { Text("Editar") }
                    if (l.status != "revoked") TextButton({ scope.launch { BrowserFeatures.revoke(l.domain); app.store.editBrowserLogin(l.id) { it.copy(status = "revoked") } } }) { Text("Revogar") }
                    TextButton({ scope.launch { BrowserFeatures.revoke(l.domain); app.store.deleteBrowserLogin(l.id) } }) { Text("Excluir", color = c.accent) }
                }
            }
        }
        item { Spacer(Modifier.height(40.dp)) }
    }
    if (adding) LoginEditDialog(null, st.agents, onDismiss = { adding = false }) { saved ->
        adding = false
        app.store.upsertBrowserLogin(saved)
        nav.navigate("browserlogin/${saved.id}")
    }
    editing?.let { e -> LoginEditDialog(e, st.agents, onDismiss = { editing = null }) { saved -> editing = null; app.store.upsertBrowserLogin(saved) } }
}

@Composable
private fun AgentPicker(agents: List<AgentProfile>, selected: List<String>, onChange: (List<String>) -> Unit) {
    val c = Fluwy.c
    Text("Agentes que podem usar (nenhum marcado = todos):", fontSize = 12.sp, color = c.ink2)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        agents.forEach { a ->
            Chip(a.name, selected = a.id in selected) { onChange(if (a.id in selected) selected - a.id else selected + a.id) }
        }
    }
}

@Composable
private fun LoginEditDialog(existing: BrowserLogin?, agents: List<AgentProfile>, onDismiss: () -> Unit, onSave: (BrowserLogin) -> Unit) {
    var name by remember { mutableStateOf(existing?.name.orEmpty()) }
    var url by remember { mutableStateOf(existing?.url ?: "https://") }
    var allowed by remember { mutableStateOf(existing?.allowedAgentIds.orEmpty()) }
    val domain = BrowserPolicies.normalizeDomain(url)
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "Nova sessão de login" else "Editar sessão") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Nome (ex.: Facebook da loja)") }, singleLine = true)
                OutlinedTextField(url, { url = it }, label = { Text("Endereço do site") }, singleLine = true, enabled = existing == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                if (url.length > 8 && domain.isEmpty()) Text("Endereço inválido", color = Fluwy.c.accent, fontSize = 12.sp)
                AgentPicker(agents, allowed) { allowed = it }
            }
        },
        confirmButton = {
            TextButton({
                onSave((existing ?: BrowserLogin(name = name, url = url.trim(), domain = domain)).copy(name = name.trim().ifBlank { domain }, allowedAgentIds = allowed))
            }, enabled = domain.isNotEmpty() && !domain.startsWith("*.")) { Text(if (existing == null) "Abrir e fazer login" else "Salvar") }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancelar") } })
}

/** Browser de login: o usuário entra na conta manualmente; o app só confere os cookies e salva os metadados. */
@Composable
fun BrowserLoginScreen(nav: NavController, loginId: String, returnSession: String? = null) {
    val app = FluwyApp.instance
    val st by app.store.state.collectAsStateWithLifecycle()
    val c = Fluwy.c
    val login = st.browserLogins.firstOrNull { it.id == loginId }
    val scope = rememberCoroutineScope()
    var msg by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(loginId) { login?.let { runCatching { app.browserFor(BrowserFeatures.LOGIN_BROWSER_KEY).navigate(it.url) } } }
    Scaffold(containerColor = c.bg, topBar = {
        FluwyTopBar(login?.name ?: "Login", { nav.popBackStack() }) {
            TextButton({
                val l = login ?: return@TextButton
                scope.launch {
                    val n = BrowserFeatures.cookieCount(l.domain)
                    if (n == 0) msg = "Nenhum cookie de ${l.domain} encontrado. Termine o login e tente de novo."
                    else {
                        app.store.editBrowserLogin(l.id) { it.copy(status = "active", lastVerifiedAt = System.currentTimeMillis()) }
                        // Veio de um pedido do agente: a tarefa continua sozinha (como o Manus depois do takeover).
                        returnSession?.let { sid -> app.agent.onUserLoggedIn(sid, l.domain) }
                        nav.popBackStack()
                    }
                }
            }) { Text("Salvar sessão", color = c.accent, fontWeight = FontWeight.SemiBold) }
        }
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            Text("Entre na sua conta normalmente e toque em Salvar sessão. A senha fica só neste site; o app guarda apenas que a sessão existe.",
                fontSize = 12.sp, color = c.ink2, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            msg?.let { Text(it, fontSize = 12.sp, color = c.accent, modifier = Modifier.padding(horizontal = 16.dp)) }
            if (login == null) EmptyState(Icons.Rounded.Key, "Sessão não encontrada", "Ela pode ter sido excluída.")
            else Box(Modifier.weight(1f)) { BrowserPane(BrowserFeatures.LOGIN_BROWSER_KEY) }
        }
    }
}

@Composable
private fun UserScriptsTab(nav: NavController) {
    val app = FluwyApp.instance
    val st by app.store.state.collectAsStateWithLifecycle()
    val c = Fluwy.c
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<UserScript?>(null) }
    var menu by remember { mutableStateOf(false) }
    var pasting by remember { mutableStateOf(false) }
    var aiDialog by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    fun install(code: String, source: String) = scope.launch {
        val r = dev.fluwy.app.browser.UserScriptInstaller.install(code, source)
        notice = r.error?.let { "Não instalado: $it" } ?: "${if (r.updated) "Atualizado" else "Instalado"}: ${r.script?.name} ${r.script?.version.orEmpty()}"
    }
    // Importar arquivo .js (Storage Access Framework): lê o texto e instala direto.
    val picker = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val text = runCatching { ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() } }.getOrNull()
            if (text == null) notice = "Não consegui ler o arquivo." else install(text, "arquivo")
        }
    }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Text("Padrão Tampermonkey: nome, versão e sites saem do cabeçalho // ==UserScript== (@name, @version, @match). Rodam sozinhos nos browsers dos agentes, uma vez por página; 3 erros seguidos desligam o script.",
                fontSize = 13.sp, color = c.ink2, lineHeight = 18.sp)
            Spacer(Modifier.height(10.dp))
            PillButton("Novo script", Icons.Rounded.Add) { menu = true }
            notice?.let { Spacer(Modifier.height(8.dp)); Text(it, fontSize = 13.sp, color = if (it.startsWith("Não")) c.accent else c.ok) }
        }
        if (st.userScripts.isEmpty()) item { EmptyState(Icons.Rounded.Code, "Nenhum script", "Crie com IA, cole um userscript ou importe um arquivo .js.") }
        items(st.userScripts.sortedByDescending { it.installedAt }, key = { it.id }) { u ->
            FluwyCard(onClick = { editing = u }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(u.name + if (u.version.isNotBlank()) "  v${u.version}" else "", fontWeight = FontWeight.SemiBold, color = c.ink)
                        Text((u.matches + u.includes).ifEmpty { u.domains }.joinToString(), fontSize = 12.sp, color = c.ink3, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Switch(u.enabled, { on -> app.store.editUserScript(u.id) { it.copy(enabled = on, consecutiveErrors = if (on) 0 else it.consecutiveErrors) } })
                }
                if (u.description.isNotBlank()) Text(u.description, fontSize = 12.sp, color = c.ink2, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("Execuções ${u.runs} · erros ${u.errors} · última ${ago(u.lastRunAt)} · " + when (u.source) { "ia" -> "criado com IA"; "arquivo" -> "importado"; else -> "colado" },
                    fontSize = 12.sp, color = c.ink2)
                if (u.lastError.isNotBlank()) Text("Último erro: ${u.lastError}", fontSize = 12.sp, color = c.accent)
                if (!u.enabled && u.consecutiveErrors >= BrowserPolicies.AUTO_DISABLE_AFTER_ERRORS) Text("Desligado automaticamente após erros seguidos.", fontSize = 12.sp, color = c.accent)
            }
        }
        item { Spacer(Modifier.height(40.dp)) }
    }
    if (menu) AlertDialog(onDismissRequest = { menu = false }, title = { Text("Novo User Script") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FluwyCard(onClick = { menu = false; aiDialog = true }) {
                    Text("✨ Criar com IA", fontWeight = FontWeight.SemiBold); Text("Descreva o que quer; a IA cria e testa no browser e mostra o card de instalar.", fontSize = 12.sp, color = c.ink2)
                }
                FluwyCard(onClick = { menu = false; pasting = true }) {
                    Text("📋 Colar script", fontWeight = FontWeight.SemiBold); Text("Cole um userscript completo (com cabeçalho ==UserScript==).", fontSize = 12.sp, color = c.ink2)
                }
                FluwyCard(onClick = { menu = false; picker.launch(arrayOf("*/*")) }) {
                    Text("📂 Importar arquivo .js", fontWeight = FontWeight.SemiBold); Text("Escolha um arquivo .user.js / .js do aparelho.", fontSize = 12.sp, color = c.ink2)
                }
            }
        },
        confirmButton = { TextButton({ menu = false }) { Text("Fechar") } })
    if (pasting) PasteScriptDialog(onDismiss = { pasting = false }) { code ->
        scope.launch {
            val r = dev.fluwy.app.browser.UserScriptInstaller.install(code, "manual")
            if (r.script != null) { pasting = false; notice = "${if (r.updated) "Atualizado" else "Instalado"}: ${r.script.name} ${r.script.version}" }
            else notice = "Não instalado: ${r.error}"
        }
    }
    if (aiDialog) {
        var what by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { aiDialog = false }, title = { Text("Criar script com IA") },
            text = { OutlinedTextField(what, { what = it }, minLines = 3, modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Ex.: na Biblioteca de Anúncios do Facebook, mostrar há quantos dias cada anúncio está ativo") }) },
            confirmButton = { TextButton(enabled = what.isNotBlank(), onClick = {
                aiDialog = false
                val sess = dev.fluwy.app.data.Session(title = "Script: " + what.trim().take(40), scriptBuilder = true)
                app.store.upsertSession(sess)
                app.agent.send(sess.id, "Crie, teste no browser e proponha um userscript (Tampermonkey, javascript/DOM) para: " + what.trim())
                nav.navigate("chat/${sess.id}")
            }) { Text("Criar") } },
            dismissButton = { TextButton({ aiDialog = false }) { Text("Cancelar") } })
    }
    editing?.let { e -> ScriptEditDialog(e, st.agents, onDismiss = { editing = null }, onDelete = { app.store.deleteUserScript(e.id); editing = null }) { code, agentIds ->
        scope.launch {
            val r = dev.fluwy.app.browser.UserScriptInstaller.install(code, e.source)
            if (r.script == null) notice = "Não salvo: ${r.error}"
            else {
                // Mesmo @name/@namespace: atualiza o próprio registro; se o nome mudou, o antigo sai.
                if (r.script.id != e.id) app.store.deleteUserScript(e.id)
                app.store.editUserScript(r.script.id) { it.copy(agentIds = agentIds) }
                editing = null; notice = "Salvo: ${r.script.name} ${r.script.version}"
            }
        }
    } }
}

@Composable
private fun PasteScriptDialog(onDismiss: () -> Unit, onInstall: (String) -> Unit) {
    var code by remember { mutableStateOf("") }
    val (meta, err) = remember(code) { if (code.isBlank()) null to null else dev.fluwy.app.browser.UserScriptMeta.parse(code) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Colar userscript") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(code, { code = it }, minLines = 8, modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text(dev.fluwy.app.browser.UserScriptMeta.EXAMPLE + "\n\n// seu código…", fontFamily = FontFamily.Monospace, fontSize = 11.sp) },
                    textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace, fontSize = 12.sp))
                when {
                    err != null -> Text("Formato inválido: $err", color = Fluwy.c.accent, fontSize = 12.sp)
                    meta != null -> Text("✓ ${meta.name} ${meta.version} · roda em ${meta.whereLabel}" +
                        if (meta.allSites) " (TODOS os sites)" else "", color = Fluwy.c.ok, fontSize = 12.sp)
                }
            }
        },
        confirmButton = { TextButton({ onInstall(code) }, enabled = meta != null) { Text("Instalar") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancelar") } })
}

@Composable
private fun ScriptEditDialog(existing: UserScript, agents: List<AgentProfile>, onDismiss: () -> Unit, onDelete: () -> Unit, onSave: (String, List<String>) -> Unit) {
    var code by remember { mutableStateOf(existing.code) }
    var agentIds by remember { mutableStateOf(existing.agentIds) }
    // Scripts antigos (antes do cabeçalho) ganham um cabeçalho gerado a partir dos domínios.
    LaunchedEffect(existing.id) {
        if (dev.fluwy.app.browser.UserScriptMeta.parse(code).first == null && existing.domains.isNotEmpty())
            code = "// ==UserScript==\n// @name         ${existing.name}\n// @version      1.0\n" +
                existing.domains.joinToString("") { d -> "// @match        *://${if (d.startsWith("*.")) d else "*.$d"}/*\n// @match        *://${d.removePrefix("*.")}/*\n" } +
                "// ==/UserScript==\n" + existing.code
    }
    val (meta, err) = remember(code) { dev.fluwy.app.browser.UserScriptMeta.parse(code) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(existing.name) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(code, { code = it }, minLines = 10, modifier = Modifier.fillMaxWidth(),
                    textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace, fontSize = 12.sp))
                if (err != null) Text("Formato inválido: $err", color = Fluwy.c.accent, fontSize = 12.sp)
                else if (meta != null) Text("${meta.name} ${meta.version} · ${meta.whereLabel} · ${meta.runAt}", fontSize = 12.sp, color = Fluwy.c.ink2)
                AgentPicker(agents, agentIds) { agentIds = it }
                existing.history.takeIf { it.isNotEmpty() }?.let { h ->
                    Text("Histórico:", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    h.asReversed().forEach { Text(it, fontSize = 11.sp, fontFamily = FontFamily.Monospace) }
                }
                TextButton(onDelete) { Text("Excluir script", color = Fluwy.c.accent) }
            }
        },
        confirmButton = { TextButton({ onSave(code, agentIds) }, enabled = meta != null) { Text("Salvar") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancelar") } })
}

@Composable
private fun BrowserSettingsTab() {
    val app = FluwyApp.instance
    val st by app.store.state.collectAsStateWithLifecycle()
    val c = Fluwy.c
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var confirm by remember { mutableStateOf(false) }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionLabel("Global (vale para todos os agentes)")
        FluwyCard {
            Text("Perfil de contas compartilhado", fontWeight = FontWeight.SemiBold, color = c.ink)
            Text("Cookies e logins ficam no armazenamento do próprio WebView (Chromium), não no arquivo do app. ${st.browserLogins.count { it.status == "active" }} sessão(ões) ativa(s), ${st.userScripts.count { it.enabled }} script(s) ligado(s).",
                fontSize = 12.sp, color = c.ink2)
        }
        SectionLabel("Individual (por agente)")
        FluwyCard {
            Text("Cada agente tem abas, histórico e navegação próprios. Para ver ou controlar o browser de um agente, abra a aba Browsers ou o Computador do chat.",
                fontSize = 12.sp, color = c.ink2)
        }
        SectionLabel("Limitações reais")
        FluwyCard {
            Text("• O WebView não isola cookies por agente: o controle de quem usa cada sessão é feito antes da navegação (o agente não autorizado é impedido de abrir o site).\n" +
                "• User Scripts capturam erros síncronos; erros em código assíncrono não aparecem no histórico.\n" +
                "• Revogar expira os cookies visíveis do domínio e apaga o armazenamento local dele; alguns sites guardam sessão em outros domínios.",
                fontSize = 12.sp, color = c.ink2, lineHeight = 17.sp)
        }
        PillButton("Sair de todas as contas", Icons.Rounded.Logout, primary = false) { confirm = true }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false },
        title = { Text("Sair de todas as contas?") },
        text = { Text("Apaga cookies e armazenamento do perfil de contas. Todas as sessões salvas ficam expiradas.") },
        confirmButton = { TextButton({
            confirm = false
            BrowserHost.signOutEverywhere(ctx)
            st.browserLogins.forEach { l -> app.store.editBrowserLogin(l.id) { it.copy(status = "expired") } }
        }) { Text("Sair de todas") } },
        dismissButton = { TextButton({ confirm = false }) { Text("Cancelar") } })
}

/**
 * Web API Hub: scrapers que viram API JSON para os agentes (webapi_call). Rodam num WebView à parte, com a sessão e o proxy do browser.
 * Nativas vêm com o app; novas são criadas pela IA (conversa de criação) e testadas antes de salvar.
 */
@Composable
private fun WebApiHubTab(nav: NavController) {
    val c = Fluwy.c
    val app = FluwyApp.instance
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val st by app.store.state.collectAsStateWithLifecycle()
    val apis = remember(st.webApis) { dev.fluwy.app.browser.WebApiHub.all(ctx) }
    val scope = rememberCoroutineScope()
    var aiDialog by remember { mutableStateOf(false) }
    var trying by remember { mutableStateOf<dev.fluwy.app.data.WebApi?>(null) }
    var waOpen by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val transfer = rememberWebApiTransfer()
    val hooks = rememberHubWebhooks()
    var openGroups by remember { mutableStateOf(setOf<String>()) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Text("APIs prontas sobre sites: os agentes chamam com webapi_call e recebem JSON (com paginação). Rodam num navegador separado, com os mesmos logins e o mesmo proxy do Browser.",
                fontSize = 13.sp, color = c.ink2)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ aiDialog = true }) { Icon(Icons.Rounded.AutoAwesome, null); Spacer(Modifier.width(6.dp)); Text("Criar API com IA") }
                OutlinedButton({ transfer.upload() }) { Icon(Icons.Rounded.Upload, null); Spacer(Modifier.width(6.dp)); Text("Upload") }
            }
        }
        item(key = "__hooks_header__") { WebhookHubHeader(nav) }
        val groups = dev.fluwy.app.webhooks.WebhookGrouping.groups(apis.map { it.slug }, hooks)
        val bySlug = apis.associateBy { it.slug }
        groups.forEach { g ->
            val gApis = g.apis.mapNotNull { bySlug[it] }
            when {
                g.key == "whatsapp" -> {
                    item(key = "__wa__") { WhatsAppSection(gApis.size, waOpen, nav, g.hooks.firstOrNull()) { waOpen = !waOpen } }
                    // APIs do WhatsApp como itens da lista (abrir/fechar é instantâneo: nada pesado dentro do cabeçalho).
                    if (waOpen) items(gApis, key = { it.slug }) { a -> ApiRow(a, nav, { transfer.download(a) }) { trying = it } }
                }
                g.key.isEmpty() -> {
                    item(key = "__apis_header__") { SectionLabel("Outras Web APIs") }
                    items(gApis, key = { it.slug }) { a -> ApiRow(a, nav, { transfer.download(a) }) { trying = it } }
                }
                else -> {
                    item(key = "__g_" + g.key) { ApiGroupHeader(dev.fluwy.app.webhooks.WebhookGrouping.label(g.key), gApis.size, g.hooks, nav, g.key in openGroups) {
                        openGroups = if (g.key in openGroups) openGroups - g.key else openGroups + g.key } }
                    if (g.key in openGroups) items(gApis, key = { it.slug }) { a -> ApiRow(a, nav, { transfer.download(a) }) { trying = it } }
                }
            }
        }
    }
    if (aiDialog) {
        var what by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { aiDialog = false }, title = { Text("Criar Web API com IA") },
            text = { OutlinedTextField(what, { what = it }, minLines = 3, modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Ex.: API que busca produtos no Mercado Livre e devolve título, preço, frete e vendedor, com paginação") }) },
            confirmButton = { TextButton(enabled = what.isNotBlank(), onClick = {
                aiDialog = false
                val sess = dev.fluwy.app.data.Session(title = "API: " + what.trim().take(40), webApiBuilder = true)
                app.store.upsertSession(sess)
                app.agent.send(sess.id, "Crie, teste e salve no hub uma Web API (scraper via WebView que devolve JSON) para: " + what.trim())
                nav.navigate("chat/${sess.id}")
            }) { Text("Criar") } },
            dismissButton = { TextButton({ aiDialog = false }) { Text("Cancelar") } })
    }
    trying?.let { a ->
        var args by remember(a.slug) { mutableStateOf(kotlinx.serialization.json.buildJsonObject {
            a.params.forEach { p -> put(p.name, kotlinx.serialization.json.JsonPrimitive(p.default.ifBlank { if (p.name == "query") "notebook" else "" })) }
        }.toString()) }
        var out by remember(a.slug) { mutableStateOf("") }
        var busy by remember(a.slug) { mutableStateOf(false) }
        var blockedUrl by remember(a.slug) { mutableStateOf<String?>(null) }
        var confirmSend by remember(a.slug) { mutableStateOf(false) }
        AlertDialog(onDismissRequest = { trying = null }, title = { Text("Testar " + a.slug) },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(args, { args = it }, label = { Text("args (JSON)") }, modifier = Modifier.fillMaxWidth(), textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                if (a.sensitive) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                    Checkbox(confirmSend, { confirmSend = it })
                    Text("Confirmo esta ação (envio real em meu nome)", fontSize = 12.sp)
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
                blockedUrl?.let { bu ->
                    Text("O site pediu verificação humana (captcha). Resolva uma vez no Browser — é a mesma sessão das APIs — e teste de novo.", fontSize = 12.sp, color = c.err, modifier = Modifier.padding(top = 8.dp))
                    Button({
                        val host = runCatching { java.net.URI(bu).host.orEmpty().removePrefix("www.") }.getOrDefault("")
                        val login = dev.fluwy.app.data.BrowserLogin(name = "Verificação · $host", url = bu, domain = host)
                        app.store.upsertBrowserLogin(login); trying = null
                        nav.navigate("browserlogin/${login.id}")
                    }) { Text("Resolver verificação") }
                }
                if (out.isNotBlank()) Text(out.take(6_000), fontSize = 11.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(top = 8.dp))
            } },
            confirmButton = { TextButton(enabled = !busy, onClick = {
                val o = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(args) as kotlinx.serialization.json.JsonObject }.getOrNull()
                if (o == null) { out = "args não é um objeto JSON"; return@TextButton }
                if (a.sensitive && !confirmSend) { out = "Marque \"Confirmo esta ação\" para executar um envio real."; return@TextButton }
                val oc = if (a.sensitive) kotlinx.serialization.json.JsonObject(o + ("confirmed" to kotlinx.serialization.json.JsonPrimitive("true"))) else o
                busy = true
                scope.launch {
                    val r = dev.fluwy.app.browser.WebApiHub.call(ctx, a, oc)
                    blockedUrl = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(r).let { it as kotlinx.serialization.json.JsonObject }
                        .takeIf { it["blocked"]?.toString() == "true" }?.get("url")?.let { (it as kotlinx.serialization.json.JsonPrimitive).content } }.getOrNull()
                    out = runCatching { kotlinx.serialization.json.Json { prettyPrint = true }.let { j -> j.encodeToString(kotlinx.serialization.json.JsonElement.serializer(), j.parseToJsonElement(r)) } }.getOrDefault(r)
                    busy = false
                }
            }) { Text("Executar") } },
            dismissButton = { TextButton({ trying = null }) { Text("Fechar") } })
    }
}

@Composable
private fun ApiRow(a: dev.fluwy.app.data.WebApi, nav: NavController, onDownload: () -> Unit, onTry: (dev.fluwy.app.data.WebApi) -> Unit) {
    val c = Fluwy.c
    val app = FluwyApp.instance
    Surface(shape = RoundedCornerShape(16.dp), color = c.surface2, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(a.name, fontWeight = FontWeight.SemiBold)
                    Text(a.slug + (if (a.builtin) " · nativa" else " · " + a.source), fontSize = 11.sp, color = c.ink3, fontFamily = FontFamily.Monospace)
                }
                Switch(a.enabled, { on ->
                    val saved = app.store.state.value.webApis.firstOrNull { it.slug == a.slug } ?: a
                    app.store.upsertWebApi(saved.copy(enabled = on))
                })
            }
            Text(a.description, fontSize = 12.sp, color = c.ink2)
            // Modo do site nesta API: alguns só funcionam como computador (ex.: WhatsApp Web).
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(false to "Mobile", true to "Desktop").forEach { (d, label) ->
                    Chip(label, selected = a.desktop == d) {
                        val saved = app.store.state.value.webApis.firstOrNull { it.slug == a.slug } ?: a
                        app.store.upsertWebApi(saved.copy(desktop = d))
                    }
                }
            }
            Text("args: " + a.params.joinToString { it.name + (if (it.required) "*" else "") }, fontSize = 11.sp, color = c.ink3)
            if (a.runs > 0) Text("${a.runs} execuções · ${a.errors} erros" + (if (a.lastError.isNotBlank()) " · último: " + a.lastError.take(80) else ""),
                fontSize = 11.sp, color = if (a.lastError.isNotBlank()) c.err else c.ink3)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton({ onTry(a) }) { Text("Testar") }
                TextButton({
                    val sess = dev.fluwy.app.data.Session(title = "API: " + a.slug, webApiBuilder = true, editTarget = dev.fluwy.app.data.EditTarget(dev.fluwy.app.agent.EditTargetGuard.WEBAPI, a.slug))
                    app.store.upsertSession(sess)
                    val ctxText = ("Contexto para editar a Web API (o usuário vai dizer o que mudar; não aja antes disso). Corrija/melhore a Web API \"${a.slug}\" do hub e salve com o MESMO slug, mantendo nome, descrição, params, desktop e inject (a menos que o problema esteja neles). " +
                    "Este chat está VINCULADO a esta API: só ela pode ser salva (outro slug novo = renomear; outra API existente = recusado). Fluxo seguro: 1) reproduza o problema com webapi_test usando o código atual; 2) ajuste; 3) webapi_test até PASSAR (funções que enviam/alteram testam em modo seguro, sem executar); 4) webapi_save.\n" +
                    "nome: ${a.name}\ndescrição: ${a.description}\nurl_template: ${a.urlTemplate}\nwait_for: ${a.waitFor}\ndesktop: ${a.desktop}\ninject: ${a.inject.joinToString(",")}\n" +
                    "params: " + kotlinx.serialization.json.Json.encodeToString(kotlinx.serialization.builtins.ListSerializer(dev.fluwy.app.data.WebApiParam.serializer()), a.params) +
                    (if (a.lastError.isNotBlank()) "\núltimo erro: ${a.lastError}" else "") + "\ncódigo atual:\n${a.code}")
                    // Não envia nada sozinho: o chat abre com o contexto da API e o usuário diz o que quer mudar.
                    app.store.editSession(sess.id) { it.copy(llm = it.llm + dev.fluwy.app.data.LlmMessage("assistant", ctxText)) }
                    app.store.addItem(sess.id, dev.fluwy.app.data.ChatItem.Assistant(text = "Pronto para editar a Web API **${a.name}** (`${a.slug}`). Já tenho o código, o template e os parâmetros atuais. O que você quer mudar?", final = true))
                    nav.navigate("chat/${sess.id}")
                }) { Text("Ajustar com IA") }
                if (!a.builtin || app.store.state.value.webApis.any { it.slug == a.slug && !it.builtin })
                    TextButton({ app.store.deleteWebApi(a.slug) }) { Text(if (a.builtin) "Restaurar" else "Remover", color = c.err) }
                Spacer(Modifier.weight(1f))
                IconButton(onDownload) { Icon(Icons.Rounded.Download, contentDescription = "Baixar script") }
            }
        }
    }
}

/**
 * WhatsApp no API Hub: cabeçalho colapsável com o webhook LOCAL (127.0.0.1), o esquema do evento e as
 * configurações avançadas. As APIs em si são itens da lista logo abaixo (abrir/fechar é instantâneo).
 */
@Composable
private fun WhatsAppSection(count: Int, open: Boolean, nav: NavController, hook: dev.fluwy.app.webhooks.HubWebhook?, onToggle: () -> Unit) {
    val c = Fluwy.c
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val hub = dev.fluwy.app.browser.WhatsAppHub
    var cfg by remember { mutableStateOf(hub.config(ctx)) }
    val status by hub.status.collectAsStateWithLifecycle()
    val recent by hub.recent.collectAsStateWithLifecycle()
    val clip = androidx.compose.ui.platform.LocalClipboardManager.current
    var advanced by remember { mutableStateOf(false) }
    var blocked by remember { mutableStateOf(cfg.blocked.joinToString("\n")) }
    var allow by remember { mutableStateOf(cfg.allowOnly.joinToString("\n")) }
    var note by remember { mutableStateOf("") }
    fun persist(n: dev.fluwy.app.browser.WhatsAppHub.Config) { hub.save(ctx, n); cfg = hub.config(ctx) }
    LaunchedEffect(open) { if (open) hub.prewarm(ctx) }

    Surface(shape = RoundedCornerShape(16.dp), color = c.surface2, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Surface(onClick = onToggle, color = androidx.compose.ui.graphics.Color.Transparent, shape = RoundedCornerShape(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(4.dp)) {
                    Icon(Icons.Rounded.Chat, null, tint = androidx.compose.ui.graphics.Color(0xFF25D366))
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text("WhatsApp", fontWeight = FontWeight.SemiBold)
                        Text("$count APIs · webhook " + (hook?.state ?: if (cfg.webhook) "ligado" else "desligado"), fontSize = 11.sp, color = c.ink3)
                    }
                    Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, if (open) "Recolher" else "Expandir")
                }
            }
            if (open) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Escutar mensagens recebidas", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        Text(status, fontSize = 11.sp, color = c.ink3)
                    }
                    Switch(cfg.webhook, { persist(cfg.copy(webhook = it)) })
                }
                hook?.let { WebhookCard(it, nav) }
                val url = hub.webhookUrl(ctx)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Endereço local (apps deste aparelho)", fontSize = 11.sp, color = c.ink3, modifier = Modifier.weight(1f))
                    IconButton({ clip.setText(androidx.compose.ui.text.AnnotatedString(url)); note = "Endereço copiado" }) { Icon(Icons.Rounded.ContentCopy, "Copiar endereço local") }
                }
                if (recent.isNotEmpty()) recent.take(3).forEach { m ->
                    fun v(k: String) = (m[k] as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()
                    Text("• " + v("chat_name").ifBlank { v("sender_name").ifBlank { v("chat") } } + ": " + v("text").take(80), fontSize = 11.sp, color = c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Surface(shape = RoundedCornerShape(12.dp), color = c.surface) {
                    Column(Modifier.padding(10.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Surface(onClick = { advanced = !advanced }, color = androidx.compose.ui.graphics.Color.Transparent) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                Text("Configurações avançadas", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.weight(1f))
                                Icon(if (advanced) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null)
                            }
                        }
                        if (advanced) {
                            Text("Valem para todas as APIs e para o webhook. Números (com ou sem DDI) ou nomes, um por linha.", fontSize = 11.sp, color = c.ink3)
                            OutlinedTextField(blocked, { blocked = it }, minLines = 2, modifier = Modifier.fillMaxWidth(),
                                label = { Text("Nunca interagir com (bloqueados)") }, textStyle = MaterialTheme.typography.bodySmall)
                            OutlinedTextField(allow, { allow = it }, minLines = 2, modifier = Modifier.fillMaxWidth(),
                                label = { Text("Só interagir com (vazio = todos)") }, textStyle = MaterialTheme.typography.bodySmall)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Não interagir com grupos", fontSize = 12.sp, modifier = Modifier.weight(1f))
                                Switch(cfg.noGroups, { persist(cfg.copy(noGroups = it)) })
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Webhook inclui mensagens enviadas por mim", fontSize = 12.sp, modifier = Modifier.weight(1f))
                                Switch(cfg.includeFromMe, { persist(cfg.copy(includeFromMe = it)) })
                            }
                            TextButton({
                                fun l(t: String) = t.split('\n', ',', ';').map { it.trim() }.filter { it.isNotEmpty() }
                                persist(cfg.copy(blocked = l(blocked), allowOnly = l(allow))); note = "Regras salvas"
                            }) { Text("Salvar regras") }
                        }
                    }
                }
                if (note.isNotBlank()) Text(note, fontSize = 11.sp, color = c.accent)
            }
        }
    }
}

/** Grupo de APIs (ex.: Gmail): cabeçalho colapsável com os webhooks do grupo sempre visíveis (bloco compacto). */
@Composable
private fun ApiGroupHeader(label: String, count: Int, hooks: List<dev.fluwy.app.webhooks.HubWebhook>, nav: NavController, open: Boolean, onToggle: () -> Unit) {
    val c = Fluwy.c
    Surface(shape = RoundedCornerShape(16.dp), color = c.surface2, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Surface(onClick = onToggle, color = androidx.compose.ui.graphics.Color.Transparent, shape = RoundedCornerShape(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(4.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(label, fontWeight = FontWeight.SemiBold)
                        Text((if (count > 0) "$count API(s)" else "sem APIs") + (if (hooks.isNotEmpty()) " · ${hooks.size} webhook(s)" else ""), fontSize = 11.sp, color = c.ink3)
                    }
                    if (count > 0) Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, if (open) "Recolher" else "Expandir")
                }
            }
            hooks.forEach { WebhookCard(it, nav) }
        }
    }
}
