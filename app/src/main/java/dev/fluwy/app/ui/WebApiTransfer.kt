package dev.fluwy.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.fluwy.app.FluwyApp
import dev.fluwy.app.browser.WebApiPackage
import dev.fluwy.app.browser.WebApiRunner
import dev.fluwy.app.data.WebApi
import dev.fluwy.app.ui.theme.Fluwy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Baixar e subir pacotes de Web API do hub (.fluwyapi.json). */
class WebApiTransfer(val download: (WebApi) -> Unit, val upload: () -> Unit)

@Composable
fun rememberWebApiTransfer(): WebApiTransfer {
    val ctx = LocalContext.current
    var pending by remember { mutableStateOf<WebApi?>(null) }
    var picked by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(WebApiPackage.MIME)) { uri ->
        val a = pending ?: return@rememberLauncherForActivityResult
        pending = null
        if (uri == null) return@rememberLauncherForActivityResult
        message = runCatching {
            ctx.contentResolver.openOutputStream(uri)?.use { it.write(WebApiPackage.export(a).toByteArray()) } ?: error("sem acesso ao arquivo")
            "Script de \"${a.name}\" salvo."
        }.getOrElse { "Não foi possível salvar: ${it.message}" }
    }
    val opener = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        picked = runCatching {
            ctx.contentResolver.openInputStream(uri)?.use { s -> s.readBytes().takeIf { it.size <= 512 * 1024 }?.decodeToString() ?: error("arquivo maior que 512 KB") }
        }.getOrElse { message = "Não foi possível ler o arquivo: ${it.message}"; null }
    }
    picked?.let { text -> InstallDialog(text) { picked = null } }
    message?.let { m -> AlertDialog(onDismissRequest = { message = null }, text = { Text(m) },
        confirmButton = { TextButton({ message = null }) { Text("OK") } }) }
    return remember {
        WebApiTransfer(
            download = { a -> pending = a; saver.launch(WebApiPackage.fileName(a)) },
            upload = { opener.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) },
        )
    }
}

/** Valida o pacote, testa de verdade e só então instala no hub. */
@Composable
private fun InstallDialog(text: String, onClose: () -> Unit) {
    val c = Fluwy.c
    val ctx = LocalContext.current
    val app = FluwyApp.instance
    val scope = rememberCoroutineScope()
    val parsed = remember(text) { WebApiPackage.parse(text) }
    if (parsed is WebApiPackage.Parsed.Invalid) {
        AlertDialog(onDismissRequest = onClose, title = { Text("Script rejeitado") },
            text = { Text(parsed.reasons.joinToString("\n") { "• $it" }) },
            confirmButton = { TextButton(onClose) { Text("OK") } })
        return
    }
    val ok = parsed as WebApiPackage.Parsed.Ok
    val api = ok.api
    val exists = remember { app.store.state.value.webApis.any { it.slug == api.slug } || dev.fluwy.app.browser.WebApiHub.find(ctx, api.slug) != null }
    var args by remember { mutableStateOf(ok.testArgs.toString()) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf("") }
    var installed by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = { if (!busy) onClose() }, title = { Text("Instalar ${api.name}") },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            Text("${api.slug} · ${api.description}", fontSize = 13.sp, color = c.ink2)
            if (exists) Text("Já existe uma API com este slug: ela será substituída se o teste passar.", fontSize = 12.sp, color = c.err, modifier = Modifier.padding(top = 6.dp))
            if (api.sensitive) Text("Esta API age fora do app: o teste roda em modo seguro (valida sem enviar nada).", fontSize = 12.sp, color = c.ink2, modifier = Modifier.padding(top = 6.dp))
            OutlinedTextField(args, { args = it }, label = { Text("Argumentos de teste (JSON)") }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                textStyle = androidx.compose.material3.MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
            if (result.isNotBlank()) Text(result.take(4_000), fontSize = 11.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(top = 8.dp))
        } },
        confirmButton = { TextButton(enabled = !busy && !installed, onClick = {
            val o = runCatching { Json.parseToJsonElement(args) as JsonObject }.getOrNull()
            if (o == null) { result = "Os argumentos de teste precisam ser um objeto JSON."; return@TextButton }
            WebApiPackage.missingTestArgs(api, o).takeIf { it.isNotEmpty() }?.let { result = "Preencha os obrigatórios para testar: ${it.joinToString()}"; return@TextButton }
            busy = true; result = ""
            scope.launch {
                val targs = if (api.sensitive) JsonObject(o + mapOf("__dry_run" to JsonPrimitive("true"), "confirmed" to JsonPrimitive("true"))) else o
                val out = runCatching { withContext(Dispatchers.IO) { dev.fluwy.app.browser.WebApiHub.dryOk(api.slug, dev.fluwy.app.browser.WebApiHub.execute(ctx, api, targs, dryRun = targs["__dry_run"]?.toString()?.contains("true") == true)) } }
                    .getOrElse { "erro: ${it.message}" }
                val contractErr = if (api.contract != null && o == api.contract.args) dev.fluwy.app.browser.WebApiLifecycle.gate(api.contract, out) else null
                if (WebApiPackage.passed(out) && contractErr == null) {
                    app.store.upsertWebApi(api.copy(state = dev.fluwy.app.browser.WebApiLifecycle.ACTIVE))
                    installed = true
                    result = "PASSOU e foi instalada no API Hub."
                } else result = "FALHOU — não instalei. Motivo: ${contractErr?.let { "contrato: $it" } ?: WebApiPackage.failureReason(out)}\n\n$out"
                busy = false
            }
        }) { Text(if (installed) "Instalada" else "Testar e instalar") } },
        dismissButton = { TextButton(enabled = !busy, onClick = onClose) { Text(if (installed) "Fechar" else "Cancelar") } })
}
