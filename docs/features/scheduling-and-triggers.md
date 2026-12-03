# Agendamento, gatilhos e autonomia

## Propósito

Executar trabalho do agente sem o usuário estar no chat: tarefas agendadas (prompts recorrentes), gatilhos que acordam uma sessão quando surge um evento novo, e agentes autônomos com heartbeat periódico. Os gatilhos de fluxos estão em [workflows.md](workflows.md).

## Arquivos principais

| Arquivo | Papel |
|---|---|
| `scheduler/Scheduler.kt` | `Scheduler` (alarme por agenda, `syncAll`, pausar/retomar, executar agora), `ScheduleAlarmReceiver`, `AutonomyWorker` (15 min), `BootReceiver`, `QuietRun`. |
| `scheduler/ScheduledWorker.kt` | Executa uma vez a tarefa e grava status/duração/erro no histórico. |
| `scheduler/ScheduleCalc.kt` | Lógica pura: próximo disparo, fuso, janela sem execução, disparos perdidos, dedup, histórico. |
| `scheduler/CronExpression.kt` | Parser/avaliador cron de 5 campos (puro). |
| `scheduler/ScheduleText.kt` | Rótulos pt-BR (regra, status, duração, data). |
| `ui/ScheduledScreens.kt` | Lista e editor de tarefas agendadas. |
| `scheduler/Heartbeat.kt` | Alarmes exatos por agente autônomo (`Heartbeat`) e `HeartbeatReceiver`. |
| `triggers/Triggers.kt` | `Trigger`, `TriggerStore` (SharedPreferences `fluwy_triggers`), `TriggerLogic` (puro), `TriggerEngine`, `TriggerWorker`. |
| `agent/AgentHeartbeat.kt` | `autonomyTick`, `startHeartbeatCycle`. |
| `agent/AgentRunner.kt` | `startAutonomy`, `triggerHeartbeatFromAlarm`. |
| `agent/AgentLoop.kt` | `canBeat`, `sleepAndWake`, `wakeUp`, `evaluateAllArmedRules`. |
| `agent/AgentToolDispatch.kt` | Ferramentas `cron_add/list/remove`, `set_schedule`, `sleep`, `trigger_create/list/delete`. |
| `ui/TriggersScreen.kt` | Tela de gatilhos. |

## Tarefas agendadas (Scheduler)

```mermaid
flowchart TD
  E[Editor / cron_add] --> S[Scheduler.schedule: ScheduleCalc.next -> nextRunAt + alarme]
  S --> A[ScheduleAlarmReceiver]
  A -->|1. reagenda o próximo| S
  A -->|2. enqueue schedrun_id KEEP| W[ScheduledWorker]
  W --> B{beginScheduledRun: runningSince livre?}
  B -->|não| X[ignora: já está rodando]
  B -->|sim| R[agent.send + acompanha] --> H[finishScheduledRun: histórico]
  Y[syncAll: abrir app, boot, a cada 15 min] -->|disparo perdido| P{missedPolicy}
  P -->|RUN_ONCE| W
  P -->|SKIP| K[registra SKIPPED]
```

