package dev.fluwy.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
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
import dev.fluwy.app.ui.theme.Fluwy
import dev.fluwy.app.webhooks.HubWebhook
import dev.fluwy.app.webhooks.WebhookHub
import dev.fluwy.app.webhooks.WebhookPollPolicy
import dev.fluwy.app.webhooks.WebhookSecurity
import dev.fluwy.app.webhooks.WebhookTunnel
import kotlinx.coroutines.delay

private fun hm(t: Long?) = t?.let { java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date(it)) } ?: "—"

/** Poll: última verificação / próxima, situação, intervalo, pausa por bateria e "Verificar agora". */
@Composable
fun WebhookPollPanel(h: HubWebhook) {
    val c = Fluwy.c
    val ctx = LocalContext.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(h.slug) { while (true) { delay(1_000); now = System.currentTimeMillis() } }
    val next = h.nextPollAt
    Text("Última verificação ${hm(h.lastPollAt)} · próxima " + (next?.let { hm(it) + if (it > now) " (em ${(it - now) / 1000} s)" else " (agora)" } ?: "—"),
        fontSize = 11.sp, color = c.ink2)
    Text("Situação: " + h.pollStatus.ifBlank { if (h.enabled) "iniciando" else "pausado" } + (if (h.failures > 0) " · ${h.failures} falha(s) seguidas" else ""),
        fontSize = 11.sp, color = if (h.failures > 0) c.err else c.ink3)
    val sec = WebhookPollPolicy.intervalMs(h) / 1000
    Row(Modifier.fillMaxWidth().horizontalScrollIfNeeded(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(15, 30, 60, 300, 900, 3600).forEach { s ->
            Chip(if (s < 60) "$s s" else "${s / 60} min", selected = sec == s.toLong()) { WebhookHub.setPollOptions(ctx, h.slug, intervalSeconds = s) }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Chip("Verificar agora") { WebhookHub.pollNow(ctx, h.slug) }
        Chip("Pausar em economia de bateria", selected = h.pauseOnPowerSave) { WebhookHub.setPollOptions(ctx, h.slug, pauseOnPowerSave = !h.pauseOnPowerSave) }
    }
}

/** URL pública (túnel) do webhook push, com copiar. */
@Composable
fun WebhookPublicUrl(h: HubWebhook, onNote: (String) -> Unit) {
    val c = Fluwy.c
    val clip = LocalClipboardManager.current
    val st by WebhookTunnel.status.collectAsStateWithLifecycle()
    val url = if (st.running) WebhookTunnel.publicUrl(h) else null
    if (url == null) return
    Text("URL pública (túnel) — qualquer um com ela pode enviar eventos:", fontSize = 11.sp, color = c.err)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(url.substringBeforeLast('/') + "/••••••", fontSize = 11.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
        IconButton({ clip.setText(AnnotatedString(url)); onNote("URL pública copiada") }) { Icon(Icons.Rounded.ContentCopy, "Copiar URL pública") }
    }
}

/** Botão + diálogo das falhas definitivas (dead-letter) do webhook: ver payload/erro, reenviar, descartar, reenviar todos. */
@Composable
fun WebhookDeadLetters(h: HubWebhook) {
    val c = Fluwy.c
    val ctx = LocalContext.current
    val rev by WebhookHub.rev.collectAsStateWithLifecycle()
    val dead = remember(rev, h.slug) { WebhookHub.deadLetters(ctx, h.slug) }
    var open by remember { mutableStateOf(false) }
    if (dead.isEmpty() && !open) return
    Chip("Falhas definitivas (${dead.size})") { open = true }
    if (!open) return
    AlertDialog(onDismissRequest = { open = false }, title = { Text("Falhas definitivas · ${h.name}") },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (dead.isEmpty()) Text("Nenhuma falha pendente.", fontSize = 13.sp, color = c.ink3)
                dead.forEach { (d, ev) ->
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(destLabel(d.target) + " · ${d.attempts} tentativa(s)", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                        Text("Erro: " + WebhookSecurity.redact(d.lastError).ifBlank { "—" }, fontSize = 11.sp, color = c.err)
                        Text(ev?.let { hm(it.receivedAt) + " · " + it.payload.take(600) } ?: "payload não está mais guardado", fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = c.ink2)
                        Row {
                            TextButton({ WebhookHub.retryDead(ctx, d) }, enabled = ev != null) { Text("Reenviar") }
                            TextButton({ WebhookHub.discardDead(ctx, d) }) { Text("Descartar", color = c.err) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton({ WebhookHub.retryAllDead(ctx, h.slug); open = false }, enabled = dead.isNotEmpty()) { Text("Reenviar todos") } },
        dismissButton = { Row {
            TextButton({ WebhookHub.discardAllDead(ctx, h.slug); open = false }, enabled = dead.isNotEmpty()) { Text("Descartar todos", color = c.err) }
            TextButton({ open = false }) { Text("Fechar") }
        } })
}

private fun destLabel(t: String) = when {
    t.startsWith("flow:") -> "Fluxo " + (dev.fluwy.app.workflow.WorkflowStore.flows.value.firstOrNull { it.id == t.removePrefix("flow:").substringBefore(':') }?.name ?: t.removePrefix("flow:").substringBefore(':'))
    t.startsWith("chat:") -> "Chat (gatilho ${t.removePrefix("chat:")})"
    else -> t
}
