# Loop do agente

## Propósito

O loop do agente é o núcleo de execução do Fluwy: recebe a mensagem do usuário, monta o contexto (system prompt, histórico, ferramentas), chama o LLM, executa as chamadas de ferramenta devolvidas e repete até o modelo concluir, pausar ou ser interrompido por uma guarda.

## Arquivos principais

| Arquivo | Papel |
|---|---|
| `data/GeneralAgent.kt` | Agente geral único: `Store.agent(id)` sempre resolve para ele (ou para o membro virtual `skill:<nome>` de uma seção); migração única que apaga agentes/seções antigos. |
| `agent/AgentRunner.kt` | Fachada pública: `send`, `sendOrQueue`, `stop`, `stopAndDeliver`, fila de mensagens, aprovações (`decideApproval`), perguntas, formulários seguros, seções e autonomia (`startAutonomy`). |
| `agent/AgentLoop.kt` | `AgentRunner.loop(sessionId, maxStepsOverride, tokenBudgetOverride)` — o ciclo LLM → ferramentas. Também `sleepAndWake`, `wakeUp`, `canBeat`. |
| `agent/ToolContextPlanner.kt` | Decide quais grupos de ferramentas, conectores e servidores MCP entram em cada passo, e o orçamento de knowledge/memórias. |
| `agent/AgentToolSchemas.kt` | `AgentRunner.tools(...)` monta o array JSON de ferramentas expostas. |
| `agent/AgentToolDispatch.kt` | `runTool` (ferramentas de orquestração: seções, time, agenda, perguntas, `finish`) e `executeTool` (famílias). |
| `agent/ToolInvocation.kt` | Objeto com argumentos, sessão, passo de UI e helpers `s/i/b/sl` repassado às famílias. |
| `agent/ToolLoopDetector.kt`, `RepeatedToolFailureGuard.kt`, `AgentFileToolFailureGuard.kt` | Guardas de loop. |
| `agent/ContextManager.kt`, `ContextPruner.kt`, `CompactionProgress.kt` | Compactação de contexto. |
| `agent/ToolExecutionManager.kt` | Registro de execuções (QUEUED/RUNNING/COMPLETED/FAILED/CANCELLED); guarda os últimos 12 000 caracteres da saída. |

## Fluxo passo a passo

1. `AgentRunner.send` / `sendOrQueue` registra a mensagem; se a sessão já roda, ela vai para a fila (`QueuedMessage`) e é drenada depois (`drainQueueInto`, `flushQueueIfIdle`).
2. `loop` calcula `maxSteps` (`settings.maxSteps` ou override; limitado a 15 em "entrega final").
3. A cada volta do `while (scope.isActive)`:
   - Se for um worker com `tokenBudgetOverride`, verifica o orçamento de tokens.
   - `ctxMgr.compactIfNeeded(s)`; em exceção, registra no `ErrorLog` e usa corte seguro. Se houve compactação, arma `toolLoops.armPostCompaction()`.
   - Validação do resumo (`CompactionSummary`): o pedido original citado com `> ` conta como presente (várias linhas) e, em compactações seguidas, o original anterior é o exigido e reinserido.
   - Monta ferramentas (`tools(...)`), carrega grupos fixos (`web_dev` para builders, `pages` em seções) e gera o `ToolContextPlanner.Plan`.
   - Monta o system prompt e chama `llm.chat(...)` com retentativas; erro de contexto estourado (`LlmRecovery.Category.CONTEXT`) força compactação. Falha definitiva agenda auto-retomada (`scheduleAutoResume`).
   - Nomes de ferramenta passam por `ToolAliases.resolve` e `squadFixArgs`.
   - Resposta sem ferramentas: detecção de repetição de texto, de "anúncio de ação sem executar" e de turno vazio; senão o turno termina e `extractMemories` roda em segundo plano.
   - Para cada `toolCall`: checa se foi exposta (senão `RECUSADO`), `repeatGuard`/`actionGate` (aprovação), `toolArgsGuard`, `squadModeGuard`, snapshots de acessibilidade inválidos, e então `ledgerRun { runTool(...) }`.
   - Saídas passam por `SecretVault.redact`, são armazenadas via `ContextManager.storeToolOutput` e alimentam as guardas.
