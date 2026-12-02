# Skills (padrão Anthropic Agent Skills)

Um agente geral + skills: cada skill é uma pasta com `SKILL.md` (frontmatter YAML + instruções) e arquivos opcionais
(`scripts/`, `conhecimento/`, `assets/`). O agente vê só `name` + `description` das skills ativas e carrega o resto
sob demanda (divulgação progressiva).

## Arquivos
| Arquivo | Papel |
|---|---|
| `skills/SkillFrontmatter.kt` | Parser e validação do frontmatter (subconjunto de YAML: escalares, `|`/`>`, listas, mapa de um nível). |
| `skills/SkillPackage.kt` | Modelo da skill instalada (pasta) e leitura de `SKILL.md`. |
| `skills/SkillRepository.kt` | Biblioteca em `filesDir/skills/<nome>/`; estado (desativadas, nativas apagadas, versão semeada) em `filesDir/skills-state.json`. |
| `skills/BuiltinSkillSeeder.kt` | Copia as nativas de `assets/skills/` (lista em `assets/skills/index.txt`, linha `version=`). |
| `skills/SkillZipImporter.kt` | Validação e instalação de `.zip`. |
| `skills/SkillLoader.kt` | Resultado de `skill_load`: corpo do SKILL.md + árvore com caminhos `/root/skills/...`. |
| `prompts/DefaultsSkills.kt` | Textos `skills.load` e `skills.not_found`; a lista de skills no prompt fica em `agent_system` (`DefaultsAgente.kt`). |
| `ui/SkillsScreen.kt` | Biblioteca (gaveta "Skills"): ativar/desativar, apagar, importar `.zip`, "Nova skill". Tocar abre o gerenciador. |
| `ui/SkillFilesScreen.kt` | Gerenciador de arquivos da skill: árvore, criar arquivo/pasta, renomear, apagar com confirmação, exportar `.skill`. |
| `ui/SkillEditorScreen.kt` | Editor (rotas `skilledit/<nome>?path=` e `skillnew`): salvar valida o SKILL.md; "Nova skill" cria a pasta. |
| `skills/SkillFiles.kt` | Operações de arquivo confinadas à pasta da skill (sem `..`, links ou o marcador interno) e exportação `.zip`. |
| `skills/SkillDraft.kt` | Modelo de SKILL.md, criação validada (pasta temporária + rename) e regra "name = pasta" ao editar. |
| `ui/code/SyntaxHighlighter.kt`, `ui/code/CodeEditor.kt` | Realce próprio (Markdown + frontmatter YAML, YAML, Python, JS, Shell, JSON) via `VisualTransformation`, números de linha, quebra suave (padrão ligada; botão na barra alterna). |
| `ui/code/LineGutter.kt` | Números por linha lógica: na linha quebrada o número fica só na 1ª linha visual (mapeamento offset → linha visual vem do `TextLayoutResult`). |
| `skills/SkillPromptBlock.kt` | Bloco `<available_skills>` (name, description, location) no prompt, escapado e limitado. |
| `agent/SkillActivity.kt` | Pílulas de skill: carregada, conhecimento/arquivo lido, script executado (com o nome da skill). |
| `skills/creator/QuickSkillFactory.kt` | Modo rápido (exército/seções): reaproveita skill que sirva e esteja completa (`SkillMatcher`) ou planeja+gera+valida+instala sem rodadas de avaliação. |
| `skills/creator/SpecialistSkillSpec.kt` | Estrutura obrigatória do especialista (SKILL.md + conhecimento/ + assets/ + scripts/ se determinística) e bloqueio de `allowed-tools`/segredos. |
| `agent/SpecialistScope.kt` | Isolamento: especialista vê/carrega só a própria skill. |
| `skills/creator/*` | skill-creator: `SkillPlanner`, `SkillGenerator`, `SkillEvaluator`, `SkillEvals`, `SkillCreatorLoop`, `SkillEditLoop`, `LineDiff` (sem Android), `SkillEditRunner` (chat de edição), `CreatorJson` (JSON tolerante), `CreatorModel` (porta; `OpenRouterCreatorModel` no app), `SkillCreatorRunner` (cartão no chat). |
| `prompts/DefaultsSkillCreator.kt` | Prompts `skill_creator.*` (plan, generate, fix_invalid, revise, cases, run, trigger, judge, started, busy). |
| `ui/SkillCreatorDialog.kt` | Diálogo "Criar com IA" (tela Skills e "Adicionar skill" da seção). |
| `ui/code/IncrementalHighlight.kt` | Realce com debounce fora da UI e reaproveitamento dos trechos fora da região editada. |
| `tools/skills/build_skills.py` | Gera as 56 skills nativas a partir das especificações `data_*.py` e do catálogo de bots. |

