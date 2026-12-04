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
  - Foco no núcleo: skills NÃO são evoluídas (sem `skill:*` no Guard/AutoTune; ranking de skills sem boost aprendido).
  - Métricas por tarefa: sucesso, falhas por ferramenta, chamadas, chamadas falhas repetidas (mesma ferramenta+args, só hash), tokens, tempo.
  - Canário reverte se: sucesso cai >10 pp, falhas ou repetições sobem, chamadas/tarefa +30% ou tokens +20% sem ganho de sucesso.
  - `AutoProposal`: pior ferramenta por (tarefas com falha + 2× repetições) → `order:<ferramenta>` −1; ignora `skill*` e denylist.
  - retry/timeout `timeout:webapi:<slug>` (1..2,5), `retries:webapi:<slug>` (0..2), `poll:<slug>` (1..8) → `TuneHooks` (Web APIs sensíveis ignoram)
  - pick-model `model` (só se estiver entre os modelos configurados) → `AgentLearning.preferredModel`
  - compactação `compact:factor` (0,6..1,5) → `MemoryHygiene.shouldCompact`
  - post-tool / end-of-task: métricas (`Evolution.onTool/onTaskEnd`) que fecham os canários.
- `ui/theme.json` — cores da paleta (`light`/`dark`, `#RRGGBB`), `fontScale` (0,85..1,3), `radius` (0..28) e `spacing` (2..24).
  `ui/components.json` — `{card|chip|input|button: {radius 0..28, padding 2..24, height 36..64}}`. Lidos por `ui/theme/EvolvedShapes`
  (`LocalEvolvedShapes`) e aplicados em `FluwyCard`, `Chip`, `FluwyField` e `PillButton`; inválido/desligado → formas originais.
A camada sobrepõe o `AutoTune` (vem antes em `AgentLearning.param`).

## Ferramenta `evolve {goal, evidence, changes}`
Só agente geral e com a evolução ligada (grupo `self`). `changes` = JSON `[{path, content|null}]` (null remove o módulo).
Valida tudo (`EvolutionGuard`) antes de gravar, aplica em **canário** (padrão 5 tarefas), roda teste de fumaça no sandbox e,
ao fim da janela, `Canary.decide` compara com as 20 tarefas anteriores: reverte se o sucesso cair >10 pp, falhas por tarefa subirem
muito, ou tokens subirem >30% sem ganho de sucesso; senão promove.

## Web APIs, skills, workflows e lições no histórico
`EvolutionExtrasPort` tira uma foto (Web APIs do usuário/IA com o código JS, sem estatísticas; workflows; arquivos de skills; lições) no fim
de cada tarefa; cada diferença vira commit `aplicada` com diff (`extras/<tipo>/<nome>`). Reverter grava a versão anterior pela própria loja;
Reset geral devolve cada item ao conteúdo de antes da primeira alteração registrada. O ZIP leva os diffs e `extras-snapshot.json`.

## Reverter mudança antiga
Se houve mudanças posteriores no mesmo arquivo, a reversão faz merge de 3 vias (`ThreeWayMerge`): desfaz só as linhas da mudança antiga.
Se as edições se sobrepõem, é **bloqueada** com mensagem listando as mudanças a reverter primeiro; o resultado também passa pelo `EvolutionGuard`.

## Tipo de tarefa e propostas automáticas
- O tipo de tarefa é por sessão (`Evolution.typeFor(sessionId)`); hooks sem sessão só usam o tipo se houver uma única tarefa aberta.
- `AutoProposal`: no fim de tarefa com falha, se uma ferramenta falhou em ≥3 das últimas 10 tarefas, propõe em `policy/auto.json` uma regra
  `order:<ferramenta>` −1 (quando a taxa de falha > 30%), no máximo 1 por dia, em canário e pelo mesmo `EvolutionGuard`.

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
Não altera código Kotlin, layouts Compose arbitrários, prompts nem ferramentas. Skills/workflows/Web APIs/lições são só versionados
(a camada não os cria); itens maiores que 64 KB ficam fora da foto. A proposta automática só mexe na ordem de ferramentas.
