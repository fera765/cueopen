# Ferramentas do agente

## Propósito

Define como as ferramentas são descritas ao LLM (schemas JSON), como são executadas por família e quais convenções de mensagem o loop interpreta.

## Arquivos principais

| Arquivo | Papel |
|---|---|
| `llm/OpenRouter.kt` | Helpers `tool(name, description, props, required)`, `str`, `int`, `bool`, `strArray` (formato function-calling). |
| `agent/AgentToolSchemas.kt` | `AgentRunner.tools(agent, allowMultiAgent, builder, connectorEditId, sectionId, scriptBuilder, webApiBuilder)`. |
| `agent/AgentToolDispatch.kt` | `runTool` e `executeTool`. |
| `agent/AgentWalletTools.kt` | `walletTools`: `wallet_*`, `market_*`, `trade_*`. |
| `agent/AgentWorkspaceTools.kt` | `workspaceTools`: `shell`, `file_*`, `page_*`, `web_search`, `web_fetch`. |
| `agent/AgentBrowserTools.kt` | `browserTools`: `browser_*`, abas, `conector_*`, `pix_qr`, `notify`, `show_cards`. |
| `agent/AgentDeviceTools.kt` | `deviceTools`: `device_*`, acessibilidade, `send_file`. |
| `agent/ToolAliases.kt` | Resolve nomes alternativos para nomes expostos. |
| `app/src/test/.../agent/ToolSchemaQualityTest.kt` | Testa a qualidade dos schemas. |

## Convenções de schema

- Nome em `snake_case` (`[a-z][a-z0-9_]*`).
- Descrição explica **o que faz e quando usar** (mínimo de 40 caracteres, verificado em teste).
- Todo parâmetro tem descrição não vazia (`str("")` é proibido).
- Ferramentas condicionais: `allowMultiAgent` (ex.: `ask_user`, `ask_question`, `ask_secure`), `webApiBuilder` (`webapi_probe/test/save`), `scriptBuilder` (`userscript_*`), seção (`create_section` só fora de seção).
- Ferramentas de dispositivo só aparecem se a capacidade está no perfil **e** concedida (`DeviceCapPolicy.availableTools`).
- Segredos: o modelo usa `{{secret:<name>}}`; `SecretVault.resolve` troca na execução.

## Fluxo de execução

```mermaid
sequenceDiagram
  participant L as AgentLoop
  participant R as runTool
  participant E as executeTool
  participant F as Famílias
  L->>R: ToolCall
  R-->>L: orquestração (seções, agenda, ask_*, finish)
  R->>E: demais ferramentas
  E->>F: ToolInvocation (wallet ?: workspace ?: browser ?: device)
  F-->>E: String? (null = não é minha)
  E-->>L: SecretVault.redact(saída) + status do passo
```

Cada família é `suspend fun AgentRunner.xxxTools(inv: ToolInvocation): String?` e devolve `null` quando o nome não lhe pertence.

## Convenções de mensagem de erro

| Prefixo | Significado | Tratamento |
|---|---|---|
| `ERRO:` / `ERROR:` | Falha da ferramenta | Passo marcado ERROR (via `ToolFailureClassifier`), vai ao `ErrorLog`, bloqueia a chamada idêntica (`ToolCallLedgerOps`). Todo erro começa com `ERRO:` e diz o que mudar (`Mude: …`). |
| `TIMEOUT:` / `PARTIAL:` | Execução incompleta | Tratado como erro. |
| `[exit N]` (N≠0) | Comando do shell falhou | Erro, exceto "sondagens benignas" (`exit 1/7/22`, saída curta sem palavras de erro). |
| `GUARDRAIL:` | Política bloqueou (ex.: varrer `/`, script inexistente, instalar navegador) | Marcador de erro na 1ª linha → log. |
| `RECUSADO:` | Ferramenta não exposta ou ação recusada | Nenhuma ação executada. |
| `NÃO EXECUTADO:` | Aguardando aprovação de ação anterior | Nada executado. |

Marcadores na 1ª linha (`MARKET_ERROR`, `WALLET_RPC_ERROR`, `GUARDRAIL`, `not found`, `Recusado`, `Acesso negado`…) também são registrados, exceto em ferramentas de conteúdo (`web_*`, `file_read`, `notes_read`, `memory_search`, `knowledge_search`).

## Como adicionar uma ferramenta

1. Declare em `AgentToolSchemas.kt` com `tool("nome", "descrição com quando usar", buildJsonObject { put("arg", str("descrição")) }, listOf("arg"))`.
2. Inclua o nome no grupo adequado de `ToolContextPlanner.GROUPS` (senão ela pode não ser exposta).
3. Implemente o `when` na família correta (ou em `runTool` se for orquestração), lendo args com `s/i/b/sl`.
4. Use os prefixos de erro acima e sempre `SecretVault.resolve` para textos digitados.
5. Se for sensível, adicione regra em `actionGate`/`ActionGate.kt`.
6. Opcional: rótulo em `ToolActivityLabels.kt`.
7. Rode `ToolSchemaQualityTest`.

## ToolSchemaQualityTest

Lê `AgentToolSchemas.kt` como texto e aplica regex: `namesAreSnakeCase` (exige >20 ferramentas), `descriptionsExplainWhenToUse` (≥40 chars), `everyParameterHasADescription`.

