package dev.fluwy.app.agent

/**
 * webapi_save só depois de um teste aprovado com o MESMO template+código. Não é política de segurança: a mensagem diz
 * exatamente o que difere (antes "RECUSADO: …" era lido como bloqueio de segurança pelo classificador). Puro (JVM).
 */
object WebApiSaveGate {
    fun key(urlTemplate: String, code: String): Int = (urlTemplate.trim() + "\u0000" + code.trim()).hashCode()

    fun untestedReason(passedTemplate: String?, template: String, anyPassed: Boolean): String = "ERRO: falta teste aprovado para salvar — " + when {
        !anyPassed -> "nenhum webapi_test PASSOU nesta conversa ainda; rode webapi_test e salve com os mesmos url_template/code."
        passedTemplate != null && passedTemplate.trim() != template.trim() -> "o url_template difere do testado (testado: ${passedTemplate.take(200)}); salve com o mesmo ou teste este."
        else -> "o code difere do último teste que PASSOU; teste este code ou salve o testado."
    }

    /**
     * A URL efetiva precisa refletir os args atuais quando o template é parametrizado (senão o "teste" reaproveitou a
     * consulta antiga). Devolve o motivo ou null.
     */
    fun urlMissesArgs(template: String, requestedUrl: String?, args: kotlinx.serialization.json.JsonObject): String? {
        if (requestedUrl.isNullOrBlank() || !WebApiTemplateRules.hasPlaceholders(template)) return null
        val vals = args.entries.filter { !it.key.startsWith("__") && (template.contains("args." + it.key) || template.contains("{{" + it.key) || template.contains("args['" + it.key)) }.mapNotNull { (it.value as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { p -> p.isString }?.content?.trim() }
            .filter { it.length >= 2 && template.contains(it).not() }
        if (vals.isEmpty()) return null
        val dec = runCatching { java.net.URLDecoder.decode(requestedUrl.replace("+", "%20"), "UTF-8") }.getOrDefault(requestedUrl)
        return if (vals.any { dec.contains(it, ignoreCase = true) }) null
            else "a URL usada ($requestedUrl) não contém os args atuais (${vals.joinToString()}); o template não usa args ou a página antiga foi reaproveitada"
    }
}
