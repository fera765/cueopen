package dev.fluwy.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import dev.fluwy.app.FluwyApp
import dev.fluwy.app.prompts.Prompts
import dev.fluwy.app.ui.theme.Fluwy
import dev.fluwy.app.webhooks.HubWebhook
import dev.fluwy.app.webhooks.WebhookFilterLogic
import dev.fluwy.app.webhooks.WebhookFlowFilter
import dev.fluwy.app.webhooks.WebhookHub
import dev.fluwy.app.webhooks.WebhookSchema

/** Cabeçalho da seção Webhooks no API Hub (com "Criar webhook com IA"). */
@Composable
fun WebhookHubHeader(nav: NavController) {
    val c = Fluwy.c
    val app = FluwyApp.instance
    var ask by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SectionLabel("Webhooks")
        Text("Cada webhook aparece dentro do grupo da sua API, abaixo. Eles disparam fluxos e acordam chats.",
            fontSize = 12.sp, color = c.ink2)
        WebhookTunnelSection()
        OutlinedButton({ ask = true }) { Icon(Icons.Rounded.AutoAwesome, null); Spacer(Modifier.width(6.dp)); Text("Criar webhook com IA") }
    }
    if (ask) {
        var what by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { ask = false }, title = { Text("Criar webhook com IA") },
            text = { OutlinedTextField(what, { what = it }, minLines = 3, modifier = Modifier.fillMaxWidth(), placeholder = { Text("Ex.: webhook que escuta novos e-mails do Gmail") }) },
            confirmButton = { TextButton(enabled = what.isNotBlank(), onClick = {
                ask = false
                val sess = dev.fluwy.app.data.Session(title = "Webhook: " + what.trim().take(40))
                app.store.upsertSession(sess)
                app.agent.send(sess.id, Prompts.render("webhook.create_ai", mapOf("what" to what.trim())))
                nav.navigate("chat/${sess.id}")
            }) { Text("Criar") } },
            dismissButton = { TextButton({ ask = false }) { Text("Cancelar") } })
    }
}

@Composable
fun rememberHubWebhooks(): List<HubWebhook> {
    val ctx = LocalContext.current
    val rev by WebhookHub.rev.collectAsStateWithLifecycle()
    return remember(rev) { WebhookHub.all(ctx) }
}

