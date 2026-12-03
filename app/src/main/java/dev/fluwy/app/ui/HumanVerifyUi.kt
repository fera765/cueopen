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

/**
 * Página bloqueada em tela cheia: a PRÓPRIA aba travada do pool de Web API (mesma instância e URL, sem recarregar),
 * reanexada à tela com foco, toque e teclado. Aba reciclada/sem chave → fallback: Browser do app (mesmo cookie store)
 * abrindo a mesma URL. Concluir confere nesta aba; resolvida → fecha sozinha; ainda com desafio → fica com o aviso.
 */
@Composable
fun HumanVerifyScreen(nav: NavController, id: String) {
    val c = Fluwy.c
    val app = FluwyApp.instance
    val all by HumanVerifications.all.collectAsStateWithLifecycle()
    val p = all[id]
    val tabAlive = androidx.compose.runtime.remember(id) { p?.let { dev.fluwy.app.browser.HumanVerifyTab.alive(it.tab) } ?: false }
    val key = p?.let { HumanVerifications.screenKey(it, BrowserFeatures.LOGIN_BROWSER_KEY, tabAlive) } ?: BrowserFeatures.LOGIN_BROWSER_KEY
    val fallback = p?.let { HumanVerifications.usesFallback(it, tabAlive) } ?: true
    LaunchedEffect(id) {
        val pp = p ?: return@LaunchedEffect
        runCatching { if (fallback) app.browserFor(key).navigate(pp.url) else dev.fluwy.app.browser.HumanVerifyTab.prepare(key, pp.url) }
            .onFailure { dev.fluwy.app.diag.ErrorLog.log("webapi", it, "abrir verificação humana") }
    }
    // Resolvida: a tela fecha sozinha (o card mostra "Verificação concluída").
    LaunchedEffect(p?.status) { if (p == null || p.status == Status.RESOLVED) nav.popBackStack() }
    // Ao fechar: a view sai da tela e volta ao palco offscreen do pool (a aba continua viva, travada até Concluir).
    androidx.compose.runtime.DisposableEffect(key) {
        onDispose {
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                runCatching { val h = app.browserFor(key); h.activeTab()?.webView?.let { v -> if (!dev.fluwy.app.browser.OffscreenStage.isStaged(v)) { (v.parent as? android.view.ViewGroup)?.removeView(v); h.ensureSized(v) } } }
            }
        }
    }
    Scaffold(containerColor = c.bg, topBar = {
        FluwyTopBar(p?.let { "Verificação — ${it.domain}" } ?: "Verificação", { nav.popBackStack() }) {
            TextButton({ p?.let { app.agent.completeHumanVerification(it.id) } }, enabled = p?.status == Status.PENDING) {
                Text(if (p?.status == Status.CHECKING) "Conferindo…" else "Concluir", color = c.accent, fontWeight = FontWeight.SemiBold)
            }
        }
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            Text(HumanVerifyText.screenHint(p, fallback), fontSize = 12.sp, color = if (p?.note.isNullOrBlank()) c.ink2 else c.err,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            Box(Modifier.weight(1f).fillMaxWidth()) {
                androidx.compose.ui.viewinterop.AndroidView(factory = { ctx2 -> attachForHuman(app.browserFor(key).view(ctx2)) }, modifier = Modifier.fillMaxSize())
            }
        }
    }
}

/** Anexa a WebView à tela: tira de qualquer pai anterior, ocupa tudo e recebe foco/toque/teclado. */
private fun attachForHuman(v: android.webkit.WebView): android.webkit.WebView {
    (v.parent as? android.view.ViewGroup)?.removeView(v)
    v.layoutParams = android.view.ViewGroup.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
    v.visibility = android.view.View.VISIBLE
    v.alpha = 1f
    v.isFocusable = true; v.isFocusableInTouchMode = true; v.isClickable = true
    v.post { v.requestFocus(android.view.View.FOCUS_DOWN) }
    return v
}