## Regras do frontmatter
- `name`: obrigatório, `^[a-z0-9]+(-[a-z0-9]+)*$`, até 64, sem "anthropic"/"claude", igual ao nome da pasta.
- `description`: obrigatória, até 1024, sem tags XML; deve dizer o que faz e quando usar.
- Opcionais: `license`, `allowed-tools`, `metadata`, `compatibility`. Outras chaves são erro.

## Nativas e atualização
Cada nativa copiada recebe `.fluwy-builtin` com o hash do conteúdo embarcado. Numa versão nova do índice, a skill só é
sobrescrita se o hash atual da pasta for igual ao do marcador (o usuário não editou). Nativa apagada pelo usuário não volta.
Na primeira execução do motor novo, a pasta `filesDir/skills` do formato antigo é apagada.

## Sandbox
`init-sandbox.sh` monta `SKILLS_ROOT` (`filesDir/skills`) em `/root/skills` (bind do proot). `Sandbox.hostFile` traduz
`/root/skills/...` para a pasta do app, então `file_read` e o terminal veem os mesmos arquivos.

## Importação de .zip
Até 20 MB compactado, 30 MB descompactado, 5 MB por arquivo e 300 arquivos. `SKILL.md` na raiz ou numa única pasta de
topo; caminhos absolutos ou com `..` (zip-slip), links simbólicos, binários executáveis (ELF/PE/Mach-O, `.exe`, `.so`…),
`.env` e `.git` são recusados; nome repetido é recusado. Tudo é validado antes de gravar; a gravação usa pasta
temporária e renomeia no fim. O relatório lista cada erro em pt-BR.

## Skill-creator
Entradas: `@skill-creator <descrição>` ou `/skill-creator <descrição>` no chat, ferramenta `skill_create` do agente (inclusive quando
`create_section` pede skills que não existem), botão "Criar com IA" na tela Skills e no diálogo "Adicionar skill" da seção (a skill
criada entra no time ao ser instalada). Usa o modelo principal do provedor configurado.

Segue o processo recomendado pela Anthropic (skill-creator oficial + "Skill authoring best practices"), em versão rápida:

```mermaid
flowchart TD
    A[Pedido] --> P[Capturar a intenção: casos de uso, gatilhos,<br/>SKILL.md x conhecimento x scripts]
    P -->|falta o essencial| Q[ask_question: até 3 perguntas] -->|respostas ou 'você decide'| P
    P --> C[Evals PRIMEIRO: 10 devem acionar + 3 não devem<br/>prompt, expected_output, expectations]
    C --> B[Linha de base SEM a skill<br/>mesmos casos, contexto separado]
    B --> G[Skill MÍNIMA que resolve os evals<br/>validar frontmatter, caminhos, &lt;500 linhas]
    G -->|inválido| F[fix_invalid, até 2x] --> G
    G --> E{Rodada N: casos em paralelo, máx. 4 chamadas}
    E --> T[Acionamento: só name + description]
    T --> X[Execução: system do agente + skill_load simulado]
    X --> J[Avaliador: rubrica objetiva, JSON pass/motivo]
    J --> S{Tudo passou?}
    S -->|sim, para cedo| I[installGenerated ativa + evals/evals.json]
    S -->|só acionamento falhou| D[Otimizar a description] --> E
    S -->|execução falhou| R[Revisar o corpo pelas falhas observadas] --> E
    S -->|limite 5 rodadas / 600 mil tokens| RD[Rascunho desativado + falhas no chat]
```

