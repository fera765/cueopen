package dev.fluwy.app.workflow

import dev.fluwy.app.workflow.WfCatalog.CAT_LOGIC

/** Schema dos nós de fluxo com paridade n8n (Switch, Merge, Split in Batches, Wait, Code). Executores em [WfNodesFlow]. */
object WfFlowTypes {
    private val OPS = listOf("equals" to "igual a", "not_equals" to "diferente de", "contains" to "contém", "not_contains" to "não contém",
        "gt" to "maior que", "lt" to "menor que", "empty" to "está vazio", "not_empty" to "não está vazio", "regex" to "casa com regex")

    val all: List<WfNodeType> = listOf(
        WfNodeType("switch", "Switch", CAT_LOGIC, "Escolhe o caminho pela 1ª regra que casar (saídas 0–3) ou \"fallback\". Como o Switch do n8n.", 0xFFFF5C8A, "branch",
            fields = listOf(WfField("value", "Valor", WfField.Kind.TEXT, "Ex.: {{ \$json.status }}", default = "{{ \$json.status }}", required = true)) +
                (0 until 4).flatMap { n -> listOf(
                    WfField("op$n", "Regra $n · operador", WfField.Kind.SELECT, options = OPS, default = "equals"),
                    WfField("rule$n", "Regra $n · comparar com", WfField.Kind.TEXT, "Vazio = regra desligada")) } +
                WfField("mode", "Quando várias casam", WfField.Kind.SELECT, options = listOf("first" to "Só a primeira", "all" to "Todas"), default = "first"),
            ports = listOf("0", "1", "2", "3", "fallback")),
        WfNodeType("merge", "Merge", CAT_LOGIC, "Junta duas entradas: anexar, combinar por posição, combinar por campo igual ou escolher uma entrada.", 0xFF00B8A9, "set",
            fields = listOf(
                WfField("mode", "Modo", WfField.Kind.SELECT, options = listOf("append" to "Anexar (todos os itens)", "combine_index" to "Combinar por posição",
                    "combine_key" to "Combinar por campo igual", "input1" to "Usar só a entrada 1", "input2" to "Usar só a entrada 2"), default = "append"),
                WfField("key", "Campo de junção (modo por campo)", WfField.Kind.TEXT, "Ex.: id"),
            )),
        WfNodeType("split_batches", "Loop em lotes", CAT_LOGIC, "Split in Batches / Loop Over Items: \"loop\" recebe um item por lote ({{ \$json.items }}, {{ \$json.batch }}) e os nós seguintes rodam uma vez por lote; \"done\" recebe todos os itens no fim.", 0xFF00B8A9, "set",
            fields = listOf(WfField("size", "Itens por lote", WfField.Kind.NUMBER, default = "10")),
            ports = listOf("loop", "done")),
        WfNodeType("wait", "Wait", CAT_LOGIC, "Espera um tempo (segundos/minutos/horas) ou até um horário, até 60 min por execução.", 0xFF56CCF2, "timer",
            fields = listOf(
                WfField("mode", "Esperar", WfField.Kind.SELECT, options = listOf("time" to "Um intervalo", "until" to "Até um horário"), default = "time"),
                WfField("amount", "Quanto", WfField.Kind.NUMBER, default = "5"),
                WfField("unit", "Unidade", WfField.Kind.SELECT, options = listOf("seconds" to "segundos", "minutes" to "minutos", "hours" to "horas"), default = "seconds"),
                WfField("until", "Horário (HH:mm)", WfField.Kind.TIME),
            )),
        WfNodeType("code", "Code (expressões)", CAT_LOGIC, "Monta a saída com um modelo JSON de expressões {{ … }} — por item ou uma vez com todos os itens (lista = vários itens). Sem JavaScript.", 0xFFB57BFF, "set",
            fields = listOf(
                WfField("mode", "Rodar", WfField.Kind.SELECT, options = listOf("each" to "Uma vez por item", "all" to "Uma vez com todos"), default = "each"),
                WfField("code", "Modelo de saída", WfField.Kind.MULTILINE, "Ex.: {\"total\": \"{{ \$json.preco + \$json.frete }}\", \"nome\": \"{{ \$json.nome.toUpperCase() }}\"} ou {{ \$items(\"HTTP\") }}", required = true),
            )),
    )
}
