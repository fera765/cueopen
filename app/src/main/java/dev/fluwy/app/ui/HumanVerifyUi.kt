package dev.fluwy.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import dev.fluwy.app.FluwyApp
import dev.fluwy.app.agent.HumanVerifications
import dev.fluwy.app.agent.HumanVerifications.Status
import dev.fluwy.app.agent.completeHumanVerification
import dev.fluwy.app.browser.BrowserFeatures
import dev.fluwy.app.data.ChatItem
import dev.fluwy.app.ui.theme.Fluwy

/** Card "Verificação necessária — <site>": Resolver abre a página exata; Concluir confere e retoma a tarefa. */
@Composable
internal fun HumanVerifyCard(s: ChatItem.Step, nav: NavController?) {
    val c = Fluwy.c
    val all by HumanVerifications.all.collectAsStateWithLifecycle()
    val p = all[s.args]
    val done = p == null || p.status == Status.RESOLVED
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.surface).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(if (done) Icons.Rounded.CheckCircle else Icons.Rounded.Security, null, tint = if (done) c.ok else c.accent); Spacer(Modifier.width(8.dp))
            Text(if (p?.status == Status.RESOLVED) "Verificação concluída" else s.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        }
        Text(when {
            p == null -> "Verificação encerrada."
            p.status == Status.RESOLVED -> "O agente continuou a tarefa."
            p.status == Status.CHECKING -> "Conferindo se a verificação saiu…"
            p.note.isNotBlank() -> p.note
            else -> "O site pediu uma verificação que só você pode fazer. Resolva na página e toque em Concluir."
        }, fontSize = 12.sp, color = c.ink2)
        if (p != null && p.status == Status.PENDING) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ nav?.navigate("humanverify/${p.id}") }, colors = ButtonDefaults.buttonColors(containerColor = c.ink, contentColor = c.bg)) { Text("Resolver") }
            OutlinedButton({ FluwyApp.instance.agent.completeHumanVerification(p.id) }) { Text("Concluir") }
        }
    }
}

/** Página bloqueada em tela cheia, no browser do app (mesmos cookies das Web APIs), para o usuário resolver. */
@Composable
fun HumanVerifyScreen(nav: NavController, id: String) {
    val c = Fluwy.c
    val app = FluwyApp.instance
    val p = HumanVerifications.get(id)
    LaunchedEffect(id) { p?.let { runCatching { app.browserFor(BrowserFeatures.LOGIN_BROWSER_KEY).navigate(it.url) } } }
    Scaffold(containerColor = c.bg, topBar = {
        FluwyTopBar(p?.let { "Verificação — ${it.domain}" } ?: "Verificação", { nav.popBackStack() }) {
            TextButton({ p?.let { app.agent.completeHumanVerification(it.id) }; nav.popBackStack() }) {
                Text("Concluir", color = c.accent, fontWeight = FontWeight.SemiBold)
            }
        }
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            Text("Resolva a verificação na página (só você faz isso) e toque em Concluir.", fontSize = 12.sp, color = c.ink2,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            Box(Modifier.weight(1f)) { BrowserPane(BrowserFeatures.LOGIN_BROWSER_KEY) }
        }
    }
}