- Perguntas: `skill_creator.plan` com a flag `ask` pode devolver `questions`; o runner mostra um card `ask_question` e, ao responder
  (ou fechar), retoma com `skill_creator.with_answers`. Seções autônomas não perguntam.
- Contexto separado: cada caso roda sem o histórico do chat; os arquivos complementares entram como "o que file_read devolveria".
  Placar = pass rate das assertions (benchmark Anthropic), ex.: "pass rate 100% (linha de base 40%, +60 pp)".
- Rápido: `SkillEvaluator` usa `Semaphore` (4); um caso que passou é reaproveitado enquanto a parte que ele testa não muda
  (acionamento → name+description; execução → corpo + arquivos, sem evals/). Assim, otimizar só a description não reexecuta os casos.
- Evals salvos em `evals/evals.json` dentro da skill (formato do skill-creator da Anthropic + `should_trigger`).
- Pausa/continuar mantida: o rascunho (com evals) é a semente de `/skill-creator continuar`.

### Paridade com o skill-creator oficial (anthropics/skills)
- **Grading por assertion** (`SkillGrading`, prompt `skill_creator.judge` = agents/grader.md): cada expectation tem `passed` +
  `evidence`; expectation não julgada conta como falha. `grading.json` no schema oficial.
- **Com e sem skill em paralelo**: a linha de base (sem skill; na edição, a versão anterior) roda junto da rodada 1.
- **Benchmark** (`SkillBenchmark`): `benchmark.json` com `runs[].configuration` `with_skill`/`without_skill`, `run_summary` com
  mean/stddev/min/max do pass_rate e `delta`, e notas do analyzer (assertion que passa 100% nos dois lados não diferencia).
  A "nota 10/10" é **derivada**: `score10 = pass_rate × 10`; critério de instalação = 100% das assertions + acionamento correto.
  Se não atingir em 5 rodadas, vira rascunho desativado: o usuário revisa as falhas no chat e **aceita** (ativa) ou pede ajustes (Editar com IA).
- **Workspace** fora da skill (`<rascunho>-workspace/iteration-N/benchmark.json`, `eval-K/<config>/grading.json`, `history.json`).
- **Otimização da description** (`DescriptionOptimizer` = run_loop.py): trigger evals estratificados treino/teste (holdout 0,4,
  semente fixa), 3 execuções por consulta, limiar 0,5, até 5 iterações; quem melhora só vê falhas do treino; a melhor é
  escolhida pela nota no teste.
- **Validação** = quick_validate.py: chaves `name, description, license, allowed-tools, metadata, compatibility`; name kebab-case
  ≤64 sem hífen no início/fim/duplo; description ≤1024 sem `<`/`>`; compatibility ≤500.
- **Empacotamento** = package_skill.py: exporta `<nome>.skill` (zip com `<nome>/` na raiz), sem `evals/` da raiz,
  `__pycache__`, `node_modules`, `*.pyc`, `.DS_Store`. A importação aceita `.skill` e `.zip`.
- Diferenças que ficam: sem viewer HTML (a revisão é no chat), 1 execução por configuração (custo no celular), sem
  comparador cego (agents/comparator.md) nem métricas de tempo/tokens por run.

## Tela de Skills: busca, categorias e seções
`SkillCatalog` (lógica pura, `SkillCatalogTest`): busca sem acento em nome, descrição e conteúdo do SKILL.md; chips de categoria
(`metadata.category`/`metadata.categoria` ou heurística fixa por palavras-chave); seções "Minhas skills" (criadas/importadas)
antes de "Do sistema" (nativas), em ordem alfabética.