/** Bloco compacto "Webhook" dentro do grupo da API: status, copiar endereço, detalhes expansíveis e ações em menu. */
@Composable
fun WebhookCard(h: HubWebhook, nav: NavController) {
    val c = Fluwy.c
    val app = FluwyApp.instance
    val ctx = LocalContext.current
    val clip = LocalClipboardManager.current
    var open by remember(h.slug) { mutableStateOf(false) }
    var menu by remember(h.slug) { mutableStateOf(false) }
    var showToken by remember(h.slug) { mutableStateOf(false) }
    var note by remember(h.slug) { mutableStateOf("") }
    var confirmRemove by remember(h.slug) { mutableStateOf(false) }
    val schema = remember(h.eventSchema) { WebhookHub.schemaOf(h) }
    val stateColor = when (h.state) { "ativo" -> c.accent; "erro" -> c.err; else -> c.ink3 }
    Surface(shape = RoundedCornerShape(12.dp), color = c.surface, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).clickable { open = !open }) {
                    Text("⚡ Webhook · " + h.name, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    Text("● ${h.state} · " + when (h.origin) { HubWebhook.ORIGIN_POLL -> "verifica a cada ${dev.fluwy.app.webhooks.WebhookPollPolicy.intervalMs(h) / 1000} s"; HubWebhook.ORIGIN_WHATSAPP -> "cada mensagem recebida"; else -> "recebe POST" } +
                        " · ${h.events} evento(s)" + (h.lastEventAt?.let { " · último " + java.text.SimpleDateFormat("dd/MM HH:mm", java.util.Locale.US).format(java.util.Date(it)) } ?: ""),
                        fontSize = 11.sp, color = stateColor)
                }
                if (h.origin == HubWebhook.ORIGIN_PUSH) IconButton({ clip.setText(AnnotatedString(WebhookHub.localUrl(h))); note = "Endereço local copiado" }) { Icon(Icons.Rounded.ContentCopy, "Copiar endereço") }
                Box {
                    IconButton({ menu = true }) { Icon(Icons.Rounded.MoreVert, "Ações do webhook") }
                    DropdownMenu(menu, { menu = false }) {
                        HookMenuItem("Testar", { menu = false }) { val r = WebhookHub.test(ctx, h.slug); note = if (r.ok) "Evento de teste enviado (${r.note})" else "Teste falhou: ${r.note}" }
                        HookMenuItem(if (h.enabled) "Pausar" else "Ativar", { menu = false }) { WebhookHub.setEnabled(ctx, h.slug, !h.enabled) }
                        if (h.origin == HubWebhook.ORIGIN_PUSH) {
                            HookMenuItem(if (showToken) "Ocultar token" else "Mostrar token", { menu = false }) { showToken = !showToken; open = true }
                            HookMenuItem("Regenerar token", { menu = false }) { WebhookHub.regenerateToken(ctx, h.slug); note = "Token novo: o endereço antigo parou de funcionar" }
                            if (h.hmacSecret.isNotBlank()) HookMenuItem("Copiar segredo HMAC", { menu = false }) { clip.setText(AnnotatedString(h.hmacSecret)); note = "Segredo HMAC copiado (X-Fluwy-Signature: sha256=<hex>)" }
                        }
                        if (h.origin != HubWebhook.ORIGIN_WHATSAPP) HookMenuItem("Editar com IA", { menu = false }) {
                            val sess = dev.fluwy.app.data.Session(title = "Webhook: " + h.slug, editTarget = dev.fluwy.app.data.EditTarget(dev.fluwy.app.agent.EditTargetGuard.WEBHOOK, h.slug))
                            app.store.upsertSession(sess)
                            val details = WebhookHub.describeForModel(ctx, h) + "\nschema bruto: " + h.eventSchema.take(4_000) + "\nfonte: " + kotlinx.serialization.json.Json.encodeToString(HubWebhook.serializer(), h.redacted().copy(seen = emptyList()))
                            app.store.editSession(sess.id) { it.copy(llm = it.llm + dev.fluwy.app.data.LlmMessage("assistant", Prompts.render("webhook.edit_ai", mapOf("slug" to h.slug, "details" to details)))) }
                            app.store.addItem(sess.id, dev.fluwy.app.data.ChatItem.Assistant(text = "Pronto para editar o webhook **${h.name}** (`${h.slug}`). O que você quer mudar?", final = true))
                            nav.navigate("chat/${sess.id}")
                        }
                        if (h.origin != HubWebhook.ORIGIN_WHATSAPP) HookMenuItem("Remover", { menu = false }) { confirmRemove = true }
                    }
                }
            }
            if (h.lastError.isNotBlank()) Text(h.lastError.take(160), fontSize = 11.sp, color = c.err)
            WebhookDeadLetters(h)
            if (h.origin == HubWebhook.ORIGIN_PUSH) WebhookPublicUrl(h) { note = it }
            if (open) {
                if (h.description.isNotBlank()) Text(h.description, fontSize = 12.sp, color = c.ink2)
                if (h.origin == HubWebhook.ORIGIN_POLL) WebhookPollPanel(h)
                if (h.origin == HubWebhook.ORIGIN_PUSH) {
                    val url = WebhookHub.localUrl(h)
                    Text(if (showToken) url else url.substringBeforeLast('/') + "/••••••", fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                }
                Text("Formato de saída", fontSize = 12.sp, color = c.ink2, fontWeight = FontWeight.SemiBold)
                Text(WebhookSchema.describe(schema), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                val example = WebhookHub.pretty(WebhookHub.sampleOf(h).toString())
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Chip("Copiar schema") { clip.setText(AnnotatedString(WebhookHub.pretty(schema.toString()))); note = "Schema copiado" }
                    Chip("Copiar exemplo") { clip.setText(AnnotatedString(example)); note = "Exemplo copiado" }
                }
                Text("Últimos eventos", fontSize = 12.sp, color = c.ink2, fontWeight = FontWeight.SemiBold)
                val evs = WebhookHub.queue(ctx).events(h.slug).take(10)
                if (evs.isEmpty()) Text("Nenhum evento ainda.", fontSize = 11.sp, color = c.ink3)
                evs.forEach { e ->
                    Text(java.text.SimpleDateFormat("dd/MM HH:mm:ss", java.util.Locale.US).format(java.util.Date(e.receivedAt)) + " · " + e.source +
                        (if (e.warnings.isNotEmpty()) " · fora do formato" else ""), fontSize = 11.sp, color = if (e.warnings.isNotEmpty()) c.err else c.ink3)
                    Text(e.payload.take(400), fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = c.ink2)
                }
                val chats = WebhookHub.queue(ctx).state().chatTriggers.filter { it.slug == h.slug }
                if (chats.isNotEmpty()) Text("Acorda ${chats.size} chat(s)", fontSize = 11.sp, color = c.ink3)
            } else Text("Toque no nome para ver formato de saída e eventos", fontSize = 10.sp, color = c.ink3)
            if (note.isNotBlank()) Text(note, fontSize = 11.sp, color = c.accent)
        }
    }
    if (confirmRemove) AlertDialog(onDismissRequest = { confirmRemove = false }, title = { Text("Remover ${h.name}?") },
        text = { Text("Os fluxos com este gatilho param de disparar e os gatilhos de chat ligados a ele são removidos.") },
        confirmButton = { TextButton({ confirmRemove = false; WebhookHub.remove(ctx, h.slug) }) { Text("Remover", color = c.err) } },
        dismissButton = { TextButton({ confirmRemove = false }) { Text("Cancelar") } })
}

