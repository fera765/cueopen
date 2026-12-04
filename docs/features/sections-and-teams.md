# Seções, times e delegação

## Propósito

Permitir que o agente geral trabalhe em time. Há três modos:

1. **Seção**: um time persistente formado por **skills**. O coordenador é o agente geral no chat da seção; cada membro é o agente geral num chat próprio com uma skill carregada (id virtual `skill:<nome>` em `Section.agentIds`). Workspace e cofre compartilhados, guiado por um plano com revisão.
2. **`multi_agents`**: subtarefas paralelas efêmeras com dependências, executadas por workers isolados.
3. **Build squad (`build_team`)**: "exército" de agentes de desenvolvimento no mesmo projeto, com cursores ao vivo no browser.

## Arquivos principais

| Arquivo | Papel |
|---|---|
| `agent/AgentSections.kt` | `createSection`, `startSection`, `teamDelegate`, `memberSession`, `wipeRuntime/Workspace/Section`, `workspaceChanges`. |
| `agent/AgentTeamPlan.kt` | `teamPlan`, `teamReview`, `teamPeerMessage`, esperas cortáveis (`cuttableWait`, `waitUntil`), `autoContinue`. |
| `agent/AgentInteractions.kt` | `teamReassign` e interações de UI. |
| `agent/SectionPlanEngine.kt` | Máquina de estados pura do plano. |
| `agent/SectionSharedContext.kt` | Contexto compartilhado injetado no prompt de todos os agentes (até 5000 chars). |
| `agent/SectionWaitPolicy.kt`, `MemberSupervision.kt` | Política de espera e sinais de desvio/travamento. |
| `agent/AgentTeamTools.kt` | `runMultiAgents` (orquestração paralela com dependências). |
| `agent/AgentBuildTeam.kt`, `BuildSquad.kt` | `runBuildTeam`, personas, tarefas e paralelismo do squad. |
| `agent/SectionSkills.kt` | Lê `skills_json` do `create_section` (nomes ou objetos `{skill}`). |
| `prompts/DefaultsSecoes.kt` | `section.coordinator` (objetivo, regras, time de skills), `section.member` (carregar a skill com `skill_load`), `section.skill_added`, `section.no_skills`, `section.created`. |
| `agent/AgentRunner.kt` | API pública: `activateSection`, `addSkillToSection`, `removeSkillFromSection`, `pauseSection`, `restartSection`, `archiveSection`, `MAX_PARALLEL_MEMBERS = 4`. |
| `data/Models.kt` | `Section` (coordinatorAgentId = geral, agentIds = `skill:<nome>`, sessionId, configured, firstTask, originSessionId, plan, fullAuto, useBrowser/useTerminal, coordinatorRules). |
| `ui/SectionRows.kt`, `ui/ChatTeamCards.kt` | UI. |

## Ciclo de uma Seção

```mermaid
sequenceDiagram
  participant U as Usuário
  participant C as Coordenador
  participant M as Membro
  U->>C: pedido (create_section)
  C-->>U: card SectionSetup
  U->>C: ativa permissões (activateSection)
  C->>C: startSection -> team_plan
  C->>M: team_delegate (pílula RUNNING)
  M-->>C: relatório + workspaceChanges
  C->>C: team_review approve/redo/block/cancel
  C-->>U: section_done
```

- `create_section` só existe fora de uma seção. A seção fica `configured=false` até o usuário ativar no card.
- `startSection` envia a primeira tarefa (ou a descrição) com instrução oculta para chamar `team_plan` e pôr o primeiro agente a trabalhar.
- O coordenador **não tem** terminal, browser, Android nem UI Connectors (`AgentToolSchemas` remove essas capacidades).

## Delegação (`team_delegate`)

1. Resolve o membro por nome exato ou parcial.
2. Recusa se ele já está trabalhando ou se há `MAX_PARALLEL_MEMBERS` (4) outros ativos.
3. Se a mesma tarefa (ou similar) foi entregue nas últimas 3 h, devolve o resultado anterior em vez de refazer.
4. Cria uma pílula `ChatItem.Step` no chat do coordenador e registra a `Delegation`.
5. Envia ao chat do membro a tarefa, a lista de arquivos do workspace compartilhado (até 40) e regras.
6. `wait=false` retorna `OK:` imediatamente; `wait=true` espera até `timeoutMinutes`.

Outras ferramentas: `team_status`, `team_message`, `team_peer_message` (entre membros), `team_stop`, `team_reassign`, `section_done`.

## Plano (`SectionPlanEngine`)

- Tarefa: `PENDING → RUNNING → REVIEW → DONE | PENDING (refazer, até 3 tentativas) | FAILED | BLOCKED | CANCELLED`.
- Seção (derivada): `IDLE, READY, RUNNING, WAITING_FOR_AGENT, VALIDATING, BLOCKED, COMPLETED, FAILED`. Só `COMPLETED` quando todas as tarefas estão DONE/CANCELLED.
- `validate`: até 30 tarefas, agentes existentes, ids únicos, sem ciclos (`cycle` por DFS).
- `ready` e `starved` (dependem de tarefa morta).
- `team_plan` é recusado com etapas em execução.