## Editar com IA (skill-editor)
O chat também recebe `editTarget = EditTarget("skill", nome)`: `skill_create` e `skill_edit` de outra skill são recusados (ver agent-loop.md, “Edição vinculada”). O SkillEditLoop já grava só na skill alvo.
Botão "Editar com IA" (ícone de estrela) na lista de skills, ao lado de "Editar código", e na barra do gerenciador de arquivos.
Abre um chat `Session.skillEditName = <nome>` com só a mensagem de boas-vindas (`skill_editor.welcome`); nada vai ao modelo até o
usuário pedir. Cada mensagem vira `SkillEditRunner.start` → `SkillEditLoop`. Também pela ferramenta do agente `skill_edit(name, request)`
("edite a skill X…").

```mermaid
flowchart TD
    U[Pedido de mudança] --> L[Carregar a skill instalada]
    L --> EV[Evals salvos evals/evals.json<br/>+ casos novos do pedido]
    EV --> BL[Linha de base = versão instalada]
    BL --> ED[Mudanças mínimas e focadas<br/>arquivos alterados + deleted + summary]
    ED --> V[Revalidar] --> R{Evals em contexto separado}
    R -->|passou| W[replaceFiles: substitui + salva evals<br/>diff e resumo no chat]
    R -->|só acionamento| OD[Otimizar description] --> R
    R -->|falhou, até 3 rodadas| ED
    R -->|limite/orçamento| K[Mantém a anterior + explica + diff tentado]
```

- `SkillRepository.replaceFiles` grava com cópia de segurança (restaura se falhar) e preserva ocultos (marcador de nativa).
- Diff: `LineDiff` (lista de arquivos +/− e trecho `diff` do SKILL.md).

## Acionamento (nível 1 da divulgação progressiva)
O prompt do agente geral traz `<available_skills>` com `<skill><name/><description/><location/></skill>` de cada skill ativa
(texto escapado: descrição não abre/fecha tags). Regras (seção "Skills" de `agent_system`): carregar com `skill_load` ANTES de
começar tarefa coberta por uma skill; só as relevantes (normalmente uma); não carregar para conversa simples nem recarregar;
seguir as instruções carregadas; ler `conhecimento/` sob demanda; rodar `scripts/` pelo shell em vez de reescrevê-los; skill não
concede permissões. As 56 descrições nativas seguem "o que faz" + "Use quando …" com vários termos do usuário (teste).

## Especialistas do exército