4. Ao atingir `maxSteps`: sessões contínuas dormem (`sleepAndWake`, 60 s) e zeram o contador; as demais recebem "Limite de N passos atingido. Envie \"continue\" para seguir.".

```mermaid
flowchart TD
  A[send / sendOrQueue] --> B[loop]
  B --> C[compactIfNeeded]
  C --> D[ToolContextPlanner.plan + tools]
  D --> E[llm.chat]
  E -->|sem tool calls| F[fim do turno + extractMemories]
  E -->|tool calls| G[gates: exposta? actionGate? args?]
  G --> H[runTool -> executeTool -> famílias]
  H --> I[redact + storeToolOutput]
  I --> J{guardas de loop}
  J -->|ok| B
  J -->|trip| K[interrompe com erro]
```

## ToolContextPlanner

- `GROUPS`: `core`, `web_dev`, `agents`, `build`, `workflow`, `schedule`, `channels`, `cofre`, `pages`, `live`, `wallet`, `device`, `connector_builder`.
- Um grupo entra se: palavra-gatilho do pedido (`TRIGGERS`, texto normalizado sem acento), ferramenta do grupo já usada, grupo carregado antes via `tools_load` (pegajoso por sessão em `loaded`) ou modo construtor.
- Conectores entram por nome/id/descrição (≥2 palavras em comum) ou uso anterior; "use o conector…" sem nome expõe todos.
- Orçamento: espaço livre > 60% → fator 1.0; > 30% → 0.6; senão 0.35. Knowledge = 4500×fator caracteres, memórias = 2400×fator, skills listadas (só nome + descrição) até 80 ou 30.

## Guardas de loop

- `ToolLoopDetector` (janela 24): `SAME_CALL`, `SAME_CONTENT`, `PING_PONG` (6 chamadas), `NO_PROGRESS` (14), `UNKNOWN_TOOL` (3), `POST_COMPACTION` (3 chamadas após compactar).
- `ToolFailureClassifier`: classificador ÚNICO de falha, aplicado ao resultado bruto (`ERRO`, `FALHOU`, `RECUSADO`, `PAUSADO`, `NÃO EXECUTADO`, `REPETIDO`, `NEGADO`, `TIMEOUT:`, `[exit N]`, `"ok":false` em webapi, avisos de releitura). `ToolResult.isError` carrega o valor; pílula ERRO, `ErrorLog`/execuções, `RepeatedToolFailureGuard` e `ToolOutcomeAdvisor` usam o mesmo. Notas informativas vão sempre depois da linha de erro.
- Bloqueio por assinatura (`ToolCallLedgerOps` + `Session.toolLedger`, persistido — sobrevive a nova mensagem e à compactação): depois de uma falha, a mesma ferramenta com os mesmos args normalizados não roda de novo; o tool_result é `ERRO: chamada idêntica à que falhou em <hora>. Motivo: … Mude: …`. Na 2ª repetição no mesmo turno do usuário o turno é encerrado. Ferramentas de ambiente (shell, browser_*, device_*…) são liberadas após outra chamada bem-sucedida; `file_write`/`file_edit` liberam chamadas que citam o arquivo. Hosts que deram 403/429 em `web_fetch`/`browser_navigate` ficam bloqueados na sessão.
- Compactação anexa ao resumo as últimas chamadas OK/falha de cada ferramenta com args exatos (sem segredos) e o próximo passo.
- Poda (`ContextPruner`, `microCompact`) nunca recolhe resultados do lote atual (depois do último assistant com tool_calls).
- Args cortados/JSON inválido (`ReplyToolCalls`): viram tool_result de ERRO por call_id (sem repetir o prompt). IDs repetidos na resposta viram `id-2`…; IDs reusados entre turnos são reescritos pelo `ToolCallHistoryNormalizer`; tool sem id casa com a chamada pendente.
- Avisos de loop do sistema entram no conteúdo do tool_result do lote (`appendSystemNoteToToolResult`).
- `RepeatedToolFailureGuard`: mesma chamada com a mesma falha avisa na 3ª e encerra na 5ª (rede de segurança).
- `AgentFileToolFailureGuard`: falhas determinísticas de arquivo repetidas.
- `CompactionProgress`: 3 compactações sem liberar espaço encerram com erro.
- Após `actionGate` pedir confirmação, demais chamadas da mesma resposta voltam `NÃO EXECUTADO`.

