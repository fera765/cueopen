package dev.fluwy.app.agent

/** Confirmação de workflow_manage create: aceita true/"sim"/1 e monta o resumo curto do fluxo para o usuário. Puro. */
object WorkflowConfirm {
    private val YES = setOf("true", "1", "sim", "yes", "confirmado", "ok")

    fun confirmed(v: String?): Boolean = v?.trim()?.lowercase() in YES

    /** "Nome · gatilho → passo → passo" a partir do workflow_json (texto); vazio/inválido vira aviso curto. */
    fun summary(workflowJson: String): String = runCatching {
        val j = kotlinx.serialization.json.Json.parseToJsonElement(workflowJson.ifBlank { "{}" }) as kotlinx.serialization.json.JsonObject
        fun str(e: kotlinx.serialization.json.JsonElement?) = (e as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()
        val nodes = (j["nodes"] as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull { it as? kotlinx.serialization.json.JsonObject }
        val steps = nodes.joinToString(" → ") { n -> str(n["label"]).ifBlank { str(n["type"]) } + " [" + str(n["type"]) + "]" }
        "Fluxo \"" + str(j["name"]).ifBlank { "Novo fluxo" } + "\": " + steps.ifBlank { "(sem nós)" }
    }.getOrDefault("(workflow_json inválido)")
}