Ver [sections-and-teams.md](sections-and-teams.md#exército-de-skills): cada especialista é uma skill completa, roda em contexto próprio só com ela e o chat mostra o cartão "Skill carregada".

## Pílulas no chat
| Ação | Pílula | Tocar |
|---|---|---|
| `skill_load` | "Skill carregada · <nome>" (ou "Skill não encontrada") | instruções + árvore carregadas |
| `file_read` em `/root/skills/<n>/conhecimento/…` | "Skill <n> · conhecimento lido: <arquivo>" | conteúdo lido |
| `file_read` em outro arquivo da skill | "Skill <n> · arquivo lido: <caminho>" | conteúdo |
| `shell` com `/root/skills/<n>/scripts/<x>` | "Skill <n> · script executado: <x>" | saída |
| Especialista do exército/seção | "Especialista · <papel> → skill <n> (reutilizada/criada)" | arquivos criados |

## Decisões e fontes (Anthropic)
- Um agente geral + skills, não vários agentes: [Don't Build Agents, Build Skills Instead](https://www.ai.engineer/talks/CEvIs9y1uog-agent-skills)
  e [Building agents with Skills](https://claude.com/blog/building-agents-with-skills-equipping-agents-for-specialized-work) ("skills turn a capable generalist into a knowledgeable specialist").
- Só name+description no prompt; SKILL.md ao acionar; arquivos sob demanda; acionamento decidido por name+description — por isso o bloco
  `<available_skills>` e o cuidado com as descrições: [Equipping agents for the real world with Agent Skills](https://www.anthropic.com/engineering/equipping-agents-for-the-real-world-with-agent-skills).
- Scripts executados em vez de regenerar código (determinismo, sem gastar contexto) e auditoria de skills de terceiros (descrições
  tratadas como metadados, sem conceder permissões): mesmo artigo.
- Skills criadas pelo próprio agente (skill-creator; modo rápido no exército): palestra acima.
- Processo do skill-creator (capturar intenção, entrevistar, evals com/sem skill, avaliador, iterar, otimizar a description,
  `evals/evals.json`): skill oficial [skill-creator](https://github.com/anthropics/skills/tree/main/skills/skill-creator) do repositório anthropics/skills.
- Concisão, graus de liberdade, divulgação progressiva (referências a um nível), nomes e descrições em 3ª pessoa (o que faz + quando usar),
  evals antes da documentação, testar com os modelos de uso e iterar com "Claude A / Claude B" (um escreve, outro usa em contexto limpo):
  [Skill authoring best practices](https://platform.claude.com/docs/en/agents-and-tools/agent-skills/best-practices)
  ([cópia em docs.claude.com](https://docs.claude.com/en/docs/agents-and-tools/agent-skills/best-practices)).

## Pausar o skill-creator
Enquanto o skill-creator roda num chat (`SkillCreatorRunner.active`), o botão Enviar do composer vira Pausar. Pausar cancela a coroutine,
marca o passo como "pausado" e guarda a pasta do rascunho; `/skill-creator continuar` retoma do rascunho (`SkillCreatorLoop.run(request, seed)`
pula planejar/gerar quando o rascunho é válido). Pausas ficam em memória: fechar o app perde o ponto de retomada (o rascunho continua no workspace).

## Testes
`SkillCreatorSeedTest`, `CommandTokensTest`,
`SkillPromptBlockTest` (formato do bloco, escape, limite, qualidade das 56 descrições), `LineGutterTest`, `SkillActivityTest`, `QuickSkillFactoryTest`,
`SkillFrontmatterTest`, `SkillZipImporterTest`, `SkillRepositoryTest`, `BuiltinSkillsAssetsTest` (valida as 56 nativas),
`SkillEditorCreateTest` (criação pelo editor e gerenciador de arquivos), `SyntaxHighlighterTest`, `IncrementalHighlightTest`,
`SkillCreatorLoopTest` (modelo fake: evals antes da skill, linha de base, parada antecipada, concorrência limitada, otimização da
description com reaproveitamento, perguntas, rascunho no limite, nome repetido, orçamento, JSON tolerante), `SkillEditLoopTest`
(substitui se passar com evals salvos e diff; mantém a anterior se falhar).

## Limitações
- Skills desativadas continuam visíveis em `/root/skills` (o `skill_load` recusa).
- Skill-creator: a avaliação não executa scripts/ (as chamadas isoladas não têm ferramentas); o fluxo vive na memória do processo
  (fechar o app interrompe) e o custo é alto (~3 chamadas por caso na 1ª rodada, menos nas seguintes pelo reaproveitamento).
- Avaliação usa o mesmo modelo do app para executar e julgar (o oficial sugere comparar modelos); sem execução real de scripts.
- Skill-editor: pausar e "continuar" refaz o pedido de edição do início; editar uma nativa pode ser sobrescrito numa atualização das nativas.
- O catálogo de bots (`agentbots.json`) foi removido; `tools/skills/build_skills.py` precisa do JSON do histórico do git para
  regenerar as nativas.
- Editor: com quebra ligada os números vêm do layout do campo (um quadro de atraso ao digitar); realce desligado acima de 1 milhão de caracteres (acima de 20 mil, com debounce); arquivos acima de 1 MB ou binários não abrem no editor.