## Supervisão e autonomia

- `MemberSupervision`: checkpoint ao coordenador a cada 10 passos e cutucada após 5 rodadas silenciosas.
- Esperas do coordenador "pelo time" são encerradas quando o time fica ocioso; intervalos pedidos pelo usuário são respeitados.
- Seção autônoma (`confirmMode == "auto"` no coordenador): `autoContinue` manda seguir sozinho até `MAX_AUTO_NUDGES` (3) sem mudança no plano.

## Compartilhamento

- Workspace: todos os chats da seção apontam para o mesmo (ver [terminal.md](terminal.md)).
- Cofre: `SecretVault.scopeOf` usa `section_<id>`; seção herda o cofre do chat de origem.
- Contexto: `SectionSharedContext` (até 14 mensagens de 600 chars) com o que o usuário informou, respostas e entregas.

## multi_agents

`runMultiAgents(tasks_json, repo_path, max_workers=3, budget_tokens=6000)`: tarefas como strings ou `{id, task, depends_on}`; valida ids, autorreferência e ciclos; executa em ondas limitadas por `max_workers`, cada worker com workspace isolado e orçamento de tokens (`loop` com `tokenBudgetOverride`), e integra resultados (`WorkerMerge`: aplicados, removidos, conflitos).

## Build squad

`runBuildTeam`: `tasks_json` com `{id, role, task, target, depends_on, file}` (até 40), sem ids repetidos ou ciclos; orçamento por agente mínimo efetivo de 800 000 tokens (máx. 2 000 000); paralelismo 1–8 (padrão 6); `contract` opcional (3000 chars). `BuildSquad.assign` dá nome, mascote e cor; o browser mostra cursores (`pushSquadOverlay`), desativados em `liteMode`.

## Persistência

`Section` e sessões no `Store`; plano dentro de `Section.plan`; squads em `filesDir/squads/*.json`; `delegations`/`delivered` em memória (`recoverSections` na inicialização).

## Como estender

- Novo veredito ou estado: `SectionPlanEngine` (puro, com testes).
- Nova ferramenta de time: schema em `AgentToolSchemas` (bloco de seções) e `case` em `runTool`.

## Limitações conhecidas

- Delegações e entregas recentes ficam em memória; morte do processo perde a detecção de "já concluído".
- Similaridade de tarefa para evitar refação é heurística.
- No `runBuildTeam`, o limite inferior de `coerceIn(150_000, …)` nunca atua porque o valor já passou por `coerceAtLeast(800_000)`.

## Seções com skills (agente geral)

- `create_section(name, skills_json, …)`: escolhe skills instaladas e ativas (1 a 12); `team_delegate/plan/message/stop/reassign` usam o
  nome da skill no campo `agent`. O membro recebe no prompt `section.member` e carrega a skill com `skill_load` antes da primeira tarefa.
- O card de ativação só **acrescenta** permissões ao agente geral (acessos ao Android, UI conectores, carteira de leitura/pedido);
  "100% autônomo", browser e terminal ficam na própria seção (`fullAuto`, `useBrowser`, `useTerminal`). `actionGate` trata a seção
  com `fullAuto` como modo automático para o coordenador e os membros dela.
- Repetição agendada usa a autonomia do agente geral (uma home por vez): se ele já estiver autônomo em outro chat, a seção não
  sobrescreve.
- Gaveta: "Adicionar skill" lista as skills ativas; tirar uma skill da seção não apaga nada da biblioteca.

## Entrevista, avatares, foco e especialistas
- **Entrevista antes de criar**: `create_section` recusa (prompt `section.ask_first`) enquanto o chat de origem não tiver um `ask_question`
  nas últimas 40 mensagens ou o usuário não disser para criar direto (`SectionIntake`). As perguntas cobrem objetivo, entregáveis, cadência e autonomia.
- **Avatares**: cada membro tem mascote + cor coerentes com a skill e distintos no time (`SkillAvatar.assign`), gravados em `Section.memberAvatars`
  e aplicados por `GeneralAgent.virtualMember` (aparecem no chat, pílulas e gaveta). `avatars_json` no `create_section` fixa escolhas.
  O avatar do agente geral não fica em Configurações > Agente: o usuário pede no chat e o agente chama `agent_set_avatar`.
- **Foco da seção**: todo chat da seção recebe `section.focus` (instruções globais + objetivo/regras da seção; a seção vence no que é específico).
- **Skills novas**: `new_skills_json` (ou nomes inexistentes em `skills_json`) passam por `ensureSpecialistSkills` → `QuickSkillFactory` (reaproveita ou cria a skill completa, até 4).
- **Exército de especialistas** (`build_team`, `specialist_skills=true` padrão): um papel = uma skill (reaproveitada ou criada; limite configurável `armyMaxNewSkills`, padrão 12); cada especialista começa
  com a skill pré-carregada (`army.specialist` + `skills.load`) no próprio contexto.

