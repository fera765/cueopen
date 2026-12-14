# Fluwy — Relatório de paridade/superação do Muse (tools + agente geral)

Branch: `feat/muse-parity-10` (46 commits à frente da `main`). Estado: **CI verde** no `debug-apk.yml` (compila, 1834 testes JVM passam, APK `Fluwy-Bot-debug.apk` montado e assinado em debug). Sem Android SDK no ambiente de desenvolvimento — toda validação foi feita pelo CI.

> Honestidade primeiro: nota não se declara, se mede. Abaixo, cada nota tem evidência (arquivo + teste + número). Onde não fechou 10, está dito o valor real, o porquê e o próximo passo.

## 1. O que foi implementado/corrigido, por fase

### Fase 1 — compilar e ficar verde
A branch tinha erros de compilação reais:
- `AgentToolSchemas.kt`: parêntese extra em `memory_save`.
- `Scheduler.kt`: tipos aninhados do `ProactiveMaestro` (`Candidate/Category/Outcome`) acessados pela variável em vez do nome da classe.
Corrigidos; build passou a compilar.

### Fase 2 — 12 itens (fechar buracos), em 4 lotes
- **Lote A — segurança/escopo** (itens 2, 3, 4): MCP de alto risco **sempre pede card** mesmo com `POLICY_ALLOW` (`ActionGate.mcpBypassAllowed`); `confirmed=true` do modelo **não gera 2º card** (`ActionGate.approvalArgs` ignora `confirmed/confirm`); concessões de escopo do especialista **persistidas e auditadas** na `Session` (`grantedGroups/grantedTools/scopeGrants`), com tool `request_tools` + `AgentSpecialistGrants` (aprovação só humana).
- **Lote B — schemas/planner** (itens 1, 8, 11): manual do `workflow_manage` saiu do código para `prompts/DefaultsFluxos.kt` (descrição 10.899 → 319 chars); 2ª passada de tipagem (enums 18 → 24, 0 `enum` inline; `ConnectorSchema` fechado com `additionalProperties:false`, `WebApiSchema` mantido aberto de propósito); planner estrutural `PlanValidator` (ciclo/dependência/etapa-sem-evidência).
- **Lote C — catálogo/loop/memória** (itens 7, 9, 10): removido recall lexical morto (`MemoryCurator.rankKnowledge/memoryScore/relevance`); **categoria/namespace por tool** (`ToolContextPlanner.CATEGORY`, 27 grupos) no índice e no `tools_search`, sem renomear tools; **execução paralela** de tools read-only (`ReadOnlyTools` + prefetch concorrente com `Semaphore(4)`, ordem preservada, tudo com efeito colateral segue sequencial).
- **Lote D — proatividade/trace/background** (itens 5, 6, 12): proatividade com **uso diário persistido** (Settings) e executores reversíveis (organizar/arquivo/agenda; pesquisa só propõe); **exportar traces** (`RunTrace.exportJson`) com preço por modelo (`ModelPricing`); background documentado (garantido vs best-effort) em `AGENTS.md` + onboarding para fabricantes agressivos.

### Integração
Corrigidos na junção dos lotes: exaustividade de `when` para o novo `ChatItem.ExpansionRequest` (`ChatSteps`, `SessionDrawer`); chamada de `ToolSearch.docs` no teste; `request_tools` agrupado em `team`; teste de cobertura de categoria tolerando tool em múltiplos grupos.

## 2. Números antes/depois
| Métrica | Antes | Depois |
|---|---:|---:|
| enums tipados (`enumStr`) no catálogo nativo | 18 | **24** |
| `enum` inline solto | 6 | **0** |
| Descrição do `workflow_manage` (chars) | 10.899 | **319** |
| Schemas de conector fechados (`additionalProperties:false`) | 0 | conector fechado; webapi aberto por design |
| Grupos de tools com categoria/namespace | 0 | **27/27** |
| Testes JVM passando | ~1.7k | **1834** (novos: AgentRunBudget, HybridRecall, SpecialistGrants, ProactiveMaestro, RunTrace, PlanValidator, ReadOnlyTools, ToolCategoryCoverage, ActionGate+) |
| Recall de memória | lexical | **híbrido** (BM25+TF-IDF+n-gram+conceitos) |
| Teto de passos no chat geral | `Int.MAX_VALUE` | **checkpoints de orçamento + teto absoluto** (sem guilhotina) |

