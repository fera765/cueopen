package dev.fluwy.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp
import dev.fluwy.app.FluwyApp
import dev.fluwy.app.llm.ProviderCatalog
import dev.fluwy.app.llm.auth.CredentialStatus
import dev.fluwy.app.llm.auth.ProviderAuth
import dev.fluwy.app.llm.auth.ProviderDescriptors
import dev.fluwy.app.llm.auth.Siwc
import dev.fluwy.app.ui.theme.Fluwy
import kotlinx.coroutines.launch

/** Linha curta do card: método de autorização + termos do fornecedor. */
@Composable
fun ProviderMethodLine(id: String) {
    val d = ProviderDescriptors.of(id)
    Text(d.authKind.label + if (d.terms.isNotBlank()) " · ${d.terms}" else "", fontSize = 11.sp, color = Fluwy.c.ink3)
}

/** Sign in with ChatGPT: status vindo do cofre (nunca o token), entrar, desconectar e link de uso. */
@Composable
fun ChatGptSignIn(s: dev.fluwy.app.data.Settings, p: ProviderCatalog.Preset, onKey: (String) -> Unit) {
    val app = FluwyApp.instance
    val c = Fluwy.c
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tick by remember { mutableIntStateOf(0) }
    val status = remember(tick, s.apiKey, s.savedProviders) { ProviderAuth.status(p.id) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    Text("Status: ${status.label}", fontSize = 12.sp, color = if (status == CredentialStatus.NEEDS_LOGIN) c.err else c.ink2)
    Button(enabled = !busy, onClick = {
        busy = true; msg = "Abrindo o login do ChatGPT…"
        scope.launch {
            runCatching { ProviderAuth.signInChatGpt(ctx) }
                .onSuccess { k -> app.store.updateSettings { cur -> saveProviderKey(cur, p, k).let { if (ProviderCatalog.activeId(it) == p.id) it else switchProvider(it, p) } }; onKey(k); msg = "Conectado e ativado." }
                .onFailure { msg = "Falhou: " + (it.message ?: "login interrompido") }
            busy = false; tick++
        }
    }, colors = ButtonDefaults.buttonColors(containerColor = c.ink, contentColor = c.bg), modifier = Modifier.fillMaxWidth()) {
        Text(if (status == CredentialStatus.MISSING) "Entrar com ChatGPT" else "Entrar de novo com ChatGPT")
    }
    Row {
        if (status != CredentialStatus.MISSING) TextButton(enabled = !busy, onClick = {
            scope.launch {
                ProviderAuth.disconnect(p.id)
                app.store.updateSettings { cur -> if (ProviderAuth.sentinelId(providerCreds(cur, p.id).first) != null) saveProviderKey(cur, p, "") else cur }
                onKey(""); msg = "Desconectado."; tick++
            }
        }) { Text("Desconectar", color = c.err, fontSize = 13.sp) }
        TextButton({ runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(Siwc.USAGE_URL)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) } }) {
            Text("Ver uso do plano", color = c.ink2, fontSize = 13.sp)
        }
    }
    msg?.let { Text(it, fontSize = 12.sp, color = if (it.startsWith("Falhou")) c.err else c.ink2) }
}