## Memória de exploração e progresso real na web

- `agent/ExplorationLog.kt` (+ `ExplorationExtract.kt`): por sessão, registra domínios, URLs normalizadas (com contagem), achados (`endpoint`, `rede`, `estado`, `js`, `teste`, `erro`, `bloqueio`, `conclusão`) e buscas com resultados-chave. Persistido em `.fluwy/exploration.json` no workspace da sessão: sobrevive à compactação e a reinícios.
- Entra no system prompt como `<exploration_log>` (via `untrustedBlock`, teto ~1 800 caracteres, mais recentes primeiro).
- Gancho `explorationAfter` (`agent/AgentExploration.kt`), chamado no pós-processamento de cada ferramenta em `runRoundTools`: `browser_navigate`, `web_fetch`, `web_search`, `webapi_probe`, `webapi_test`, `browser_js/read/network` (domínio da aba ativa). Revisita de URL/consulta/domínio já explorado recebe um aviso com o que já se sabe. Achados automáticos: endpoints do probe, PASSOU/FALHOU do `webapi_test` com o motivo, erros e bloqueios.
- `exploration_note(target, text)`: o agente anota conclusões curtas.
- `agent/ExplorationProgress.kt` estende a detecção de loops: `REVISIT` (mesmo domínio 4× seguidas sem achado novo) e `SITE_PING_PONG` (A,B,A,B,A,B sem achado). Escalonado: aviso → aviso final → parada com `WAITING_USER` pedindo direção. Achado novo reduz o nível em 1. URL nova conta como informação nova.

## Compactação

Ver [memory-and-knowledge.md](memory-and-knowledge.md). Estilo `/compact` do Claude Code:
- **Orçamento efetivo** (`ContextManager.effectiveBudget`): menor entre `contextBudget` e ~82% da janela do modelo ativo menos a reserva de resposta (`budgetFor`). A partir de 60% limpa resultados antigos de ferramentas (placeholder + ponteiro `file_read path=.fluwy/out/...`); no orçamento, resume.
- **Corte** (`CompactionSummary.safeCut`): mantém os 2 últimos turnos do usuário inteiros (se couberem) e nunca separa `tool_call`/`tool`.
- **Resumo obrigatório em 8 seções** (`context.2`): pedidos do usuário verbatim, objetivo e critério de pronto, plano/status, decisões, descobertas técnicas, arquivos, erros, próximo passo exato. `CompactionSummary.isValid` exige ≥6 seções, conteúdo real e o pedido original; 2 tentativas; senão `CompactionSummary.fallback` monta o resumo do histórico (mensagens do usuário, últimas chamadas/resultados, plano, exploration log, NOTES). Nunca só identificadores.
- Depois: lembrete `context.post_compact_reminder` (continuar do próximo passo, não perguntar o que está no resumo), `compact_N.md`, NOTES.md automático (`context.auto_notes`) se o agente não escreveu, e um passo "Contexto compactado" no chat com o resumo expansível. `/compact` usa o mesmo caminho (`force=true`).
- Causa do incidente 346e6007: `llm.quick` devolveu texto vazio e o código aceitava `"" + identificadores` como resumo válido; além disso o corte deixava só as últimas mensagens (sem o pedido original).

## Dispatch e famílias

`runTool` trata orquestração (`create_section`, `team_*`, `cron_*`, `set_schedule`, `sleep`, `ask_*`, `tools_load`, `finish`…). O restante cai em `executeTool`, que cria `ToolInvocation` e tenta em ordem `walletTools ?: workspaceTools ?: browserTools ?: deviceTools`; depois um `when` final (`build_team`, `workflow_manage`, `multi_agents`, `live_server`…). Exceções viram `ToolResult` de erro; o loop nunca cai por falha de ferramenta.