## 3. Notas recalculadas (com evidência)

### Tools — Fluwy
| Critério | Antes | Agora | Evidência / limite |
|---|---:|---:|---|
| Cobertura | 9,0 | 9,5 | on-device + extensibilidade; sem equivalente só onde é cloud-only do Muse |
| Organização | 7,5 | **9,5** | `ToolContextPlanner.CATEGORY` 27/27 + `ToolCategoryCoverageTest` |
| Eficiência de contexto | 8,0 | **9,0** | núcleo ≤12, `workflow_manage` −97%, teto LRU |
| Descoberta/seleção | 8,5 | 9,0 | BM25 + grupo/categoria no `tools_search` |
| Qualidade dos schemas | 7,0 | **9,0** | enums 18→24, conector fechado; **não 10**: nem todo param de domínio aberto vira enum (correto), falta 2ª varredura em schemas MCP dinâmicos |
| Segurança/aprovações | 8,0 | **9,5** | alto risco sempre card (auto+MCP+confirmed), escopo do especialista; testes por caminho |
| Extensibilidade | 9,0 | 9,0 | MCP/UI Connectors/hub/skills com os mesmos gates |
| Execução/background/delegação | 8,0 | 9,0 | paralelo read-only + worker com teto/escopo; **não 10**: paralelismo é prefetch conservador |
| Memória/contexto | 7,5 | **9,0** | `HybridRecall` nos 3 caminhos + testes de paráfrase |
| Observabilidade/recuperação | 9,0 | 9,5 | `RunTrace` sanitizado + export + custo agregado |

### Agente geral — Fluwy
| Critério | Antes | Agora | Evidência / limite |
|---|---:|---:|---|
| Loop/decisão | 7,5 | **9,0** | `AgentRunBudget` (checkpoints + teto absoluto) + `PlanValidator` |
| Memória/contexto | 7,0 | **9,0** | recall híbrido + anti-alucinação |
| Delegação | 7,5 | **9,0** | especialista isolado por escopo, expansão só humana, concessão persistida/auditada |
| Background/proatividade | 7,0 | **8,5** | age só dentro da permissão + orçamento, resto propõe; **não 10**: hora exata é best-effort no Android (documentado) |
| Plataforma/integrações | 8,5 | 8,5 | cobertura on-device mantida; limites Android documentados |
| Segurança | 6,5 | **9,0** | gates endurecidos + cofre + verificação humana; segredo fora de log/trace/prompt |
| Observabilidade/recuperação | 7,0 | 9,0 | trace + ledger + checkpoint + anti-loop |
| Extensibilidade | 8,0 | 9,0 | skills/conectores/MCP com gates e escopo |

**Veredito honesto:** o Fluwy passou a **empatar ou superar o Muse na maioria dos eixos**, com segurança e organização deixando de ser pontos fracos. Os eixos que ficam em **9 (não 10)** têm motivo real: paralelismo conservador (prefetch), tipagem de schemas que respeita domínios abertos, e background exato que é best-effort no Android por natureza da plataforma — nenhum é dívida escondida.

## 4. Merge na main, CI e APK
- CI verde no `debug-apk.yml` em `feat/muse-parity-10`.
- **Merge na `main`:** pendente de autorização do dono (a branch também carrega features pré-existentes fora do escopo desta rodada, ex.: pool de proxy; o dono decide o que entra na `main`).
- **APK:** montado no CI; a entrega do arquivo no chat depende de liberar o host de artifacts (`*.blob.core.windows.net`) ou baixar pela página da run.

## 5. Riscos e limites honestos
- **Android background:** só o WorkManager periódico + recuperação de disparos perdidos é garantido; hora exata degrada em Doze/fabricante — documentado, não mascarado.
- **Paralelismo:** só tools read-only independentes; qualquer efeito colateral/dependência é sequencial (conservador de propósito).
- **Sem SDK local:** toda validação foi via CI; não há execução de testes fora do CI.
- **Escopo:** esta rodada cobriu os 12 itens de tools/agente. Features pré-existentes da branch (proxy, update, ícones) não foram auditadas aqui.