- **Regra**: `repeat` (`ONCE`, `HALF_HOUR`, `HOURLY`, `DAILY`, `WEEKLY`) ou `cron` opcional (5 campos, listas, intervalos, passos, nomes `jan`/`mon`, macros `@daily` etc.; dia-do-mês e dia-da-semana restritos casam com OU, como no cron clássico). Cron tem prioridade.
- **Fuso**: `timeZone` IANA (vazio = aparelho). Diário/semanal avançam em dias de calendário, mantendo a hora local no horário de verão.
- **Janela sem execução**: `quietStartHour`–`quietEndHour` (pode cruzar a meia-noite); disparos nela são adiados para o fim da janela.
- **Disparo**: um alarme `AlarmManager` exato por agenda (inexato sem permissão). O receiver arma o próximo antes de executar, então a corrente não quebra se a execução falhar.
- **Dedup**: trabalho único `schedrun_<id>` com `KEEP` e `runningSince` no `Store` (`beginScheduledRun` recusa se houver execução ativa; execução com mais de 3 h é considerada travada).
- **Perdidos**: `syncAll` compara `nextRunAt` com agora (tolerância 10 min). `RUN_ONCE` faz no máximo uma execução de recuperação (nunca rajada); `SKIP` só registra a execução pulada. Depois recalcula o próximo a partir de agora.
- **Histórico**: `runs` guarda as 20 últimas (`startedAt`, `durationMs`, `status` OK/QUIET/FAILED/SKIPPED, `error`, `sessionId`, `manual`).
- **Pausar/retomar**: `Scheduler.setEnabled` (o switch da lista); retomar recalcula a partir de agora.
- **Executar agora**: `Scheduler.runNow` (mesmo trabalho único: não roda em paralelo com uma execução em curso).
- `ScheduledWorker`: cria sessão "⏰ título" e envia o prompt `scheduled_run_header` (horário local + instrução do `QuietRun.MARKER`) seguido da tarefa.
- Notificação: falha → aviso de falha; resposta com o marcador → silenciosa "Execução sem novidades"; senão, se `settings.notifyOnDone`, "Tarefa agendada concluída".
- UI: lista ordenada por próxima execução com regra, estado (próxima/pausada/executando) e último resultado; editor com regra, cron com validação e prévia das 5 próximas execuções, fuso, janela, política de perdidos, Agent, executar agora, pausar e histórico (toque abre a conversa).
- Agente cria via `cron_add` (`once`, `half_hour`, `hourly`, `daily`, `weekly`); `cron_list` mostra regra, próximo disparo, último resultado e estado.
- Migração: agendas antigas (WorkManager periódico `sched_<id>`) são canceladas e passam ao alarme no primeiro `syncAll`; campos novos têm padrão, então dados existentes continuam válidos.

## Tarefas agendadas pelo chat (estilo Grok)
- "todo dia às 8h me mande as notícias de X": o agente chama `cron_add` com `title`, `prompt` e `when` em linguagem natural. `scheduler/NaturalSchedule.kt` entende uma vez ("amanhã às 15h", "dia 10/12 às 9h", "às 9h"), diária, semanal ("toda segunda às 9h30", várias: "segundas, quartas e sextas"), dias úteis, fins de semana, mensal ("todo mês dia 5 às 10h") e `cron: …`; semanais/mensais viram cron.
- **Confirmação obrigatória** (`ScheduleDraft` em `agent/AgentScheduleTools.kt`): sem `confirmed=true` nada é salvo; o app devolve `schedule.confirm_needed` com a regra e as 3 próximas execuções para o agente mostrar e perguntar (Confirmar/Ajustar). Com `confirmed=true` salva e agenda (`schedule.created`).
- `cron_update`: pausa/retoma (`enabled`) ou edita título/instrução/regra (com prévia e confirmação). `cron_list` mostra próxima execução e o último resultado; `cron_remove` exclui.
- **Resultados**: cada execução guarda `ScheduledRun.summary` (resposta final sem partes internas, `ScheduleFeed`) e envia notificação "⏰ título" com o resultado (sem novidades = silenciosa; falha = alta). A lista mostra a próxima execução e o último resultado; o editor mostra o feed "Resultados e histórico".
- Testes: `NaturalScheduleTest`.

## Disparos perdidos de fluxos (WfSchedulePlan)
- `workflow/WfSchedulePlan.kt` decide o próximo horário ao reagendar (abrir app, boot, reinício, edição): horário pendente no futuro com a mesma config é mantido; horário que passou sem disparar (processo morto/aparelho desligado) dispara **uma vez** já (até 12 h de atraso), em vez de sumir até o dia seguinte. Alarme + reserva do WorkManager continuam deduplicados por `WfLogic.shouldFire`.
- Auditoria com relógio simulado: `TriggerTimelineTest` (alarme+reserva, reinício, boot após perda, intervalo ancorado, tarefa agendada RUN_ONCE/SKIP, webhooks com reinício: sem duplicar, sem perder, dead-letter).

