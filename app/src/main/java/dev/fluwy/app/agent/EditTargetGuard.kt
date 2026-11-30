package dev.fluwy.app.agent

import dev.fluwy.app.data.EditTarget

/**
 * Chat de "edição com IA" vinculado a UM item ([EditTarget]). O agente tem as ferramentas normais (testar,
 * inspecionar, editar), mas as ferramentas que criam/alteram/apagam itens do MESMO tipo só agem sobre o alvo:
 * - salvar com o id do alvo → substitui o item;
 * - salvar com outro id que ainda não existe → RENOMEAÇÃO: grava no id novo e apaga o antigo (sem duplicar);
 * - salvar/alterar/apagar outro item que já existe, ou criar um item novo → recusado com mensagem clara.
 * Puro (sem Android) para ser testado na JVM.
 */
object EditTargetGuard {
    const val WEBAPI = "webapi"
    const val SKILL = "skill"
    const val WORKFLOW = "workflow"
    const val CONNECTOR = "connector"
    const val WEBHOOK = "webhook"

    /** Rótulo em pt-BR do tipo (usado nas mensagens ao modelo/usuário). */
    fun label(kind: String) = when (kind) { WEBAPI -> "Web API"; SKILL -> "skill"; WORKFLOW -> "fluxo"; CONNECTOR -> "conector"; WEBHOOK -> "webhook"; else -> kind }

    sealed class Decision {
        object Allow : Decision()
        /** Permitido; depois de salvar com sucesso, apagar [from] e passar o alvo para [to]. */
        data class Rename(val from: String, val to: String) : Decision()
        data class Refuse(val kind: String, val target: String, val requested: String, val op: String) : Decision()
    }

    /**
     * @param args argumentos já como texto (chave → valor).
     * @param exists diz se já existe um item desse tipo com o id dado.
     */
    fun check(target: EditTarget?, tool: String, args: Map<String, String>, exists: (String) -> Boolean): Decision {
        if (target == null) return Decision.Allow
        val t = target.id
        fun refuse(req: String, op: String) = Decision.Refuse(target.kind, t, req, op)
        return when (target.kind) {
            WEBAPI -> when (tool) {
                "webapi_save" -> saveDecision(t, args["slug"].orEmpty().trim(), exists, ::refuse)
                "webapi_promote" -> args["slug"].orEmpty().trim().let { if (it.isEmpty() || it == t) Decision.Allow else refuse(it, "alterar") }
                else -> Decision.Allow
            }
            SKILL -> when (tool) {
                "skill_create" -> refuse(args["description"].orEmpty().take(40).ifBlank { "nova" }, "criar")
                "skill_edit" -> args["name"].orEmpty().trim().let { if (it.equals(t, true)) Decision.Allow else refuse(it, "alterar") }
                else -> Decision.Allow
            }
            WORKFLOW -> if (tool != "workflow_manage") Decision.Allow else {
                val action = args["action"].orEmpty().trim().lowercase()
                val id = args["id"].orEmpty().trim()
                when (action) {
                    "list", "get", "validate", "test", "status" -> Decision.Allow
                    "create" -> if (id == t) Decision.Allow else refuse(id.ifBlank { "novo" }, "criar")
                    "delete" -> refuse(id.ifBlank { t }, "apagar")
                    else -> if (id.isEmpty() || id == t) Decision.Allow else refuse(id, "alterar")
                }
            }
            // Webhook: só o próprio item pode ser salvo/alterado (sem renomear nem apagar outros).
            WEBHOOK -> when (tool) {
                "webhook_save" -> args["slug"].orEmpty().trim().let { if (it.isEmpty() || it == t) Decision.Allow else refuse(it, if (exists(it)) "alterar" else "criar") }
                "webhook_delete" -> refuse(args["slug"].orEmpty().ifBlank { t }, "apagar")
                else -> Decision.Allow
            }
            CONNECTOR -> when (tool) {
                "connector_propose" -> refuse("novo", "criar")
                else -> Decision.Allow
            }
            else -> Decision.Allow
        }
    }

    private fun saveDecision(target: String, req: String, exists: (String) -> Boolean, refuse: (String, String) -> Decision): Decision = when {
        req.isEmpty() || req == target -> Decision.Allow
        exists(req) -> refuse(req, "alterar")
        else -> Decision.Rename(target, req)
    }
}
