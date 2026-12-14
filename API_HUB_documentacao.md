# Fluwy API Hub — Documentação para gerar o JSON do conector

> **Como usar este arquivo:** cole TODA esta documentação em uma LLM (ChatGPT, Claude, Gemini etc.), descreva o conector que você quer ("quero um conector para a API pública X, com uma ferramenta que faz Y") e peça para a LLM **devolver apenas um objeto JSON** com a definição do conector. Depois é só colar esse JSON no editor do API Hub do Fluwy (ele aceita JSON — internamente salva como YAML; a estrutura é a mesma).

---

## INSTRUÇÕES PARA A LLM (leia com atenção antes de gerar)

Você vai produzir a definição declarativa de um **UI Connector do Fluwy** como **um único objeto JSON** (um mapa na raiz). Regras inegociáveis:

1. **Saída = só o JSON.** Nada de texto fora do JSON, sem comentários dentro do JSON, sem ```` ``` ```` se o usuário pedir o JSON puro. Um mapa `{ ... }` na raiz.
2. **Não invente endpoints.** Use apenas caminhos/URLs que existam de fato na documentação oficial do serviço. Se não houver API pública/autorizada estável, diga isso e **não** proponha scraping nem contorno de login/captcha.
3. **Nunca inclua segredos** (tokens, chaves, senhas) no JSON. Credenciais vêm de `login`/`settings` em tempo de execução, via `{{...}}`.
4. **Só campos declarativos.** Nada de código executável fora dos campos permitidos abaixo.
5. **HTTPS obrigatório** para rede: domínio público, porta 443 implícita, sem query/credenciais/IP/rede privada na `baseUrl`.
6. O app **valida com o parser real**: erro de sintaxe, campo faltando ou valor fora da regra **impede a instalação**. Siga as regras à risca.
7. Limite do documento: **64 KB**, profundidade limitada, sem chaves duplicadas.

Marque `risky: true` em qualquer operação que **envie ordem, compra, venda, saque, transferência ou publicação**, e em `file.op` `write`/`delete`/`replace`. `risky` é só uma marcação (não é confirmação humana).

---

## Estrutura raiz

O JSON na raiz é um objeto com estes campos:

| Campo | Tipo | Regra |
|---|---|---|
| `id` | string | **Obrigatório**. 2–20 caracteres, começa com letra minúscula, só `a-z` e `0-9`. Sem `_` nem `-`. |
| `name` | string | **Obrigatório**. Nome exibido. |
| `description` | string | **Obrigatório**. Propósito em uma frase. |
| `version` | string | Opcional; padrão `"1.0"`. |
| `accent` | string | Opcional; cor `"#RRGGBB"`. |
| `baseUrl` | string (URL) | Obrigatória para rede; pode ser omitida em conector só de cálculo. `https://`, domínio público, sem porta/query/credenciais/IP/rede privada. Caminho-prefixo é permitido. |
| `allowedHosts` | lista de strings | Opcional; até 8 hosts HTTPS extras, **sem** esquema/porta/caminho (só o domínio). |
| `headers` | objeto string→string | Cabeçalhos padrão de todas as requisições (menos `login.request`). |
| `login` | objeto | Opcional; omita em fontes públicas. Ver **Login**. |
| `settings` | lista | Até 20 preferências do usuário. |
| `panels` | lista | Até 10 blocos de UI. |
| `actions` | lista | Até 10 ações que o usuário toca. |
| `tools` | lista | Até 30 ferramentas do agente. |
| `realtime` | objeto | Opcional; WebSocket `wss://`. |
| `capabilities` | lista de strings | Opcional; `agent`, `terminal`, `files`, `browser`. Cada uma fica desligada até o usuário autorizar. |
| `setup` | objeto | Opcional; preparação única do terminal, com `run` e `timeoutSec` 1–900; exige `terminal`. |

Toda chamada de rede fica restrita ao host da `baseUrl` + `allowedHosts`. Só HTTPS/WSS, porta 443, sem redirecionamento, sem endereço privado. Respostas: HTTP até **2 MB / 20 s**; mensagem realtime até **1 MB**.

---

## Login e contrato de requisição

Quando há `login`, `fields` é obrigatório (até 8 campos; cada um com `id`, `label`, `type` ∈ `text|email|password|number`; `required` e `hint` opcionais). `id` segue `[a-z][a-zA-Z0-9_]{0,31}`. Chaves de API fixas podem usar um campo `password` **sem** `login.request`.

`login.request` e `login.verify` usam o **mesmo contrato de requisição**, que também vale em `actions` e `tools.request`:

