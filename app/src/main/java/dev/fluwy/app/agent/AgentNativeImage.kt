package dev.fluwy.app.agent

import dev.fluwy.app.data.ChatItem
import dev.fluwy.app.diag.ErrorLog
import dev.fluwy.app.llm.NativeImage
import dev.fluwy.app.llm.NativeImageClient
import dev.fluwy.app.llm.str
import dev.fluwy.app.llm.tool
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

/** Ferramenta image_generate: só existe quando o provedor/modelo ativo gera imagem nativamente. */
internal fun AgentRunner.nativeImageTool(model: String): JsonObject? {
    runCatching { NativeImageClient.plan(store.settings, model) }.getOrNull() ?: return null
    return tool("image_generate", dev.fluwy.app.prompts.Prompts.render("tool.image_generate"), buildJsonObject {
        put("prompt", str("Descrição da imagem"))
        put("path", str("Caminho de saída no workspace (opcional; padrão imagens/imagem-<hora>.png)"))
        put("caption", str("Legenda curta (opcional)"))
    }, listOf("prompt"))
}

internal suspend fun AgentRunner.nativeImageTools(inv: ToolInvocation): String? = with(inv) {
    if (call.name != "image_generate") return null
    val prompt = s("prompt").trim().ifEmpty { return "ERRO: informe prompt com a descrição da imagem." }
    val plan = NativeImageClient.plan(store.settings, model)
        ?: return "ERRO: o modelo ativo não gera imagem nativamente. Use um gerador do API Hub (webapi_list) ou crie por código."
    val img = try {
        NativeImageClient.generate(store.settings, model, plan, prompt).first()
    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
        ErrorLog.log("imagem", e, "geração nativa ${plan.kind}")
        return "ERRO: geração nativa falhou (${e.message}). Use o próximo caminho: gerador do API Hub (webapi_list) ou código."
    }
    val ws = sandbox.workspaceFor(sessionId)
    val rel = s("path").trim().removePrefix("/root/workspace/").trimStart('/')
        .ifEmpty { "imagens/imagem-${System.currentTimeMillis()}.${NativeImage.extension(img.mime)}" }
    val f = File(ws, rel).canonicalFile
    if (!f.path.startsWith(ws.canonicalPath + File.separator)) return "ERRO: path fora do workspace."
    f.parentFile?.mkdirs(); f.writeBytes(img.data)
    store.addItem(sessionId, ChatItem.Media(path = f.absolutePath, caption = s("caption").ifBlank { prompt.take(80) }))
    "Imagem gerada (${plan.model}) e exibida no chat: $rel"
}
