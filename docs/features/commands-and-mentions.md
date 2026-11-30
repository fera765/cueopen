# Comandos (/) e menções (@)

Caixa de mensagem do chat (`ui/Composer.kt`) com duas caixas de sugestão: `@` para recursos e `/` para comandos.

## Arquivos

| Arquivo | Papel |
|---|---|
| `agent/Mentions.kt` | Reconhece menções no texto (`Mentions.find`), o nome mais longo vence. |
| `agent/MentionSuggest.kt` | Lógica pura da caixa `@`: as duas opções iniciais, a segunda caixa e o formato do token. |
| `agent/SlashCommands.kt` | Catálogo dos comandos `/` (grupo, descrição, argumento), filtro, ajuda e `/skill`. |
| `ui/ComposerSuggestions.kt` | Monta as linhas e desenha a caixa de sugestões. |
| `ui/ChatScreen.kt` (`onSend`) | Handlers dos comandos. |
| `agent/AgentRunner.mentionTargets()` | Alvos conhecidos: conectores, Web APIs e skills. |
| `agent/AgentPrompts.kt` + `prompts/DefaultsAgente.kt` | Trecho do prompt de sistema para menções (`agent_system.1`, `agent_system.connector_mention`). |

## `@` — Conectores e API Hub

1. Ao digitar `@`, a caixa mostra **só duas opções**: **Conectores** e **API Hub** (texto parcial filtra, ex.: `@con`).
2. Escolher uma insere `@CONECTOR:` ou `@APIHUB:` e abre a segunda caixa, filtrada pelo texto após os dois-pontos:
   - Conectores: conectores MCP conectados e UI Conectores, exibidos como `@conectores: Nome`.
   - Também as contas ativas do Activepieces ("Seus apps conectados", ex.: Gmail, Google Drive), com o logo do app; alvo `ap:<conector>:<conexao>` e o prompt `agent_system.connector_mention_hub` entrega `conector`+`conexao` ao agente (lista vem do cache de `HubConnectors.connections`, recarregado em segundo plano).
   - API Hub: Web APIs ativas.
3. Tokens inseridos: `@CONECTOR:<chave>` (chave = id do conector com `:` e símbolos trocados por `_`, ex.: `mcp_gmail`, `connector_iqoption`) e `@APIHUB:<slug>`.

Como o agente usa:
- `AgentWebApiTools` fixa no contexto as ferramentas do conector marcado desde o 1º passo (`ToolContextPlanner.load`).
- O prompt recebe a linha `6a. O usuário marcou com @: …` com o texto de `agent_system.connector_mention` (usar direto as ferramentas `mcp_<id>*`) ou `agent_system.1` (chamar `webapi_call`). O bloco "Como trabalhar" também explica `@CONECTOR:` e `@APIHUB:`.
- `@Nome do conector` continua reconhecido por compatibilidade.

## `/` — Comandos

| Grupo | Comando | Ação |
|---|---|---|
| Conversa | `/new` | Novo chat (vai para a Home). |
| | `/stop` | Para o agente (ou a seção). |
| | `/undo` | Desfaz a última alteração de arquivo. |
| Contexto | `/compact` | Compacta o contexto agora. |
| | `/autocompact` | Liga/desliga a compactação automática. |
| | `/clear` | Reinicia a sessão do zero. |
| | `/usage` | Uso de tokens e contexto. |
| Skills | `/skill <skill> …` | Abre a lista de skills ativas; escolher insere `@nome-da-skill`, que o agente carrega com `skill_load`. |
| Abrir | `/skills`, `/agente`, `/connectors`, `/memory` | Abre a tela (`/agente` = Configurações > Agente). |
| | `/help` | Ajuda agrupada. Comando desconhecido também mostra a ajuda. |

Digitar `/` lista tudo agrupado; o filtro prioriza prefixo e depois procura no nome e na descrição. Se a mensagem for enviada como `/skill Nome resto` sem escolher na lista, `SlashCommands.resolveArgCommand` converte para `@Nome resto`.

## Testes

`MentionSuggestTest`, `SlashCommandsTest` e `AgentConfigRulesTest` em `app/src/test/java/dev/fluwy/app/agent/`.

## Configuração do agente geral

Não há mais criação de agentes (`/agent`, `/create-agent`, `/agents` e menções de agente foram removidos). `ui/GeneralAgentScreen.kt`
(Configurações > Agente, rota `settings/agent`) reúne em seções recolhíveis (`ui/AgentEditSection.kt`, resumos em `agent/AgentConfigRules.kt`):
Nome e persona, Instruções globais, Modelo, Ferramentas/permissões/carteira/confirmações (`ui/AgentToolsPanel.kt`), Autonomia e agenda e
Avançado. Tudo grava no registro único `GeneralAgent.ID` (`data/GeneralAgent.kt`); acessos ao Android e autonomia gravam na hora.

## Comandos em azul
`agent/CommandTokens.kt` acha `@skill-creator` e `/comando` no início da mensagem e `@APIHUB:<slug>` / `@CONECTOR:<chave>` em qualquer
posição; a bolha do usuário (`ChatSteps`) e o composer (transformação visual) pintam esses tokens em azul (cor de link do tema).