- `method`: `GET|POST|PUT|PATCH|DELETE` (padrão `GET`).
- **Exatamente um** entre `path` (começa com `/`, relativo à `baseUrl`) **ou** `url` (HTTPS fixa, em host permitido).
- `query` (objeto), `headers` (objeto), `body` (JSON estruturado) **ou** `form` (x-www-form-urlencoded) — `body` e `form` não coexistem. Em `GET`, `body` é ignorado. Valores de `query` são codificados automaticamente.
- `login.extract`: mapeia nomes → `header:Nome` ou `cookie:Nome` (só com `login.request`). `login.verify` é opcional e deve devolver 2xx.

**Respostas reconhecidas:** JSON; XML/RSS/Atom vira árvore (`@attr`, `#text`, repetidos viram listas); JSONP; NDJSON vira lista; CSV/TSV vira `rows` (quando `Content-Type` tem `csv`/`tab-separated`); HTML expõe `body`, `title`, texto; texto puro em `body`.

---

## Settings, painéis e ações

**Setting**: exige `id` e `label`; aceita `description`, `type` ∈ `number|switch|text`, `default` (string; para switch use `"true"`/`"false"`) e `risky`. IDs reservados: `enabled`, `agentrequired`. Leia com `{{s.id}}`.

**Painéis** (`type`): `header` (`title`, `subtitle`, `badge`, `tone`, `request`), `stats` (até 20 itens `label`/`value`), `table` (`rows`, até 8 `columns`, máx 100 linhas; precisa de `request` **ou** `source`, nunca os dois), `note` (`text`). Tons: `neutral|good|bad|warn`. Textos leem resposta com `{{$.caminho}}` e realtime com `{{rt.nome}}`.

**Ação**: exige `id`, `label`, `request`; aceita `risky`, `message`. Qualquer método ≠ GET exige `risky: true` na validação.

---

## Ferramentas do agente (`tools`)

Cada ferramenta exige `name` em snake_case (`^[a-z][a-z0-9_]{1,31}$`) e `description`. `params`: até 12, cada um com `name` e `description`; `type` opcional (`string|integer|number|boolean`), `required` padrão `true`, `enum` opcional.

Uma ferramenta usa **no máximo uma** fonte entre: `request`, `send`, `source`, `shell`, `file`, `fetch`, `agent`. Sem fonte, só é válida com `realtime` + `response`. Campos de leitura/transformação:
- `response`: modela o texto devolvido (usa `{{$.caminho}}`, filtros e `{{c.nome}}`).
- `list`: transforma linhas com `rows`, `item`, `max` (1–200).
- `compute`: lista de cálculos (ver **Compute**), acessíveis por `{{c.nome}}`.
- `limits`: liga um parâmetro numérico a uma setting `number` (recusa acima do teto ou ≤ 0).

**Ordens/trading:** `opensOrder: true`, `orderIntent.asset` e `orderIntent.direction` (derivados **só** dos parâmetros; resultado final ∈ `buy|sell|call|put`). Marque `risky: true`.

### Bloco `agent` (delegar à LLM)

`agent` delega uma tarefa ao modelo configurado. Campos:
- `task`: o prompt (só pode interpolar os **parâmetros declarados** dessa ferramenta; nunca credenciais/settings).
- `maxSteps`: **1–12, padrão 6** (teto de passos do subagente).
- `timeoutSec`: 15–900, padrão 300.
- A ferramenta precisa de `risky: true`.

O subagente só recebe `shell` se `terminal` foi declarado+autorizado, e `file_list/file_read/file_write/file_edit` se `files` foi declarado+autorizado. Sem browser, sem outros conectores, sem herdar ferramentas do agente pai. Não há orçamento de tokens nem `budgetTokens` (campo legado ignorado — **não gere**).

> Exceção do ID embutido `fluwyopendev` (`desenvolver_ui`, `revisar_ui`, `verificar_projeto`): sem teto local de passos. Qualquer outro ID, mesmo cópia, usa o `maxSteps` configurado/padrão.

---

## Realtime / WebSocket (`realtime`)

`url` = `wss://` host fixo permitido, porta 443. Opcionais: `headers`, `connect` (`login` padrão | `auto` público), `onOpen` (até 10 mensagens), `heartbeat` (`everySec` 5–300 + `message`), `rules` (até 30). Cada regra combina até 6 condições em `match` e inclui `set` e/ou `push`:
- `set`: atualiza estado lido como `{{rt.nome}}` (`connected`, `messages` são reservados).
- `push`: atualiza coleção com `to`, `item`, `key`, `max` (1–500); mais recentes primeiro.

