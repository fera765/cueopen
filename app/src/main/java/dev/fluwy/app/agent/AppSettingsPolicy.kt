package dev.fluwy.app.agent

import dev.fluwy.app.data.Settings
import dev.fluwy.app.data.ThemeMode

/**
 * Configurações que o Fluwy pode ler/alterar. Allowlist explícita: chaves, tokens, senhas, URLs de provedor,
 * OAuth, canais e proxies nunca aparecem nem mudam por aqui. Puro (testado na JVM).
 */
object AppSettingsPolicy {
    class Spec(
        val key: String, val description: String, val sensitive: Boolean,
        val read: (Settings) -> String,
        /** Devolve as configurações alteradas ou uma mensagem de erro. */
        val write: (Settings, String) -> Result<Settings>,
    )

    private fun intIn(v: String, min: Int, max: Int): Result<Int> =
        v.trim().toIntOrNull()?.takeIf { it in min..max }?.let { Result.success(it) }
            ?: Result.failure(IllegalArgumentException("valor deve ser inteiro entre $min e $max"))
    private fun bool(v: String): Result<Boolean> = when (v.trim().lowercase()) {
        "true", "1", "sim", "on", "ligado" -> Result.success(true)
        "false", "0", "nao", "não", "off", "desligado" -> Result.success(false)
        else -> Result.failure(IllegalArgumentException("valor deve ser true ou false"))
    }
    private val MODEL = Regex("[A-Za-z0-9._:/@+-]{1,120}")
    private fun model(v: String, allowEmpty: Boolean): Result<String> = v.trim().let {
        if ((allowEmpty && it.isEmpty()) || MODEL.matches(it)) Result.success(it) else Result.failure(IllegalArgumentException("id de modelo inválido"))
    }

    val SPECS: List<Spec> = listOf(
        Spec("model", "Modelo principal do agente", true, { it.model }) { s, v -> model(v, false).map { s.copy(model = it) } },
        Spec("fastModel", "Modelo rápido (títulos, resumos)", false, { it.fastModel }) { s, v -> model(v, false).map { s.copy(fastModel = it) } },
        Spec("fallbackModel", "Modelo alternativo em limite de requisições (vazio = desligado)", false, { it.fallbackModel }) { s, v -> model(v, true).map { s.copy(fallbackModel = it) } },
        Spec("disableThinking", "Desliga o raciocínio estendido do modelo", false, { it.disableThinking.toString() }) { s, v -> bool(v).map { s.copy(disableThinking = it) } },
        Spec("persistentMode", "Modo persistente: retoma sozinho após limites/erros recuperáveis, sem clicar continuar", false, { it.persistentMode.toString() }) { s, v -> bool(v).map { s.copy(persistentMode = it) } },
        Spec("sttModel", "Modelo de transcrição de áudio (ex.: whisper-1, whisper-large-v3)", false, { it.sttModel }) { s, v -> Result.success(s.copy(sttModel = v.trim().ifBlank { "whisper-1" })) },
        Spec("theme", "Tema: SYSTEM, LIGHT ou DARK", false, { it.theme.name }) { s, v ->
            ThemeMode.entries.firstOrNull { it.name.equals(v.trim(), true) }?.let { Result.success(s.copy(theme = it)) }
                ?: Result.failure(IllegalArgumentException("use SYSTEM, LIGHT ou DARK"))
        },
        Spec("autoApproveCommands", "Executa comandos do terminal sem pedir aprovação", true, { it.autoApproveCommands.toString() }) { s, v -> bool(v).map { s.copy(autoApproveCommands = it) } },
        Spec("userName", "Nome do usuário (saudação)", false, { it.userName }) { s, v ->
            v.trim().takeIf { it.length <= 60 }?.let { Result.success(s.copy(userName = it)) } ?: Result.failure(IllegalArgumentException("até 60 caracteres"))
        },
        Spec("notifyOnDone", "Notifica quando uma tarefa termina", false, { it.notifyOnDone.toString() }) { s, v -> bool(v).map { s.copy(notifyOnDone = it) } },
        Spec("contextBudget", "Orçamento de contexto em tokens antes de compactar (8000-400000)", false, { it.contextBudget.toString() }) { s, v -> intIn(v, 8_000, 400_000).map { s.copy(contextBudget = it) } },
        Spec("keepRecentMessages", "Mensagens recentes mantidas inteiras na compactação (2-100)", false, { it.keepRecentMessages.toString() }) { s, v -> intIn(v, 2, 100).map { s.copy(keepRecentMessages = it) } },
        Spec("armyConcurrency", "Especialistas simultâneos do exército (1-8)", false, { it.armyConcurrency.toString() }) { s, v -> intIn(v, 1, 8).map { s.copy(armyConcurrency = it) } },
        Spec("armyMaxNewSkills", "Skills novas por exército (0-50)", false, { it.armyMaxNewSkills.toString() }) { s, v -> intIn(v, 0, 50).map { s.copy(armyMaxNewSkills = it) } },
        Spec("workerTokenBudget", "Orçamento de tokens por worker (0 = ilimitado)", true, { it.workerTokenBudget.toString() }) { s, v ->
            v.trim().toLongOrNull()?.takeIf { it in 0..50_000_000 }?.let { Result.success(s.copy(workerTokenBudget = it)) } ?: Result.failure(IllegalArgumentException("inteiro entre 0 e 50000000"))
        },
        Spec("workerIdleMinutes", "Minutos sem progresso até encerrar um worker (1-240)", false, { it.workerIdleMinutes.toString() }) { s, v -> intIn(v, 1, 240).map { s.copy(workerIdleMinutes = it) } },
    )

