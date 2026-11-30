package dev.fluwy.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fluwy.app.browser.WaLocalServer
import dev.fluwy.app.ui.theme.Fluwy
import dev.fluwy.app.webhooks.WebhookTunnel
import dev.fluwy.app.webhooks.WebhookTunnelConfig
import dev.fluwy.app.webhooks.WebhookTunnelPolicy

/** "Receber da internet (túnel)": desligado por padrão, com a conta do próprio usuário, avisos e confirmação explícita. */
@Composable
fun WebhookTunnelSection() {
    val c = Fluwy.c
    val ctx = LocalContext.current
    val st by WebhookTunnel.status.collectAsStateWithLifecycle()
    var cfg by remember { mutableStateOf(WebhookTunnel.config(ctx)) }
    var open by remember { mutableStateOf(false) }
    var token by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    var problems by remember { mutableStateOf(emptyList<String>()) }
    FluwyCard {
        Text("Receber da internet (túnel)", fontWeight = FontWeight.SemiBold)
        Text(if (cfg.enabled) "Ligado · ${cfg.provider} · " + (st.baseUrl ?: st.note.ifBlank { "conectando…" }) else "Desligado (padrão). Webhooks push só recebem de apps deste aparelho.",
            fontSize = 12.sp, color = if (cfg.enabled && st.running) c.accent else c.ink2)
        if (cfg.enabled && st.note.isNotBlank() && st.baseUrl == null) Text(st.note, fontSize = 11.sp, color = c.err)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (cfg.enabled) Chip("Desligar túnel") { WebhookTunnel.disable(ctx); cfg = WebhookTunnel.config(ctx) }
            else Chip(if (open) "Fechar" else "Configurar") { open = !open }
        }
        if (open && !cfg.enabled) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Chip("Cloudflare Tunnel", selected = cfg.provider == WebhookTunnelConfig.PROVIDER_CLOUDFLARE) { cfg = cfg.copy(provider = WebhookTunnelConfig.PROVIDER_CLOUDFLARE) }
                Chip("ngrok", selected = cfg.provider == WebhookTunnelConfig.PROVIDER_NGROK) { cfg = cfg.copy(provider = WebhookTunnelConfig.PROVIDER_NGROK) }
            }
            Text(if (cfg.provider == WebhookTunnelConfig.PROVIDER_CLOUDFLARE)
                "No painel Zero Trust da Cloudflare, crie um túnel, copie o token e adicione um Public Hostname apontando para http://localhost:${WaLocalServer.GATE_PORT}."
                else "Use o authtoken da sua conta ngrok (dashboard › Your Authtoken). Domínio reservado é opcional.", fontSize = 11.sp, color = c.ink3)
            FluwyField(token, { token = it }, if (WebhookTunnel.hasToken(ctx)) "Token (guardado no cofre; preencha para trocar)" else "Token / authtoken", password = true)
            FluwyField(cfg.hostname, { cfg = cfg.copy(hostname = it) }, if (cfg.provider == WebhookTunnelConfig.PROVIDER_CLOUDFLARE) "Hostname público (ex.: hooks.seudominio.com)" else "Domínio ngrok (opcional)")
            Button(onClick = {
                if (token.isNotBlank()) runCatching { WebhookTunnel.saveToken(ctx, token) }.onFailure { problems = listOf("não consegui gravar no cofre") }
                token = ""; confirm = true
            }) { Text("Ligar túnel…") }
            problems.forEach { Text("• $it", fontSize = 11.sp, color = c.err) }
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("Expor webhooks na internet?") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { WebhookTunnelPolicy.WARNINGS.forEach { Text("• $it", fontSize = 13.sp) } } },
        confirmButton = { TextButton({
            confirm = false
            problems = WebhookTunnel.enable(ctx, cfg.copy(acknowledgedAt = System.currentTimeMillis()))
            cfg = WebhookTunnel.config(ctx); if (problems.isEmpty()) open = false
        }) { Text("Entendi, ligar", color = c.err) } },
        dismissButton = { TextButton({ confirm = false }) { Text("Cancelar") } })
}