Ferramentas `send` mandam JSON/texto e podem aguardar `await.match` (1–60 s). `{{rid}}` (correlação, inclua você no campo que o servidor ecoa) e `{{now}}` (epoch ms) disponíveis.

---

## Templates `{{ }}`

Variáveis dependem do lugar: login fields em `login.request`; credenciais/`extract` em headers/verify; settings em painéis/ações; **parâmetros** em ferramentas; `rt.*` em realtime; `rid`/`now` em mensagens realtime; só parâmetros em `orderIntent`. Variável desconhecida é **erro**.

- `{{s.nome}}` → setting · `{{c.nome}}` → resultado de `compute`.
- `{{$.a.b[0]}}` → lê a resposta (em textos de painel, `message`, `response`; **não** em `path`/`query`/`headers`/`body`). Caminhos: `.nome`, `['nome com ponto']`, `[n]`, `[-1]`, `[*]`, `.*`. Sem `..` nem filtros `?()`.
- **Filtros encadeáveis:** `url`, `json`, `num`/`num:N` (N 0–8), `int`, `upper`, `lower`, `trim`, `default:X`, `date`, `pct:N`, `bool`, `raw`, `strip`, `trunc:N`, `base64`. Use `url` em valores que entram no `path`.

---

## Compute (`compute`)

Avalia expressões sobre resposta/settings/realtime/parâmetros, em ordem (os seguintes leem os anteriores por `c.nome`). Sem rede/arquivos/segredos. Suporta números, strings, booleanos, null, aritmética/lógica, condicionais, listas, mapas, indexação, lambdas, operações de lista (até 80 cálculos por item; teto de 3 milhões de operações; listas até 200 mil itens).

Funções: matemática (`abs`, `round`, `sqrt`, `num`, `int`, `str`, `bool`, `coalesce`); texto (`upper`, `lower`, `trim`, `replace`, `split`, `join`, `regex`, `date`, `now`); listas/séries (`map`, `filter`, `reduce`, `sort_by`, `zip_rows`, `group_by`, `rolling`, `crossover`, `crossunder`…); indicadores (`sma`, `ema`, `rsi`, `macd`, `bollinger`, `stoch`, `adx`, `ichimoku`, `supertrend`, `psar`, `vwap`…) e `indicators(...)`. **Não invente funções** — use só as implementadas.

---

## Capacidades (`capabilities`)

Declaradas na raiz, desligadas até o usuário autorizar. Workspace isolado por conector.

- **`terminal`**: ferramenta usa `shell.run` (+ `timeoutSec` 1–300, + `files` para gravar antes do comando). Sem heredoc nem echo/printf multilinha — scripts vão em arquivos declarativos. `setup` roda uma vez.
- **`files`**: `file.op` ∈ `read|write|list|delete|replace`. Caminhos relativos ao workspace, sem `/` inicial nem `..`. `write`/`delete`/`replace` exigem `risky: true`. `replace` usa `oldText`, `newText`, `allowMultiple`.
- **`browser`**: `fetch` abre HTTPS de host permitido (espera 0–10 s), retorna texto renderizado. Não contorna login/captcha.
- **`agent`**: ver bloco `agent`. Dry-run simula; não chama a LLM real.

---

## Saída VSL/copy (`outputPolicy`)

Ferramentas podem declarar `outputPolicy` tipo `vsl`: 3–12 seções, `wordsPerMinute` 80–240, `tolerance` 0.05–0.50, além de duração/idioma/instruções/termos proibidos. Valida estimativa de palavras, idioma (PT/EN/ES/FR), ordem dos cabeçalhos e termos proibidos.

---

## Checklist antes de entregar o JSON

- [ ] Raiz tem `id` (2–20, `a-z0-9`, começa com letra), `name`, `description`.
- [ ] `baseUrl` é `https://` de domínio público (ou ausente em conector só de cálculo).
- [ ] Nenhum segredo literal; credenciais via `login`/`settings` + `{{...}}`.
- [ ] Cada ferramenta: `name` snake_case + `description`; **uma** fonte só; `params` ≤ 12.
- [ ] `agent.maxSteps` ∈ 1–12 (padrão 6); `timeoutSec` ∈ 15–900.
- [ ] Operações de ordem/envio/arquivo destrutivo marcadas `risky: true`.
- [ ] Listas dentro dos limites (tools ≤30, panels ≤10, actions ≤10, settings ≤20, allowedHosts ≤8).
- [ ] Só funções/campos documentados; endpoints reais; ≤ 64 KB.

