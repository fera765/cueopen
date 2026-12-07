package dev.fluwy.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.fluwy.app.FluwyApp
import dev.fluwy.app.ui.theme.Fluwy
import dev.fluwy.app.workflow.WfApiHubArgs
import dev.fluwy.app.workflow.WfHttpMode

/** Nome exibido na paleta/editor (o nó "webapi" aparece como "API Hub"). */
internal fun wfDisplayTitle(type: String, title: String): String = if (type == "webapi") "API Hub" else title

/** Nó Requisição HTTP: escolha entre Automático, Site (Lince) e API (curl). */
@Composable
internal fun HttpModePanel(cfg: Map<String, String>, onCfg: (Map<String, String>) -> Unit) {
    val c = Fluwy.c
    val mode = cfg["mode"].orEmpty().ifBlank { "auto" }
    Text("Modo", fontSize = 12.sp, color = c.ink2)
    Row(Modifier.fillMaxWidth().horizontalScrollIfNeeded(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        WfHttpMode.MODES.forEach { (k, t) -> Chip(t, selected = mode == k) { onCfg(cfg + ("mode" to k)) } }
    }
    Text(when (mode) {
        "site" -> "Lê a página pelo Lince (navegador do app): devolve título, texto limpo e links."
        "api" -> "Chama pelo curl no Linux do app (sem Linux, usa o cliente do app). JSON da resposta fica em data."
        else -> "Decide sozinho: POST/PUT/PATCH/DELETE, cabeçalho de autenticação ou JSON → API; página HTML → Lince."
    }, fontSize = 11.sp, color = c.ink3)
}

/** Nó API Hub: seletor das APIs (embutidas + salvas) e um campo por argumento, montando o JSON "args". */
@Composable
internal fun ApiHubPanel(cfg: Map<String, String>, onCfg: (Map<String, String>) -> Unit) {
    val c = Fluwy.c
    val app = FluwyApp.instance
    val apis = remember { runCatching { dev.fluwy.app.browser.WebApiHub.enabled(app) }.getOrDefault(emptyList()).sortedBy { it.name.lowercase() } }
    var filter by remember { mutableStateOf("") }
    val slug = cfg["api"].orEmpty().trim()
    val chosen = apis.firstOrNull { it.slug == slug }
    Text("API do API Hub", fontSize = 12.sp, color = c.ink2)
    if (apis.isEmpty()) { Text("Nenhuma API ativa no API Hub.", fontSize = 12.sp, color = c.warn); return }
    FluwyField(filter, { filter = it }, "Buscar API")
    val shown = apis.filter { a -> filter.isBlank() || (a.slug + " " + a.name + " " + a.description).contains(filter.trim(), ignoreCase = true) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        (listOfNotNull(chosen) + shown.filter { it.slug != slug }).take(30).forEach { a ->
            Chip("${a.name.ifBlank { a.slug }} · ${a.slug}", selected = a.slug == slug) {
                onCfg(cfg + ("api" to a.slug) + ("args" to if (a.slug == slug) cfg["args"].orEmpty() else "{}"))
            }
        }
    }
    if (chosen == null) { if (slug.isNotBlank()) Text("\"$slug\" não está ativa no API Hub.", fontSize = 12.sp, color = c.warn); return }
    if (chosen.description.isNotBlank()) Text(chosen.description, fontSize = 11.sp, color = c.ink3)
    if (chosen.params.isEmpty()) { Text("Esta API não tem argumentos.", fontSize = 11.sp, color = c.ink3); return }
    Text("Argumentos (aceitam {{...}})", fontSize = 12.sp, color = c.ink2)
    val argsJson = cfg["args"].orEmpty()
    val parsed = WfApiHubArgs.parse(argsJson)
    chosen.params.forEach { p ->
        FluwyField(WfApiHubArgs.fieldValue(parsed, p.name), { v -> onCfg(cfg + ("args" to WfApiHubArgs.set(cfg["args"].orEmpty(), chosen.params, p.name, v))) },
            p.name + if (p.required) " *" else "")
        val hint = listOf(p.description, p.type.takeIf { it != "string" }.orEmpty(), p.default.takeIf { it.isNotBlank() }?.let { "padrão: $it" }.orEmpty()).filter { it.isNotBlank() }.joinToString(" · ")
        if (hint.isNotBlank()) Text(hint, fontSize = 11.sp, color = c.ink3)
    }
    val missing = WfApiHubArgs.missing(argsJson, chosen.params)
    if (missing.isNotEmpty()) Text("Obrigatórios vazios: ${missing.joinToString(", ")}", fontSize = 11.sp, color = c.warn)
    Text("Saída: o JSON da API (ex.: {{ \$json.results }}) segue para o próximo nó.", fontSize = 11.sp, color = c.ink3)
}