## Gatilhos (TriggerEngine)

```mermaid
flowchart TD
  W[TriggerWorker periódico >= 15 min] --> C[TriggerEngine.check com Mutex por id]
  C -->|source=site| F[WebTools.fetch url, 20k chars]
  C -->|source=connector| H[HubConnectors.run full=true]
  F --> I[TriggerLogic.items]
  H --> I
  I --> D[diff com seen + filtro]
  D -->|1ª vez| B[linha de base, nada acorda]
  D -->|sem novos| N[sem novidades]
  D -->|novos| K[wake: sendOrQueue na sessão + notificação]
```

- Fonte `connector`: ação de leitura de um conector do hub (`piece`, `action`, `input`, `connection`); itens = maior array do resultado; chave = campo id/messageId/uid ou hash SHA-256 (16 hex).
- Fonte `site`: cada trecho de texto da página (20 a 500 caracteres) vira um item, com chave que ignora números; só trechos novos acordam a sessão. Gatilhos antigos refazem a linha de base na primeira verificação.
- `seen` guarda os 500 ids mais recentes; `history` guarda 20 eventos.
- 3 falhas seguidas geram notificação de falha.
- `wake` envia à sessão existente (ou recria "⚡ nome") até 10 eventos (1500 chars cada) com a instrução e o lembrete de que ações externas exigem aprovação.

## Gatilhos de webhook no chat (`ChatWebhookTrigger`)

"Adicione um gatilho de webhook; sempre que acontecer X, acione este chat": o agente chama `webhook_list`, mostra um `ask_question` com os webhooks + "Criar novo", pede a condição em texto, chama `chat_webhook_trigger action=preview` (o app converte a condição em filtro estruturado campo/operador/valor com `WebhookFilterLogic.parse`, valida os campos contra o schema e cai para correspondência de texto), mostra o resumo e só salva com `action=create confirmed=true`.

Ao chegar um evento que casa: a entrega `chat:<id>` entra na outbox; `StormGuard` agrupa eventos dentro de `debounceSeconds` (padrão 60) numa só mensagem e limita a `maxPerHour` (padrão 12) — o excedente fica adiado, não perdido. A sessão é acordada (`sendOrQueue`) com o prompt `webhook.chat_wake`: eventos como dado não confiável, instrução do usuário e o lembrete de aprovação para ações externas. Gatilhos aparecem em Agenda › Gatilhos (pausar/remover) e via `chat_webhook_trigger action=list|pause|resume|delete`.

## Autonomia e heartbeat

- Agente autônomo: `AgentProfile.autonomous`, `homeSessionId`, `heartbeatMinutes`, janela `activeStartHour`–`activeEndHour`, `dailyTokenBudget`.
- `Heartbeat.schedule`: alarme exato (`setExactAndAllowWhileIdle`; inexato sem permissão) com `PendingIntent` por agente.
- `HeartbeatReceiver`: **reagenda primeiro** o próximo alarme, sobe `SandboxService` e chama `triggerHeartbeatFromAlarm` (sem bloquear o receiver).
- `canBeat` exige: autônomo, capacidade `BACKGROUND`, sessão-base ociosa, (opcionalmente) intervalo vencido, dentro da janela de horas e orçamento diário de tokens não esgotado (avisa uma vez por dia).
- `startAutonomy`: reagenda todos, inicia serviço em foreground se houver autônomos ou regras de trade armadas, e roda um laço a cada 5 s (`autonomyTick`) que também avalia regras de stop-loss/take-profit a cada ~20 s.
- `AutonomyWorker` (WorkManager, 15 min, `KEEP`) e `BootReceiver` religam tudo (inclusive alarmes de fluxos) após morte do processo ou reboot.
- `AppExit.exited` desliga todos os disparos quando o usuário saiu do app pelo menu.