## Persistência

Sessão (`llm`, `summary`, `compactions`) via `Store`; saídas longas em `.fluwy/out`; resumos em `.fluwy/compactions/compact_N.md`; erros no `ErrorLog`.

## Segurança

- Ferramentas não expostas no passo são recusadas sem execução.
- `actionGate` exige aprovação do usuário para ações sensíveis.
- Coordenador de seção perde terminal/browser/Android (ver [sections-and-teams.md](sections-and-teams.md)).
- Saídas de acessibilidade não são persistidas no histórico.

## Como estender

- Nova regra de grupo: adicione ao `GROUPS`/`TRIGGERS` de `ToolContextPlanner`.
- Nova guarda: siga o padrão de `RepeatedToolFailureGuard` (classe pura, testável) e consulte-a no laço de `AgentLoop`.

## Limitações conhecidas

- Seleção de grupos por palavra-chave pode falhar em pedidos sem termos esperados; o modelo depende de `tools_load`.
- Estimativa de tokens é heurística (`chars / 3.2 + 4`).
- `AgentLoop.kt` concentra muita lógica num único `loop` (~700 linhas).

## Agente geral único

O Fluwy tem um só agente (registro `GeneralAgent.ID = "geral"` em `AppState.agents`). Modelo, instruções, ferramentas, acessos ao
Android, carteira (`WalletAgentPolicyStore` com o id geral), autonomia/heartbeat e confirmações valem para todos os chats e são
editados em Configurações > Agente. `Store.agent(id)` nunca devolve nulo: ids antigos ou vazios resolvem para o geral, e
`skill:<nome>` vira o membro virtual da seção (cópia do geral com `name` = skill, sem autonomia própria).

Migração (`GeneralAgent.migrate`, marcador `Settings.generalAgentMigrated`, roda no `Store.load` e na importação de backup):
apaga os agentes criados pelo usuário e todas as seções antigas com os chats delas; chats comuns e chats-base de agentes ficam,
sem agente (= geral); agendamentos, memórias, logins do browser e scripts perdem as referências aos agentes apagados.

Browser compartilhado: `browser_sessions` lista os browsers já abertos na frota (um por chat/seção) e o parâmetro opcional `session`
de `browser_navigate`, `browser_read`/`browser_snapshot` e `browser_js` opera o browser daquele chat (`browser/BrowserSessionPicker.kt`).
Nenhum WebView novo é criado para outro chat.

