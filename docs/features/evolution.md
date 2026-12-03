# Evolução local (camada evolutiva)

Código: `app/src/main/java/dev/fluwy/app/evolution/`, UI `ui/settings/EvolutionScreen.kt` (+ `EvolutionChart.kt`), tema `ui/theme/EvolvedTheme.kt`.

Um APK não pode recompilar o próprio Kotlin. Por isso cada instalação evolui por uma **camada interpretada local**, sem GitHub e sem rede:
módulos JSON em `filesDir/evolution/modules/`, lidos em hooks fixos do agente. Desligada por padrão (Configurações > Evolução).

## Repositório local
`EvolutionRepo`: `modules/` (estado atual), `history.json` (commits: id, data, motivo, evidência, métricas antes/depois, diff unificado,
estado `canário|promovida|revertida|aplicada`), `metrics.json` (uma linha por tarefa: sucesso, tokens, tempo, falhas por ferramenta),
`state.json` (ligado, módulos desativados). Diff próprio (`UnifiedDiff`, LCS); sem JGit.

## Módulos e hooks
- `policy/<nome>.json` — DSL `{"params":{k:v}, "rules":[{"when":{type,tool,failRateAbove,failRateBelow},"set":{k:v}}], "canary":{"tasks":N}}`
  interpretada por `PolicyEngine` (sem JS: não há motor JS embarcado utilizável fora do WebView). Chaves e faixas:
  - plan/pre-tool `order:<ferramenta>` (−5..5) → `SourceOrder.sortTools`
  - pick-skill `skill:<nome>` (−5..5) → `SkillRanker`
  - retry/timeout `timeout:webapi:<slug>` (1..2,5), `retries:webapi:<slug>` (0..2), `poll:<slug>` (1..8) → `TuneHooks` (Web APIs sensíveis ignoram)
  - pick-model `model` (só se estiver entre os modelos configurados) → `AgentLearning.preferredModel`
  - compactação `compact:factor` (0,6..1,5) → `MemoryHygiene.shouldCompact`
  - post-tool / end-of-task: métricas (`Evolution.onTool/onTaskEnd`) que fecham os canários.
- `ui/theme.json` — cores da paleta (`light`/`dark`, `#RRGGBB`), `fontScale` (0,85..1,3); `radius`/`spacing` validados e exportados,
  ainda não consumidos pelos componentes. `ui/components.json` — variantes guardadas/exportadas (não lidas pela UI ainda).
A camada sobrepõe o `AutoTune` (vem antes em `AgentLearning.param`).

## Ferramenta `evolve {goal, evidence, changes}`
Só agente geral e com a evolução ligada (grupo `self`). `changes` = JSON `[{path, content|null}]` (null remove o módulo).
Valida tudo (`EvolutionGuard`) antes de gravar, aplica em **canário** (padrão 5 tarefas), roda teste de fumaça no sandbox e,
ao fim da janela, `Canary.decide` compara com as 20 tarefas anteriores: reverte se o sucesso cair >10 pp, falhas por tarefa subirem
muito, ou tokens subirem >30% sem ganho de sucesso; senão promove.

## Segurança
- Allowlist de caminhos e de chaves + denylist de termos (prompt, instrução, schema, descrição, cofre/segredo/senha/token/2FA/cartão,
  aprovação/confirmação, guard, permissão, spam, envio/send, http/url, shell/exec). Nunca toca prompts, schemas/descrições de ferramentas,
  cofre, confirmações, guardas, envio externo, anti-spam ou permissões.
- Sandbox: o hook só vê `Ctx(type, tool, failRate)`; sem segredos, rede ou arquivos; limite de 2000 passos e 20 ms; módulo de 16 KB e 50 regras.
  Erro ou JSON inválido → módulo desativado e comportamento original.

## Página Configurações > Evolução
Liga/desliga; gráficos (Canvas) de taxa de sucesso, falhas de ferramenta, tokens e tempo por tarefa (média móvel 5) com marcadores das mudanças;
lista de mudanças com diff colorido, evidência, antes/depois, "Ver código atual" e "Reverter"; **Reset geral** (confirmação; apaga a camada);
**Exportar melhorias (.zip)**: `modules/`, `history.json`, `metrics.json`, `diffs/<id>.diff`, `extras/` (skills, workflows, lições),
`README.md` e `MANIFEST.json` (cada módulo → arquivo Kotlin a portar).

## Limitações
Não altera código Kotlin, layouts Compose arbitrários, prompts nem ferramentas; skills/workflows/Web APIs/lições têm ferramentas próprias e
entram só no ZIP (não no histórico/reset da camada). Reverter uma mudança antiga restaura o conteúdo anterior a ela mesmo que haja mudança
posterior no mesmo módulo. Métricas de tarefas concorrentes compartilham o "tipo atual".
