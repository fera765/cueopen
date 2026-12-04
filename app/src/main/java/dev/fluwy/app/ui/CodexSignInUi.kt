package dev.fluwy.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import dev.fluwy.app.FluwyApp
import dev.fluwy.app.llm.ProviderCatalog
import dev.fluwy.app.llm.codex.CodexInstaller
import dev.fluwy.app.llm.codex.CodexLoginState
import dev.fluwy.app.llm.codex.CodexProvider
import dev.fluwy.app.ui.theme.Fluwy
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** ChatGPT (Codex): instalar o Codex oficial no Linux do app, entrar por código, ver uso/reset e sair. */
@Composable
fun CodexSignIn(p: ProviderCatalog.Preset, onKey: (String) -> Unit) {
    val app = FluwyApp.instance
    val c = Fluwy.c
    val ctx = LocalContext.current
    val clip = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val state by CodexProvider.state.collectAsState()
    val limits by CodexProvider.limits.collectAsState()
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { runCatching { CodexProvider.refresh() } }
    LaunchedEffect(state) {
        if (state is CodexLoginState.LoggedIn) {
            app.store.updateSettings { cur -> saveProviderKey(cur, p, CodexProvider.KEY).let { if (ProviderCatalog.activeId(it) == p.id) it else switchProvider(it, p) } }
            onKey(CodexProvider.KEY)
        }
    }
    fun act(block: suspend () -> Unit) { busy = true; scope.launch { runCatching { block() }; busy = false } }
    val btn = ButtonDefaults.buttonColors(containerColor = c.ink, contentColor = c.bg)
    when (val st = state) {
        CodexLoginState.NotInstalled -> {
            Text("Baixa o Codex oficial ${CodexInstaller.VERSION} (~115 MB, hash conferido) para o Linux do app.", fontSize = 12.sp, color = c.ink2)
            Button(enabled = !busy, onClick = { act { CodexProvider.install(); CodexProvider.refresh() } }, colors = btn, modifier = Modifier.fillMaxWidth()) { Text("Instalar Codex") }
        }
        is CodexLoginState.Installing -> Text(st.progress, fontSize = 12.sp, color = c.ink2)
        CodexLoginState.LoggedOut, is CodexLoginState.Failed -> {
            if (st is CodexLoginState.Failed) Text("Falhou: ${st.message}", fontSize = 12.sp, color = c.err)
            Button(enabled = !busy, onClick = { act { CodexProvider.startLogin() } }, colors = btn, modifier = Modifier.fillMaxWidth()) { Text("Entrar com ChatGPT (código)") }
        }
        CodexLoginState.Starting -> Text("Pedindo o código ao Codex…", fontSize = 12.sp, color = c.ink2)
        is CodexLoginState.AwaitingUser -> {
            Text("Abra o link, entre na sua conta e digite o código:", fontSize = 12.sp, color = c.ink2)
            Text(st.code, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = c.ink)
            Row {
                TextButton({ clip.setText(AnnotatedString(st.code)) }) { Text("Copiar código", fontSize = 13.sp) }
                TextButton({ runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(st.url)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) } }) { Text("Abrir link", fontSize = 13.sp) }
                TextButton({ act { CodexProvider.cancelLogin() } }) { Text("Cancelar", color = c.err, fontSize = 13.sp) }
            }
        }
        is CodexLoginState.LoggedIn -> {
            Text("Conectado" + (st.email?.let { " · $it" } ?: "") + (st.plan?.let { " · plano $it" } ?: ""), fontSize = 12.sp, color = c.ok)
            limits?.let { l ->
                val fmt = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault())
                listOfNotNull(l.primary?.let { "janela curta" to it }, l.secondary?.let { "semanal" to it }).forEach { (name, w) ->
                    Text("Uso $name: ${w.usedPercent}%" + (w.resetsAtMs?.let { " · reinicia ${fmt.format(Date(it))}" } ?: ""), fontSize = 12.sp, color = if (w.usedPercent >= 100) c.err else c.ink2)
                }
            }
            Row {
                TextButton({ act { CodexProvider.readLimits() } }) { Text("Atualizar uso", fontSize = 13.sp) }
                TextButton({ act {
                    CodexProvider.logout()
                    app.store.updateSettings { cur -> saveProviderKey(cur, p, "") }; onKey("")
                } }) { Text("Sair", color = c.err, fontSize = 13.sp) }
            }
        }
    }
}