/** Ajuda do nó "Webhook do API Hub" no editor: escolher o webhook, ver/inserir os campos e editar o filtro estruturado. */
@Composable
fun HubWebhookNodeHelp(cfg: Map<String, String>, onChange: (Map<String, String>) -> Unit) {
    val c = Fluwy.c
    val ctx = LocalContext.current
    val clip = LocalClipboardManager.current
    val hooks = rememberHubWebhooks()
    val selected = cfg["webhook"].orEmpty()
    Text("Webhooks do API Hub", fontSize = 12.sp, color = c.ink2)
    if (hooks.isEmpty()) Text("Nenhum webhook. Crie em API Hub › Webhooks.", fontSize = 12.sp, color = c.ink3)
    Row(Modifier.fillMaxWidth().horizontalScrollIfNeeded(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        hooks.forEach { h -> Chip(h.name, selected = h.slug == selected) { onChange(cfg + ("webhook" to h.slug)) } }
    }
    hooks.firstOrNull { it.slug == selected }?.let { h ->
        val fields = remember(h.eventSchema) { WebhookSchema.fields(WebhookHub.schemaOf(h)) }
        Text("Saída (toque para copiar a expressão):", fontSize = 12.sp, color = c.ink2)
        Column(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
            fields.forEach { (p, t) ->
                val expr = "{{ \$json.$p }}"
                Text("$expr  ($t)", fontSize = 11.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(vertical = 2.dp).clickable { clip.setText(AnnotatedString(expr)) })
            }
        }
        val filter = remember(cfg) { WebhookFlowFilter.of(cfg, fields.map { it.first }) }
        val recent = remember(h.slug) { WebhookHub.queue(ctx).events(h.slug).take(30).mapNotNull { runCatching { kotlinx.serialization.json.Json.parseToJsonElement(it.payload) }.getOrNull() } }
        WebhookFilterEditor(fields, filter, WebhookHub.sampleOf(h), recent) { onChange(WebhookFlowFilter.withFilter(cfg, it)) }
    }
}

/** Gatilhos de webhook dos chats (Agenda › Gatilhos): pausar/remover. */
@Composable
fun ChatWebhookTriggersSection(nav: NavController) {
    val c = Fluwy.c
    val ctx = LocalContext.current
    val app = FluwyApp.instance
    val rev by WebhookHub.rev.collectAsStateWithLifecycle()
    var tick by remember { mutableIntStateOf(0) }
    val list = remember(rev, tick) { WebhookHub.queue(ctx).state().chatTriggers }
    val views = remember(rev, tick) { dev.fluwy.app.triggers.TriggerRegistry.all(ctx).associateBy { it.id } }
    if (list.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel("Gatilhos de webhook nos chats")
        list.forEach { t ->
            FluwyCard(onClick = { nav.navigate("chat/${t.sessionId}") }) {
                Text((app.store.session(t.sessionId)?.title ?: "Conversa") + " ← " + t.slug, fontWeight = FontWeight.SemiBold)
                Text("Quando: " + WebhookFilterLogic.summary(t.filter), fontSize = 12.sp, color = c.ink2)
                if (t.instruction.isNotBlank()) Text("Fazer: " + t.instruction.take(160), fontSize = 12.sp, color = c.ink3)
                val v = views[t.id]
                Text("${v?.state ?: if (t.enabled) "ativo" else "pausado"} · ${t.fired} disparo(s) · último evento ${dev.fluwy.app.triggers.TriggerStatus.time(v?.lastEventAt)} · último disparo ${dev.fluwy.app.triggers.TriggerStatus.time(v?.lastFiredAt)}", fontSize = 11.sp, color = c.ink3)
                v?.error?.takeIf { it.isNotBlank() }?.let { Text("erro: $it", fontSize = 11.sp, color = c.err) }
                v?.detail?.takeIf { it.isNotBlank() }?.let { Text(it, fontSize = 11.sp, color = c.ink3) }
                Row {
                    TextButton({ WebhookHub.queue(ctx).upsertChatTrigger(t.copy(enabled = !t.enabled)); WebhookHub.kick(); tick++ }) { Text(if (t.enabled) "Pausar" else "Ativar") }
                    TextButton({ WebhookHub.queue(ctx).removeChatTrigger(t.id); tick++ }) { Text("Remover", color = c.err) }
                }
            }
        }
    }
}

@Composable
private fun HookMenuItem(text: String, close: () -> Unit, onClick: () -> Unit) = DropdownMenuItem(text = { Text(text) }, onClick = { close(); onClick() })
