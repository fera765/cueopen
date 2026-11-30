package dev.fluwy.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.fluwy.app.ui.theme.Fluwy
import dev.fluwy.app.webhooks.FilterRule
import dev.fluwy.app.webhooks.WebhookFilter
import dev.fluwy.app.webhooks.WebhookFilterLogic
import dev.fluwy.app.webhooks.WebhookFilterParser
import kotlinx.serialization.json.JsonElement

/**
 * Editor de filtro estruturado (campo/operador/valor) — usado no nó "Webhook do API Hub".
 * Converte condição em texto, valida contra o schema e mostra prévia (exemplo + eventos recentes).
 */
@Composable
fun WebhookFilterEditor(fields: List<Pair<String, String>>, filter: WebhookFilter, sample: JsonElement?, recent: List<JsonElement>, onChange: (WebhookFilter) -> Unit) {
    val c = Fluwy.c
    val names = fields.map { it.first }
    var condition by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Filtro (opcional): só dispara quando o evento casar", fontSize = 12.sp, color = c.ink2)
        Row(verticalAlignment = Alignment.CenterVertically) {
            FluwyField(condition, { condition = it }, "Condição em texto", Modifier.weight(1f))
            TextButton(enabled = condition.isNotBlank(), onClick = { onChange(WebhookFilterParser.parse(condition, names)) }) { Text("Converter") }
        }
        filter.rules.forEachIndexed { i, r ->
            RuleRow(r, names, onChange = { nr -> onChange(filter.copy(rules = filter.rules.toMutableList().also { it[i] = nr })) },
                onRemove = { onChange(filter.copy(rules = filter.rules.filterIndexed { j, _ -> j != i })) })
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Chip("+ Regra") { onChange(filter.copy(rules = filter.rules + FilterRule(names.firstOrNull().orEmpty(), "contains", ""))) }
            Chip("Todas (E)", selected = filter.mode != "any") { onChange(filter.copy(mode = "all")) }
            Chip("Qualquer (OU)", selected = filter.mode == "any") { onChange(filter.copy(mode = "any")) }
            if (filter.rules.isNotEmpty() || filter.text.isNotBlank()) Chip("Limpar") { onChange(WebhookFilter()) }
        }
        if (filter.text.isNotBlank()) FluwyField(filter.text, { onChange(filter.copy(text = it)) }, "Palavras que precisam aparecer (fallback)")
        val p = remember(filter, fields, recent) { WebhookFilterLogic.preview(filter, names, fields.toMap(), sample, recent) }
        Text("Prévia: " + p.summary, fontSize = 12.sp, color = c.ink2)
        p.problems.forEach { Text("• $it", fontSize = 11.sp, color = c.err) }
        if (p.problems.isEmpty()) Text((if (sample != null) "Exemplo: " + (if (p.sampleMatches) "casa" else "não casa") + " · " else "") +
            "${p.matched} de ${p.total} evento(s) recente(s) casam", fontSize = 11.sp, color = c.ink3)
    }
}

@Composable
private fun RuleRow(r: FilterRule, fields: List<String>, onChange: (FilterRule) -> Unit, onRemove: () -> Unit) {
    val c = Fluwy.c
    var fieldMenu by remember { mutableStateOf(false) }
    var opMenu by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Box {
                Chip(r.field.ifBlank { "campo" }) { fieldMenu = true }
                DropdownMenu(fieldMenu, { fieldMenu = false }) {
                    fields.forEach { f -> DropdownMenuItem(text = { Text(f) }, onClick = { fieldMenu = false; onChange(r.copy(field = f)) }) }
                }
            }
            Box {
                Chip(WebhookFilterLogic.OP_LABEL[r.op] ?: r.op) { opMenu = true }
                DropdownMenu(opMenu, { opMenu = false }) {
                    WebhookFilterLogic.OP_LABEL.forEach { (op, label) -> DropdownMenuItem(text = { Text(label) }, onClick = { opMenu = false; onChange(r.copy(op = op)) }) }
                }
            }
            TextButton(onRemove) { Text("Remover", color = c.err, fontSize = 12.sp) }
        }
        if (r.op !in setOf("exists", "not_exists"))
            FluwyField(r.value, { onChange(r.copy(value = it)) }, when (r.op) {
                "in", "not_in", "contains", "not_contains" -> "Valor (alternativas separadas por |)"
                "before", "after" -> "Data (AAAA-MM-DD, DD/MM/AAAA, hoje, 7d)"
                "regex" -> "Regex (máx. 200 caracteres)"
                else -> "Valor"
            })
    }
}
