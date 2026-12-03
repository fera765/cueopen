package dev.fluwy.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import dev.fluwy.app.FluwyApp
import dev.fluwy.app.agent.selfimprove.SelfImprovePolicy
import dev.fluwy.app.agent.selfimprove.SelfImproveStore
import dev.fluwy.app.ui.FluwyField
import dev.fluwy.app.ui.FluwyTopBar
import dev.fluwy.app.ui.SectionLabel
import dev.fluwy.app.ui.theme.Fluwy

/** Configurações > Autoevolução: repositório do Fluwy, token GitHub (cifrado) e liga/desliga (padrão desligado). */
@Composable
fun SelfImproveScreen(nav: NavController) {
    val c = Fluwy.c
    val cfg = remember { SelfImproveStore(FluwyApp.instance) }
    var enabled by remember { mutableStateOf(cfg.enabled) }
    var owner by remember { mutableStateOf(cfg.owner) }
    var repo by remember { mutableStateOf(cfg.repo) }
    var token by remember { mutableStateOf("") }
    var hasToken by remember { mutableStateOf(cfg.hasToken()) }
    var msg by remember { mutableStateOf("") }
    Scaffold(containerColor = c.bg, topBar = { FluwyTopBar("Autoevolução", { nav.popBackStack() }) }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("O agente geral pode propor melhorias no código do Fluwy: clona o repositório no Linux do app, cria a branch fluwy-self/…, edita só caminhos permitidos (nunca prompts, schemas de ferramentas, cofre, confirmações, guards de segurança, manifesto, build ou CI) e, com a sua aprovação no chat, abre um Pull Request. Nunca faz merge nem push na branch principal; o APK novo sai do CI depois que você aceitar o PR. No máximo 1 PR aberto por vez.",
                fontSize = 12.sp, color = c.ink2)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Ativar autoevolução", fontSize = 14.sp, modifier = Modifier.weight(1f))
                Switch(enabled, { enabled = it; cfg.enabled = it })
            }
            FluwyField(owner, { owner = it }, label = "Dono do repositório (owner)")
            FluwyField(repo, { repo = it }, label = "Repositório (name)")
            FluwyField(token, { token = it }, label = if (hasToken) "Token GitHub salvo (digite para trocar)" else "Token GitHub (escopo repo / pull requests)", password = true)
            Text("O token fica cifrado no aparelho (Keystore) e nunca vai ao modelo, a logs ou ao terminal.", fontSize = 11.sp, color = c.ink2)
            Row {
                TextButton({
                    if (!SelfImprovePolicy.validRepo(owner.trim(), repo.trim())) { msg = "Owner/repositório inválidos."; return@TextButton }
                    cfg.owner = owner; cfg.repo = repo
                    if (token.isNotBlank()) { cfg.setToken(token); token = ""; hasToken = true }
                    msg = "Salvo."
                }) { Text("Salvar") }
                if (hasToken) TextButton({ cfg.setToken(""); hasToken = false; msg = "Token removido." }) { Text("Remover token") }
            }
            if (msg.isNotBlank()) Text(msg, fontSize = 12.sp, color = c.ink2)
        }
    }
}

/** Bloco do painel Aprendizado: propostas de autoevolução e link para a configuração. */
internal fun selfImproveItems(scope: LazyListScope, open: () -> Unit) {
    val records = SelfImproveStore(FluwyApp.instance).records()
    scope.item { SectionLabel("Autoevolução (${records.size})") }
    scope.item { TextButton(open) { Text("Configurar autoevolução") } }
    scope.items(records.size, key = { "si" + records[it].branch }) { i ->
        val r = records[i]
        val c = Fluwy.c
        val uri = LocalUriHandler.current
        Column {
            Text("${r.state} · ${r.branch}", fontSize = 11.sp, color = c.ink2)
            Text(r.goal, fontSize = 13.sp, color = c.ink)
            if (r.prUrl.isNotBlank()) TextButton({ runCatching { uri.openUri(r.prUrl) } }) { Text("Abrir PR #${r.prNumber}") }
        }
    }
}
