package dev.fluwy.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ContentCopy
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
        Text("Fontes de eventos com formato de saída definido. Disparam fluxos (gatilho \"Webhook do API Hub\") e acordam chats. Endereços push são deste aparelho (127.0.0.1); para receber da internet ligue o túnel abaixo (opcional) ou use a origem \"verificação periódica\".",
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

/** Cartão de um webhook do Hub: estado, endereço (copiar), token oculto/regenerar, formato de saída, últimos eventos e ações. */
@Composable
fun WebhookCard(h: HubWebhook, nav: NavController) {
    val c = Fluwy.c
    val app = FluwyApp.instance
    val ctx = LocalContext.current
    val clip = LocalClipboardManager.current
    var open by remember(h.slug) { mutableStateOf(false) }
    var showToken by remember(h.slug) { mutableStateOf(false) }
    var note by remember(h.slug) { mutableStateOf("") }
    var confirmRemove by remember(h.slug) { mutableStateOf(false) }
    val schema = remember(h.eventSchema) { WebhookHub.schemaOf(h) }
    val stateColor = when (h.state) { "ativo" -> c.accent; "erro" -> c.err; else -> c.ink3 }
    Surface(shape = RoundedCornerShape(16.dp), color = c.surface2, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("⚡ " + h.name, fontWeight = FontWeight.SemiBold)
                    Text(h.slug + " · " + when (h.origin) { HubWebhook.ORIGIN_POLL -> "verificação a cada ${dev.fluwy.app.webhooks.WebhookPollPolicy.intervalMs(h) / 1000} s"; HubWebhook.ORIGIN_WHATSAPP -> "WhatsApp"; else -> "push local" },
                        fontSize = 11.sp, color = c.ink3, fontFamily = FontFamily.Monospace)
                }
                Text(h.state, fontSize = 12.sp, color = stateColor, fontWeight = FontWeight.SemiBold)
            }
            if (h.description.isNotBlank()) Text(h.description, fontSize = 12.sp, color = c.ink2)
            if (h.lastError.isNotBlank()) Text(h.lastError.take(160), fontSize = 11.sp, color = c.err)
            Text("${h.events} evento(s)" + (h.lastEventAt?.let { " · último " + java.text.SimpleDateFormat("dd/MM HH:mm", java.util.Locale.US).format(java.util.Date(it)) } ?: ""), fontSize = 11.sp, color = c.ink3)
            if (h.origin == HubWebhook.ORIGIN_POLL) WebhookPollPanel(h)
            WebhookDeadLetters(h)
            if (h.origin == HubWebhook.ORIGIN_PUSH) {
                WebhookPublicUrl(h) { note = it }
                val url = WebhookHub.localUrl(h)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (showToken) url else url.substringBeforeLast('/') + "/••••••", fontSize = 11.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
                    IconButton({ clip.setText(AnnotatedString(url)); note = "Endereço copiado" }) { Icon(Icons.Rounded.ContentCopy, "Copiar endereço") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Chip(if (showToken) "Ocultar token" else "Mostrar token") { showToken = !showToken }
                    Chip("Regenerar token") { WebhookHub.regenerateToken(ctx, h.slug); note = "Token novo: o endereço antigo parou de funcionar" }
                    if (h.hmacSecret.isNotBlank()) Chip("Copiar segredo HMAC") { clip.setText(AnnotatedString(h.hmacSecret)); note = "Segredo HMAC copiado (assine com X-Fluwy-Signature: sha256=<hex>)" }
                }
            }
            Chip(if (open) "Esconder formato de saída e eventos" else "Formato de saída e últimos eventos") { open = !open }
            if (open) {
                Text("Formato de saída", fontSize = 12.sp, color = c.ink2, fontWeight = FontWeight.SemiBold)
                Text(WebhookSchema.describe(schema), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                val example = WebhookHub.pretty(WebhookHub.sampleOf(h).toString())
                Text(example.take(2_000), fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = c.ink2)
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
            }
            if (note.isNotBlank()) Text(note, fontSize = 11.sp, color = c.accent)
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                TextButton({ val r = WebhookHub.test(ctx, h.slug); note = if (r.ok) "Evento de teste enviado (${r.note})" else "Teste falhou: ${r.note}" }) { Text("Testar") }
                if (h.origin != HubWebhook.ORIGIN_WHATSAPP) TextButton({
                    val sess = dev.fluwy.app.data.Session(title = "Webhook: " + h.slug, editTarget = dev.fluwy.app.data.EditTarget(dev.fluwy.app.agent.EditTargetGuard.WEBHOOK, h.slug))
                    app.store.upsertSession(sess)
                    val details = WebhookHub.describeForModel(ctx, h) + "\nschema bruto: " + h.eventSchema.take(4_000) + "\nfonte: " + kotlinx.serialization.json.Json.encodeToString(HubWebhook.serializer(), h.redacted().copy(seen = emptyList()))
                    app.store.editSession(sess.id) { it.copy(llm = it.llm + dev.fluwy.app.data.LlmMessage("assistant", Prompts.render("webhook.edit_ai", mapOf("slug" to h.slug, "details" to details)))) }
                    app.store.addItem(sess.id, dev.fluwy.app.data.ChatItem.Assistant(text = "Pronto para editar o webhook **${h.name}** (`${h.slug}`). O que você quer mudar?", final = true))
                    nav.navigate("chat/${sess.id}")
                }) { Text("Editar com IA") }
                TextButton({ WebhookHub.setEnabled(ctx, h.slug, !h.enabled) }) { Text(if (h.enabled) "Pausar" else "Ativar") }
                if (h.origin != HubWebhook.ORIGIN_WHATSAPP) TextButton({ confirmRemove = true }) { Text("Remover", color = c.err) }
            }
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
    if (list.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel("Gatilhos de webhook nos chats")
        list.forEach { t ->
            FluwyCard(onClick = { nav.navigate("chat/${t.sessionId}") }) {
                Text((app.store.session(t.sessionId)?.title ?: "Conversa") + " ← " + t.slug, fontWeight = FontWeight.SemiBold)
                Text("Quando: " + WebhookFilterLogic.summary(t.filter), fontSize = 12.sp, color = c.ink2)
                if (t.instruction.isNotBlank()) Text("Fazer: " + t.instruction.take(160), fontSize = 12.sp, color = c.ink3)
                Text("${if (t.enabled) "ativo" else "pausado"} · ${t.fired} disparo(s) · agrupa ${t.debounceSeconds} s · máx. ${t.maxPerHour}/h", fontSize = 11.sp, color = c.ink3)
                Row {
                    TextButton({ WebhookHub.queue(ctx).upsertChatTrigger(t.copy(enabled = !t.enabled)); WebhookHub.kick(); tick++ }) { Text(if (t.enabled) "Pausar" else "Ativar") }
                    TextButton({ WebhookHub.queue(ctx).removeChatTrigger(t.id); tick++ }) { Text("Remover", color = c.err) }
                }
            }
        }
    }
}