## Persistência

Resultados: passo de UI (até 4000 chars), `ToolExecutionManager` (12 000 chars), `ActivityLog`, `.fluwy/out` para saídas longas.

## Limitações conhecidas

- O teste só enxerga ferramentas declaradas literalmente via `tool("…", "…")` em `AgentToolSchemas.kt`; schemas montados com concatenação ou em outros arquivos (ex.: conectores/MCP) escapam.
- A classificação de erro por prefixo de texto depende das ferramentas seguirem a convenção.

## Web APIs: inspeção e promoção

- `webapi_inspect` (criador de Web APIs): explora a página já carregada sem recarregar e sem contar teste.
- `webapi_promote`: browser → http só se os dados baterem. Detalhes em [api-hub.md](api-hub.md).
- `webapi_call` sinaliza `empty:true`; `browser_navigate` fecha intersticiais e informa o que fechou.

## Formato de entrada (schema) e validação
- `ToolArgsValidator` (todas as ferramentas do app) usa `JsonArgsCoercer` em modo leve: nomes parecidos/sinônimos viram o nome do schema e tipos são convertidos com segurança ("5"→5, "sim"→true); obrigatório faltando = erro curto com exemplo correto, sem executar.
- Web APIs (`browser/WebApiSchema.kt`) e ações de conector (`connectors/ConnectorSchema.kt`): schema JSON gerado do registro (tipos, obrigatórios, enums, padrão) vai na descrição (`webapi_list`/fontes sugeridas e `conector_acoes`) com um exemplo; `webapi_call`/`conector_executar` validam em modo estrito (campo desconhecido, tipo impossível, enum inválido) e devolvem `ToolSchemaDoc.error` (schema + exemplo) sem executar. O schema da ação fica em cache por conector/ação; `conector_acoes` repetido na mesma conversa devolve só o schema compacto (prompt `conector.schema_cached`).
- Pedido de imagem sem formato (`SourceOrder.imageIntent`): fontes sugeridas trazem primeiro os geradores de imagem do Hub/conectores (`sources.image_first`) e há aviso se o agente for desenhar por código antes de tentá-los (`sources.image_nudge`). Regra 3c1 no prompt do agente.

## show_cards: layout, muitos itens e tela cheia (`agent/cards/`)
- **Layout**: cada card tem altura fixa por tipo (`CardsView.cardHeightDp`), imagem com proporção fixa (1,1 produto; 16:9 demais), título com 2 linhas fixas, textos com `maxLines`/reticências e ações ancoradas no rodapé — toda a linha fica alinhada (`ui/ResultCards.kt` › `ResultCardTile`).
- **Muitos itens (50/100/300+)**: o modelo não manda todos. Envia `items` com 1 exemplo + `source` (arquivo do workspace: `.fluwy/out/…`, JSON, JSONL ou CSV; `items_path` aponta a lista dentro do JSON) + `mapping` (campo do card → template `{{ $json.x }}`, avaliado pelo `WfExpr` seguro, sem eval). `CardSourceLoader` lê (máx. 8 MB, 1 000 linhas, sem sair do workspace), `CardMapping` valida (campos desconhecidos, `title`, sintaxe) e gera os cards; o modelo recebe um resumo curto (`N card(s) gerado(s), K ignorada(s). Erros: …`). Sem `mapping`, campos de mesmo nome são copiados.
- **Exibição adaptativa** (`CardsView`): até 8 inline; acima disso, botão "Ver mais (X)" no topo abre `ResultCardsFull` (grade adaptativa, busca sem acento e filtro por fonte). Em cards selecionáveis (produto/serviço), tocar seleciona, fecha a tela e envia a seleção (`CardSelection`), mostrada no chat como chip "Selecionado: X".
- Testes: `CardsFromSourceTest`.


## Ordem de fontes na lista de ferramentas
`SourceOrder.sortTools` ordena as ferramentas expostas por camada: API Hub (`webapi_*`) → conectores (`conector_*`, `uic_*`, MCP) → demais → web/browser (ordem estável). O assistente guiado lista as origens Web API → WhatsApp → Webhook → Conector → Gmail e o catálogo de nós do fluxo mostra "Web API do hub" antes de "Conector" e "HTTP".

## Autoevolução (`self_improve`)

`agent/selfimprove/`: só para o agente geral, desligada por padrão (Configurações > Autoevolução: owner/repo + token GitHub cifrado no `CredentialVault`). 1ª chamada clona/atualiza o repo em `/root/workspace/fluwy-self` e cria `fluwy-self/<data>-<slug>`; o agente edita; 2ª chamada confere `git diff --name-status` com `SelfImprovePolicy` (allowlist: `agent/**`, testes de `agent/`, `ui/Chat*|Agent*`, `docs/features/`; denylist vence: prompts, schemas, cofre, confirmações/aprovações, guards, `selfimprove/`, manifesto, gradle, CI, assets), faz commit e mostra o cartão "Proposta de melhoria" (diff) + `Approval`. Só depois da aprovação: testes JVM locais se houver JDK+SDK, push da branch (nunca main) e PR via API. Máx. 1 PR aberto; histórico no painel Aprendizado. Um APK não se reescreve: o código novo só chega pelo CI após o merge feito pelo usuário.