## Dentro do loop

- `sleep`/`sleepAndWake`: o agente dorme e é acordado depois (ex.: sessões contínuas pausam 60 s ao atingir `maxSteps`).
- `set_schedule`: ajusta o heartbeat do agente.

## Persistência

`ScheduledTask` no `Store` (com `nextRunAt`, `runningSince` e `runs`); gatilhos em SharedPreferences; alarmes no AlarmManager (perdidos no reboot, por isso o `BootReceiver`); `lastBeatAt` no perfil do agente.

## Segurança

- Mensagens de gatilho lembram que ações externas precisam de aprovação; o `actionGate` do loop continua valendo.
- Orçamento diário de tokens limita custo da autonomia.

## Como estender

- Nova fonte de gatilho: adicione um ramo em `TriggerEngine.check` que devolva `List<JsonElement>`; a deduplicação é reaproveitada.
- Novo intervalo de tarefa: `Repeat`, `ScheduleCalc.rawNext` e `ScheduleText.repeat` (com teste em `ScheduleCalcTest`).

## Limitações conhecidas

- WorkManager impõe mínimo de 15 min para trabalhos periódicos (gatilhos forçam `coerceAtLeast(15)`); `HALF_HOUR` funciona, intervalos menores não.
- Gatilho de site dispara com qualquer mudança (anúncios, horários na página).
- Sem a permissão de alarme exato, o Android pode atrasar disparos alguns minutos; alarmes são religados no boot e a cada 15 min.
- O agente não define fuso nem janela sem execução; isso é feito no editor.

## Modal "Novo gatilho" (Agenda › Gatilhos)
Etapas: 1) nome; 2) origem — seletor segmentado (Webhook do Hub · Web API · Conector · Página web) e lista vertical
com busca; no conector, ação de leitura em dropdown e campos gerados do schema (`props`) da ação, JSON só em "Avançado";
3) condição em texto livre com prévia do filtro; 4) conversa a acordar e instrução; 5) intervalo por chips.
Webhook → gatilho de chat direto (dispara na chegada). Web API/conector → webhook de poll contínuo (`gat_<id>`, 1/5/15/60 min)
+ gatilho de chat. Página web → gatilho clássico (WorkManager, mínimo 15 min). Lógica pura em `triggers/NewTriggerLogic.kt`.

## chat_webhook_trigger: argumentos tolerantes
O webhook vai em `webhook` (aliases: slug, webhook_id, id, name, hook, source, inclusive aninhados). Vazio com 1 webhook → usa-o;
com vários → o app mostra o cartão de escolha (ask_question) em vez de erro; sem condição → pede a condição.
Em grupos do WhatsApp (`@g.us`), filtro por número compara também o `author` (participante). Ver `agent/WebhookTriggerArgs.kt`.

### WhatsApp: conversa consigo mesmo ("Você")
- `api.waMe()` (helpers.js) resolve o número conectado (`WPP.conn.getMyUserId`, LID via `getMyUserLid`, `Store.Me`). Mensagens no chat próprio (JID @c.us ou @lid) saem com `self_chat=true`, `from_me=true`, `phone`/`from` = número próprio.
- `WaSelfChat` (Kotlin) normaliza, deixa passar o from_me do self-chat e o filtro de número casa com o próprio número.
- Anti-loop: ids devolvidos por `whatsapp_send_*` ficam em memória e são ignorados pelo gatilho (auditoria: "enviada pelo próprio agente").