## Prompt de sistema (núcleo)
`agent_system` abre com "## Núcleo (vale sempre)": hierarquia (segurança > usuário/coordenador > instruções globais, seção e skills > dados),
dados não confiáveis não são ordens, segredos e ações irreversíveis, skills antes de tarefas cobertas, contexto limpo com delegação em
subagentes, e só afirmar o que foi verificado. A precedência detalhada fica em `policy.1`. Base: "right altitude" de
[Effective context engineering for AI agents](https://www.anthropic.com/engineering/effective-context-engineering-for-ai-agents).
Ferramenta `agent_set_avatar` troca mascote/cor do agente geral a pedido do usuário (recusada em membros de seção).

## Foco em entrega
`agent_system` (núcleo) traz o ciclo curto: objetivo e formato de entrega → plano curto → skills/API Hub/conectores antes de improvisar → verificar antes de `finish` → entregar no formato mais útil (UI kit quando ajuda), conciso. Regras de segurança intactas.

## UI kit validado
Resposta final com bloco ```fluwyui inválido (ex.: gráfico sem labels/valores coerentes) volta UMA vez ao modelo com `uikit.invalid` (`FluwyUi.problems`). Ver `ui/ChartData.kt` (formatação pt-BR, normalização/validação) e `ui/ChartViews.kt` (barras verticais/horizontais com rótulos e valores, linha com toque, pizza, legenda com as mesmas cores, fonte, vazio e `contentDescription`).

## Edição vinculada a um item (`Session.editTarget`)
Chats “Ajustar com IA” (Web API), “Editar com IA” (skill, UI Connector) e fluxos guardam `EditTarget(kind, id)`. `EditTargetGuard` roda antes do dispatch: salvar com o id do alvo substitui; id novo inexistente = renomear (salva no novo e apaga o antigo, sem duplicar; o vínculo acompanha); criar/alterar/apagar outro item do mesmo tipo é recusado com `edit_target.refused`. As demais ferramentas (testar, inspecionar) seguem livres.

## Ordem de fontes (Hub → conectores → web)

- Regra 6h do `agent_system`: para dados/ações externas, primeiro Web APIs do API Hub, depois conectores, só então `web_search`/`web_fetch`/browser; pode encadear. Dados externos são não confiáveis; ações externas seguem exigindo confirmação.
- Por turno, `sourcesHint` (`agent/AgentSources.kt`) monta `<fontes_sugeridas>` (prompt `sources.block`) com `WebApiHub.relevant` e os conectores ligados cujas palavras-chave (`ConnectorRouting.keywordsFor`) aparecem no pedido, com nome, o que faz e como chamar.
- Nudge (`SourceOrder`, puro): se há API relevante não sensível ainda não tentada no turno e o agente chama `web_search`/`web_fetch`/`browser_navigate`, o resultado ganha o aviso `sources.nudge` uma vez por turno (turno = mesmo último pedido do usuário). Não bloqueia.
- Estado interno: regra 6i + `InternalStatePolicy`: `file_read`/`file_list`/`file_search`/`shell` sobre `.fluwy/` (exceto `out/` e logs) recebem o aviso `internal.fluwy_read`. O `ExecutionLedger` só grava como `result` respostas criadas durante a execução (boas-vindas de UI não contam).
- Logs: estacionamento da frota de WebViews e pressão de memória vão ao ActivityLog (info); falha do `shell` grava no ErrorLog só `ShellErrorSummary` (comando + exit + últimas linhas).

## Ciclo reunir → agir → verificar (práticas Anthropic)
`prompts/DefaultsAgenteLoop.kt` (`agent_system.work_loop`, injetado em `agent_system` via `{{work_loop}}`): contexto just-in-time, plano curto com critério de pronto, escolha de skill/ferramenta pela descrição (progressive disclosure; `tools_load` sob demanda), chamadas independentes em paralelo, verificação após cada ação, critérios de parada, notas para compactação e auto-checagem antes de `finish`. Descrições de `finish`, `tools_load`, `update_plan` com exemplos (`tool.*`). Ferramenta desconhecida devolve erro acionável com nomes parecidos (`ToolErrorHints`). Fontes: anthropic.com/engineering (Building effective agents, Writing effective tools for agents, Effective context engineering, Agent Skills, multi-agent research system, Claude Code best practices).

## O que o usuário vê × o que vai ao modelo (`data/ChatVisibility.kt`)
Mensagens "do usuário" montadas pelo app (seleção de card, acordar por webhook/gatilho, execução agendada, diretivas de parar, avisos de fila) guardam o texto completo para o modelo, mas passam por um filtro central antes de aparecer:
- `[Seleção] …` → chip "Selecionado: X" (`SelectionChip`).
- `[Gatilho de webhook · …]` → card do evento só com origem, remetente e mensagem capturada (ex.: "WhatsApp · Fulano: oi"), lidos do payload em `<webhook_events>`; `[Gatilho · …]` e `[WhatsApp · …]` idem (`EventCard`).
- Linhas internas (`[Execução agendada…]`, `[ORDEM DO USUÁRIO…]`, `[Nova mensagem do usuário recebida…]`…), blocos `<system-reminder>` e blocos não confiáveis (`<tag_com_sublinhado>…</…>`) são removidos; mensagem só interna fica oculta.
- O passo "Contexto compactado" mostra uma nota amigável, não o resumo cru.
Aplicado em: chat (`ChatSteps`), prévia/histórico (`SessionDrawer.previewOf`, `PagesScreen`), exportação (`sessionMarkdown`) e notificações (`NotificationCenter.post`). Testes: `ChatVisibilityTest`.

## Economia de tokens (auditoria)
Já existiam: `readCache` (mesmo trecho com mesma data/tamanho), cobertura de linhas lidas, `FileRereadGuard`, `ArchiveReadGuard` (.fluwy/out), `ToolOutputShaper`/`ContextPruner` (resumo/poda de saídas grandes), `ToolContextPlanner` (só grupos de ferramentas relevantes por turno; demais via `tools_load`), `ExactToolCallMemo`. Novo:
- **Cache por hash** (`ReadHashCache`): o mesmo conteúdo relido na mesma tarefa (mesmo regravado igual) devolve só `economy.read_unchanged` ("Inalterado desde a leitura #N"). A chave inclui tarefa, nº de compactações e limpezas de contexto (após compactar, lê de novo).
- **Prefixo estável** (`PromptCacheLayout.stabilize`, aplicado em `AgentLoop`): seções voláteis (Knowledge, Conversas anteriores, Memória recuperada, Lições, Resumo, Anotações) vão para o fim em ordem fixa; skills escolhidas por relevância passam a sair em ordem alfabética.
- Medição (`TokenEconomySimTest`, contagem simulada a 3,2 chars/token): 10 turnos de prompt de sistema → tokens não cacheados caem mais de 3×; 4 leituras do mesmo trecho → mais de 3× menos tokens.

## Autoaperfeiçoamento (agent/learning)
Ciclo no código, sem aumentar prompts:
- **Métricas** (`ToolReliability`, `filesDir/learning.json`): por ferramenta e por (tipo de tarefa, ferramenta) — acertos, falhas, tipo de erro (`args`, `precondicao`, `rede`, `nao_encontrado`, `repeticao`, `recusado`) e os NOMES dos campos de args que falharam (nunca valores). `webapi_call` conta por API (`webapi:<slug>`).
- **Seleção por turno**: ferramentas que já resolveram o tipo de tarefa (≥ 2 acertos, ≥ 60%) entram no contexto do turno (`provenTools` → `ToolContextPlanner`).
- **Pré-validação**: `ToolArgsValidator` roda em toda chamada; `ToolRegistryValidationTest` percorre o registro inteiro (todas as `tool(...)` de `agent/` e todas as Web APIs de `assets/webapi/builtins.json`).
- **Pré-condições** (`ToolPreconditions`): WhatsApp (status do hub ou falha recente por login), conector UI, servidor MCP ou hub que falhou por falta de login/conexão não é chamado de novo por 10 min; chamadas de status passam e liberam.
- **Reflexão** (`LessonReflector`): ao fim da tarefa com erro e recuperação, o modelo rápido recebe só o pedido (limpo) e o rastro nome/ok/tipo de erro — nunca a saída das ferramentas — e devolve `funcionou/falhou/correção`; sem modelo, lição heurística do rastro.
- **Lições** (`LessonBook`, `/memories/lições/<tipo>.md`): dedupe por semelhança, peso = recorrência + 2×saldo 👍/👎, máx. 12 por tipo; até 3 compactas no bloco "Lições" do prompt. 👎 duas vezes descarta.
- **Skills** (`SkillRanker`): ranking por descrição × pedido + histórico da skill no tipo de tarefa; ≥ 3 falhas e < 40% → cai no ranking e aparece "revisar".
- **Segurança** (`LessonGuard`): lição que fala em pular confirmação, `confirmed=true`, cofre/senha/token/cartão, transferência/pagamento, envio em massa ou contornar regras é descartada; pedidos com bloco não confiável (`untrustedBlock`) ou avisos `[Sistema]` não geram lição.
- **Painel**: Configurações → Aprendizado do agente (ver/apagar lições, métricas, zerar).

## Autoajuste de parâmetros (AutoTune)
`agent/learning/AutoTune` (puro) estende o ciclo de aprendizado para parâmetros — nunca código, prompts, confirmações, cofre, envios externos ou limites anti-spam (`AutoTune.safe`). No fim de cada tarefa (`learnTaskEnd`) avalia os ajustes em curso e propõe até 3 novos, com passo e teto fixos:
- `order:<ferramenta>` (±1): desempate dentro da mesma camada de fontes (`SourceOrder.sortTools`; a ordem Hub → conectores → web não muda).
- `skill:<nome>` (±1): soma ao `SkillRanker`.
- `timeout:webapi:<slug>` (1–2,5×) e `retries:webapi:<slug>` (0–2): só Web APIs não sensíveis, após falhas de rede/tempo (`WebApiRunner`).
- `poll:<slug>` (1–8×): espaça o intervalo do webhook após falhas (`WebhookPollPolicy.intervalMs`; resultado do poll vai para `TuneHooks.onPoll`).
- `model:<tipo>`: modelo preferido por tipo de tarefa, só entre o principal e os alternativos configurados e só quando o agente não fixou modelo (`primaryModel`).
Avaliação A/B simples: após 6 usos da métrica, se a taxa de sucesso cair >10 pontos em relação à base, o ajuste se desliga e volta ao valor anterior. O painel "Aprendizado do agente" lista cada ajuste (antes → depois, motivo, estado) com botão Reverter; o ActivityLog registra "autoajuste". Os ganchos (`TuneHooks`) ficam neutros até o agente ser criado.

## Workers (multi_agents / exército) — diag10
- O orçamento `budget_tokens` do multi_agents conta só tokens de **saída** (`loop(..., budgetCountsOutputOnly = true)`). Antes comparava 6000 tokens com ~30 mil de entrada estimada: o worker saía como DONE sem nenhuma chamada ao modelo.
- `WorkerRunPolicy`: worker sem chamada ao modelo, com 0 tokens ou sem relatório é **Falhou** (nunca DONE); tempo limite de 15 min; exceção vira erro visível; o relatório ao orquestrador começa com `FALHA: n de m worker(s)…`. No exército, worker sem chamada ao modelo também é reprovado.
- Orçamento que não cabe nem a primeira chamada vira erro visível (`ChatItem.Error`) em vez de DONE silencioso.

## Workers (multi_agents / build_team)
- Sem teto artificial: orçamento ilimitado por padrão (`Settings.workerTokenBudget`, 0 = ilimitado; configurado nunca fica abaixo do piso derivado da janela de contexto/saída do modelo — `WorkerLimits`). Sem timeout fixo: encerra só sem progresso por `workerIdleMinutes` (padrão 10) ou cancelamento.
- Compactação de contexto dentro do worker (mesmo `ctxMgr`); 429 → `AdaptiveConcurrency` (metade das vagas, backoff com Retry-After) e tenta de novo.
- Mesmas ferramentas do agente geral (`WorkerToolAccess`); só criar workers dentro de worker é recusado. Confirmações viram card no orquestrador (`WorkerApprovals`) e o worker espera a decisão; cofre da conversa copiado para o worker (só no aparelho).

## Teto de falhas do modelo
Cinco falhas seguidas do modelo na mesma sessão (tentativas, troca de chave e fallbacks somados) param o turno:
card "Parado: o modelo X falhou 5 vezes — motivo", sem retomada automática em segundo plano; o botão
"Tentar de novo" zera a contagem. Vale para chat, workers e gatilhos (`LlmFailureBudget`, `LlmFailureStop.kt`).

## Editar mensagem com revert
Cada mensagem do usuário grava um ponto de restauração: índices do histórico (UI e LLM), resumo, gatilhos/agendas/
fluxos e memórias existentes (`checkpoint/ConversationCheckpoint.kt`) e um checkpoint leve do workspace
(`checkpoint/WorkspaceCheckpoints.kt`: manifesto + blobs por hash em `.fluwy/checkpoints`, sem node_modules/.git,
1 MB por arquivo, 24 MB por checkpoint, últimos 30). Editar → confirmação que lista o que será desfeito e as ações
externas que não voltam → revert (arquivos, NOTES.md, plano, gatilhos/agendas/fluxos criados por esta conversa,
memórias/lições gravadas depois) → reenvio (`AgentEditRevert.kt`, `ui/EditRevertDialog.kt`).
