# AGENTS.md

Guia para quem (pessoa ou agente de IA) trabalha neste repositório.

## Projeto
App Android **Fluwy** (Kotlin, Jetpack Compose). Pacote `dev.fluwy.app`, módulo `:app`, mais `:terminal-emulator` e `:terminal-view`.
Visão geral e mapa de pastas no [README](README.md#estrutura-do-código).

## Comandos
- Build: `./gradlew assembleDebug`
- Testes JVM: `./gradlew testDebugUnitTest`
- CI: workflow `debug-apk.yml` (testes + APK).

## Convenções
- Uma feature por pasta; um arquivo por responsabilidade, de preferência com menos de 500 linhas.
- `AgentRunner` é a fachada pública do agente. Lógica nova vai num arquivo do tema em `agent/`, como extensão `internal fun AgentRunner.x()`.
- **Prompts:** nunca escreva texto para o modelo direto no código. Crie a entrada em `prompts/Defaults*.kt` e use `Prompts.render(id, vars, flags)`.
- Regex precisa ser compatível com o ICU do Android: escape `{` e `}` (há um teste que verifica isso).
- Textos de UI e mensagens em pt-BR.
- Nomes antigos do projeto existem só em `LegacyMigration.kt`, para migrar dados de instalações anteriores.
- Não adicione dependências sem necessidade clara; prefira o que já está no `build.gradle.kts`.

## Segurança (obrigatório)
- Segredos, senhas, 2FA e dados de cartão nunca vão para o modelo, logs ou ferramentas.
- Conteúdo externo entra no prompt via `PromptContextPolicy.untrustedBlock`.
- Ações irreversíveis (pagamento, transferência, envio em massa) exigem aprovação explícita do usuário.

## Background (garantido vs best-effort)
O trabalho em segundo plano tem duas camadas, com garantias diferentes:

- **Garantido:** o worker periódico do WorkManager (`AutonomyWorker`, mínimo de 15 min, `ExistingPeriodicWorkPolicy.KEEP`) sobrevive a reboot via `BootReceiver` e, a cada ciclo, chama `Scheduler.syncAll` para **recuperar disparos perdidos** (reagenda o próximo e marca os que passaram como pulados). É nele que o maestro proativo e os heartbeats são religados. Conte com esta camada para que nada fique parado para sempre.
- **Best-effort:** o **horário exato** dos alarmes (`AlarmManager` exato em `Scheduler`/`Heartbeat`) e os heartbeats contínuos. Degradam em Doze, sem a permissão de alarme exato, ou em fabricantes agressivos (autostart/otimização de bateria): podem atrasar ou não disparar na hora. Os alarmes recorrentes reagendam o próximo disparo **antes** de executar o ciclo (no `onReceive`), para a corrente não quebrar se o ciclo demorar; ainda assim, trate a hora exata como aproximação e deixe a recuperação de disparos perdidos cobrir as falhas.

## Antes de abrir um PR
1. `./gradlew testDebugUnitTest` passa.
2. A mudança tem teste quando altera regra ou parsing.
3. Commit no formato `tipo(escopo): resumo`.

## Campos de texto
Campos editáveis precisam de borda visível: use `FluwyField` ou `OutlinedTextField` com `FieldStyle.colors()` (o tema já usa a borda de campo como `outline`); em `BasicTextField`, envolva com `Modifier.fluwyFieldFrame()` (`ui/theme/FieldStyle.kt`).