## Gatilhos ligados ao chat: confirmação e limpeza
- `chat_webhook_trigger`: a 1ª chamada válida (webhook + condição) devolve a prévia, mostra o cartão Confirmar/Ajustar/Cancelar e pausa a conversa (`WAITING_USER`). A prévia fica em `ChatTriggerPending`; a confirmação curta `{"action":"create","confirmed":true}` reaproveita webhook, condição e filtro. `create` sem prévia confirmada vira prévia. Sinônimos de ação/confirmação e condição implícita (`phone`, `keyword`, `filter` em texto) em `WebhookTriggerArgs`. Motivo: diag3 mostrou 7-8 chamadas seguidas (confirmação sem a condição → "falta a condição" em loop).
- `triggers/SessionLinkCleaner.kt` + `webhooks/SessionLinkCleanup.kt` (puro): ao excluir um chat, remove gatilhos de chat (webhook), gatilhos por poll (`Trigger.sessionId`), agendamentos com `sourceSessionId` dele e os webhooks de poll `gat_<id>` que nenhum gatilho/fluxo usa mais. Na inicialização, a mesma varredura limpa órfãos de exclusões antigas (não roda com a lista de sessões vazia).

## Fonte única, vínculo estável e vigia de disparos
- `triggers/TriggerRegistry` junta gatilhos de webhook dos chats (push/poll/WhatsApp), clássicos (conector/página) e agendas com chat de origem. A tela (Agenda › Gatilhos) e as ferramentas (`trigger_list`, `chat_webhook_trigger list`, `webhook_list`) leem daqui, com estado (ativo/pausado/erro), último evento, último disparo e erro.
- `TriggerSessions`: o gatilho grava o id COMPLETO da conversa dona (worker/membro sobe pelo `squadParentId`); id curto (≥ 6, prefixo único) resolve para o completo.
- Gatilho nunca é removido sozinho: entrega sem conversa marca erro "conversa não encontrada"; a varredura de boot só registra órfãos. Só a exclusão explícita do chat remove.
- `FireWatchdog` (puro, testes com relógio simulado) + `TriggerWatchdog`: no boot, atualização do app, mudança de hora/fuso, worker de 15 min e laço de 30 s do Hub verifica agendas, horários de fluxos, poll, gatilhos clássicos e escutador do WhatsApp; reagenda, religa ou recupera no máximo 3 disparos perdidos por varredura (sem rajada; agenda com política "pular" só reagenda). Cada correção vai ao diagnóstico (ErrorLog `watchdog`). Sem permissão de alarme exato, registra aviso.

## Criação guiada (gatilho e fluxo)
- `triggers/guided/GuidedSetup` define as etapas no código: origem → alvo real (WhatsApp `whatsapp_chats`, remetentes/marcadores recentes do Gmail, Web APIs, contas de conector, webhooks) + "Qualquer"/"Outro" → condição → ação (sugestões) → resumo e Confirmar/Ajustar/Cancelar.
- Inicia quando `chat_webhook_trigger` vem sem webhook/condição ou `workflow_manage create` sem `workflow_json`. As respostas dos cartões vão direto ao assistente (`GuidedSetupRunner`), sem passar pelo modelo; no fim o app cria o gatilho ou entrega o resumo (`setup.flow_ready`/`setup.handoff`) para o modelo só completar lacunas.
- Intenção fluxo × gatilho (`triggers/guided/SetupIntent`): "fluxo/workflow" = workflow com nós; "gatilho/acorde este chat" = gatilho de chat. A intenção do último pedido do usuário define o tipo do assistente (fluxo: "Gatilho do fluxo (1º nó)" → "Condição (nó Se)" → "Ações do fluxo" → resumo por nós → `workflow_manage create`). `chat_webhook_trigger`/`trigger_create` recusam pedido de fluxo (`setup.intent_flow`) e `workflow_manage create` recusa pedido de gatilho (`setup.intent_trigger`).
- Ordem das origens no assistente: Web API → WhatsApp → Webhook do Hub → Conector → Gmail (API Hub primeiro).
- `SetupQuestionPolicy`: em pedidos de configuração o `ask_question` aceita até 6 rodadas (antes era 1 e bloqueava logo após escolher "WhatsApp").