    private val BY_KEY = SPECS.associateBy { it.key.lowercase() }

    /** Fragmentos que marcam uma chave como sensível: bloqueadas mesmo se um dia entrarem por engano na allowlist. */
    private val FORBIDDEN = listOf("apikey", "api_key", "bottoken", "accesstoken", "refreshtoken", "secret", "password", "senha", "oauth", "webhook", "url",
        "proxy", "provider", "orgid", "chatid", "channelid", "sandboxpackages")

    fun isForbiddenName(key: String): Boolean = FORBIDDEN.any { key.lowercase().contains(it) }

    fun spec(key: String): Spec? = BY_KEY[key.trim().lowercase()]?.takeUnless { isForbiddenName(it.key) }

    fun allowedKeys(): List<String> = SPECS.map { it.key }.filterNot(::isForbiddenName)

    /** Linhas "chave = valor — descrição" das chaves permitidas. */
    fun list(s: Settings): String = SPECS.filterNot { isForbiddenName(it.key) }.joinToString("\n") {
        "${it.key} = ${it.read(s)} — ${it.description}" + if (it.sensitive) " (pede confirmação)" else ""
    }

    sealed class Change {
        data class Ok(val settings: Settings, val old: String, val new: String) : Change()
        data class NeedsConfirm(val key: String, val old: String, val new: String) : Change()
        data class Refused(val reason: String) : Change()
    }

    fun apply(s: Settings, key: String, value: String, confirmed: Boolean): Change {
        val sp = spec(key) ?: return Change.Refused("chave não permitida: $key. Permitidas: ${allowedKeys().joinToString()}")
        val next = sp.write(s, value).getOrElse { return Change.Refused("${sp.key}: ${it.message}") }
        val old = sp.read(s); val new = sp.read(next)
        if (sp.sensitive && !confirmed) return Change.NeedsConfirm(sp.key, old, new)
        return Change.Ok(next, old, new)
    }

    /** Telas para onde o Fluwy pode levar o usuário → rota do NavHost. */
    fun route(screen: String, id: String = ""): String? {
        val safeId = id.trim().takeIf { it.matches(Regex("[A-Za-z0-9_.:-]{1,80}")) }
        return when (screen.trim().lowercase()) {
            "home", "inicio", "início" -> "home"
            "chat", "session", "sessao", "sessão", "secao", "seção" -> safeId?.let { "chat/$it" }
            "settings", "configuracoes", "configurações" -> "settings"
            "settings_ai", "modelos", "ia" -> "settings/ai"
            "connectors", "conectores" -> "connectors"
            "workflows", "fluxos" -> safeId?.let { "workflow/$it" } ?: "workflows"
            "skills" -> "skills"
            "scheduled", "agendadas", "tarefas" -> "scheduled"
            "memory", "memoria", "memória" -> "memory"
            "files", "arquivos" -> "files"
            "pages" -> "pages"
            "browser" -> "browserhub"
            "usage", "uso" -> "usage"
            else -> null
        }
    }
}