## Contextos (`ContextRouting`)
| Trabalho | Onde roda | Volta ao coordenador |
|---|---|---|
| Skill usada pelo próprio agente | contexto dele (divulgação progressiva) | — |
| Membro de seção | chat próprio; recebe a tarefa (blocos não confiáveis) + contexto compartilhado marcado como `<section_shared_context>` e sem segredos | relatório + `[Verificado pelo app]` |
| Especialista do exército / worker de `multi_agents` | sessão própria, cofre próprio (não herda segredos do pai) | resumo condensado (`ContextRouting.condense`, 400/1200 chars) |

Base: [How we built our multi-agent research system](https://www.anthropic.com/engineering/multi-agent-research-system) (subagente com janela própria,
briefing com objetivo/formato/ferramentas/limites, resultados condensados) e [Effective context engineering for AI agents](https://www.anthropic.com/engineering/effective-context-engineering-for-ai-agents)
(subagentes devolvem resumo de ~1–2 mil tokens; coordenador limpo; contexto just-in-time).

Limitações: a entrevista é checada pelo histórico (qualquer `ask_question` recente conta); criar skills no modo rápido não roda avaliação nem executa os scripts gerados.

## Exército de skills

Cada especialista do exército (`build_team`) e cada membro de seção é **uma skill própria** com estrutura completa:

```
devops/
  SKILL.md        frontmatter name/description + instruções
  conhecimento/   ≥1 referência
  assets/         ≥1 modelo de formato de saída (pasta de templates já usada pelo app)
  scripts/        obrigatória quando a tarefa é determinística (deploy, cálculo, verificação…)
```

```mermaid
flowchart TD
    L[Coordenador / líder] -->|build_team ou create_section| Q{{Fila de skills\nconcorrência armyConcurrency=3}}
    Q --> M{Skill instalada cobre o papel\ne tem estrutura completa?}
    M -->|sim| R[Reutiliza]
    M -->|não, cota armyMaxNewSkills| C[QuickSkillFactory: plano + geração]
    C --> V{SpecialistSkillSpec:\nconhecimento/ assets/ scripts/\nsem allowed-tools, sem segredos}
    V -->|incompleta| C
    V -->|ok| I[Instala com nome único]
    R --> W
    I --> W[Especialista em contexto próprio\nsó a sua skill em available_skills]
    W -->|fila de agentes, armyConcurrency| P[Progresso X/N no card do coordenador]
```

- `SpecialistSkillSpec` valida a estrutura e a segurança; incompleta volta ao modelo (até 2 vezes) e, se continuar, não é instalada.
- Reutilização: só se `SkillMatcher` achar a skill para o papel **e** ela tiver a estrutura completa; senão cria.
- `SpecialistScope`: o especialista (`Session.specialistSkill` ou membro `skill:<nome>`) só vê a própria skill no `<available_skills>` (worker sem skill: bloco omitido) e `skill_load` recusa outras.
- Concorrência: `Settings.armyConcurrency` (padrão 3, 1..8) limita criação de skills e agentes simultâneos; `max_parallel` do `build_team` pode pedir outro valor dentro do teto. Nenhuma tarefa é descartada: todas entram na fila.
- Chat do especialista: cartão fixo "Skill carregada: <nome>" (avatar, descrição, arquivos; toca para abrir a skill) e subtítulo "Especialista · skill <nome>" (`ui/SpecialistSkillCard.kt`).
- Segurança: skills geradas não podem ter `allowed-tools`, segredos são recusados, scripts rodam só no sandbox (`/root/skills/<nome>/scripts`), nomes únicos (`installGenerated` sincronizado).
- Limitações: `multi_agents` continua com workers genéricos de código (sem skill); os limites ainda não têm controle na tela de Configurações (padrões no `Settings`).

### Métricas, vigia e relatório do exército (build_team / multi_agents)
- Cada worker mostra no card tempo e tokens (`WorkerMetrics`, persistidos com o time); o retorno do build_team é um relatório estruturado (uma linha por worker com status, métricas e resumo, mais o total).
- Vigia: worker sem atividade por 8 min (sem aprovação pendente) é cancelado como "travado", sem derrubar o time; dependentes são marcados como falhos.
- As skills de especialista são preparadas em paralelo com a subida do preview; o tempo de preparação vai para o diagnóstico (`build_team · preparação …`).
- Chat: passos consecutivos (3+) viram um bloco recolhível (`StepGrouping`), aberto enquanto executa ou com erro; estado "Parado" tem botão Continuar; mensagem do usuário tem Copiar e slot de Editar (`onEditUserMessage`).