---

## Exemplo 1 — API pública (GET), com painel e ferramenta

```json
{
  "id": "catfacts",
  "name": "Cat Facts",
  "description": "Mostra curiosidades sobre gatos a partir de uma API pública.",
  "version": "1.0",
  "accent": "#7357F6",
  "baseUrl": "https://catfact.ninja",
  "panels": [
    {
      "type": "header",
      "title": "Curiosidade do dia",
      "subtitle": "{{$.fact}}",
      "tone": "neutral",
      "request": { "method": "GET", "path": "/fact" }
    }
  ],
  "tools": [
    {
      "name": "random_cat_fact",
      "description": "Retorna uma curiosidade aleatória sobre gatos.",
      "params": [
        { "name": "max_length", "description": "Tamanho máximo do texto.", "type": "integer", "required": false }
      ],
      "request": { "method": "GET", "path": "/fact", "query": { "max_length": "{{max_length}}" } },
      "response": "{{$.fact}}"
    }
  ]
}
```

## Exemplo 2 — API com chave (header) via setting + ferramenta com lista

```json
{
  "id": "weatherapi",
  "name": "Clima",
  "description": "Consulta a previsão do tempo de uma cidade por uma API com chave.",
  "baseUrl": "https://api.example.com",
  "headers": { "Authorization": "Bearer {{s.api_key}}" },
  "settings": [
    { "id": "api_key", "label": "Chave da API", "type": "text" },
    { "id": "unidade", "label": "Unidade", "type": "text", "default": "metric" }
  ],
  "tools": [
    {
      "name": "forecast",
      "description": "Previsão de alguns dias para a cidade informada.",
      "params": [
        { "name": "cidade", "description": "Nome da cidade.", "type": "string" },
        { "name": "dias", "description": "Quantos dias (1 a 7).", "type": "integer", "required": false }
      ],
      "request": {
        "method": "GET",
        "path": "/v1/forecast",
        "query": { "q": "{{cidade|url}}", "days": "{{dias}}", "units": "{{s.unidade}}" }
      },
      "list": {
        "rows": "$.forecast.days[*]",
        "item": "{{$.date}}: {{$.temp_c|num:0}}°C, {{$.condition}}",
        "max": 7
      }
    }
  ]
}
```

## Exemplo 3 — Conector com subagente (`agent` + `terminal` + `files`)

```json
{
  "id": "builderkit",
  "name": "Builder Kit",
  "description": "Cria e revisa pequenos projetos web no workspace do conector usando o agente.",
  "version": "1.0",
  "accent": "#7357F6",
  "capabilities": ["agent", "terminal", "files"],
  "panels": [
    { "type": "note", "text": "Os arquivos ficam no workspace isolado deste conector.", "tone": "neutral" }
  ],
  "tools": [
    {
      "name": "build_page",
      "description": "Cria ou atualiza uma página web responsiva a partir do pedido e salva os arquivos.",
      "risky": true,
      "params": [
        { "name": "pedido", "description": "O que a página deve ter (layout, conteúdo, estilo). Não inclua senhas/tokens." }
      ],
      "agent": {
        "task": "Desenvolva a interface pedida no workspace deste conector: responsiva, acessível, HTML semântico, com estados de carregamento/erro/vazio quando fizer sentido. Grave arquivos com caminhos relativos e rode os testes/build disponíveis. Ao final, liste os arquivos alterados e os comandos executados.\n\nPedido do usuário:\n{{pedido}}",
        "maxSteps": 6,
        "timeoutSec": 300
      }
    }
  ]
}
```

---

## Validação e instalação (como o Fluwy confere)

- **`connector_validate`**: parsing + validação estrutural/DSL (campos, tipos, templates, regras). Não executa nada.
- **`connector_test`** (dry-run offline): aplica guardrails estáticos com respostas/filesystem/browser **substitutos** e login sintético. Não abre rede, não resolve credenciais, não envia ordens/ações/pagamentos, não roda shell/setup/código. Ferramentas que dependem de shell/setup **falham fechadas** no teste.
- **Salvar no editor manual**: aceita JSON/YAML estruturalmente válido. O painel **Testar** do editor faz login e chamadas **reais** (cuidado com `risky`).

Se o serviço exigir OAuth com consentimento/PKCE, WebSocket binário, mTLS, captcha ou 2FA interativo, isso pode não ter suporte declarativo e exigir implementação nativa. Seja explícito sobre limites; nunca prometa ausência de bugs ou de perdas.
