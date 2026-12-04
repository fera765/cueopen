package dev.fluwy.app.agent

import dev.fluwy.app.llm.CredentialGate
import dev.fluwy.app.llm.ProviderRoute

/**
 * Teto da CONTA (ex.: plano do ChatGPT para este app): trocar para outro modelo da mesma credencial não adianta
 * (gpt-6-luna → gpt-5.6-luna batia o mesmo teto). Devolve o filtro "mesma credencial" só quando a conta está pausada.
 */
internal fun AgentRunner.accountCapped(failingKeys: String): (String) -> Boolean {
    if (CredentialGate.pausedUntil(failingKeys) == null) return { false }
    return { m -> runCatching { ProviderRoute.route(store.settings, m).first.apiKey == failingKeys }.getOrDefault(false) }
}
