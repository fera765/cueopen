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
| `ui/SkillFilesScreen.kt` | Gerenciador de arquivos da skill: árvore, criar arquivo/pasta, renomear, apagar com confirmação, exportar `.zip`. |
| `ui/SkillEditorScreen.kt` | Editor (rotas `skilledit/<nome>?path=` e `skillnew`): salvar valida o SKILL.md; "Nova skill" cria a pasta. |
| `skills/SkillFiles.kt` | Operações de arquivo confinadas à pasta da skill (sem `..`, links ou o marcador interno) e exportação `.zip`. |
| `skills/SkillDraft.kt` | Modelo de SKILL.md, criação validada (pasta temporária + rename) e regra "name = pasta" ao editar. |
| `ui/code/SyntaxHighlighter.kt`, `ui/code/CodeEditor.kt` | Realce próprio (Markdown + frontmatter YAML, YAML, Python, JS, Shell, JSON) via `VisualTransformation`, números de linha, quebra suave (padrão ligada; botão na barra alterna). |
| `ui/code/LineGutter.kt` | Números por linha lógica: na linha quebrada o número fica só na 1ª linha visual (mapeamento offset → linha visual vem do `TextLayoutResult`). |
| `skills/SkillPromptBlock.kt` | Bloco `<available_skills>` (name, description, location) no prompt, escapado e limitado. |
| `agent/SkillActivity.kt` | Pílulas de skill: carregada, conhecimento/arquivo lido, script executado (com o nome da skill). |
| `skills/creator/QuickSkillFactory.kt` | Modo rápido (exército/seções): reaproveita skill que sirva (`SkillMatcher`) ou planeja+gera+valida+instala sem rodadas de avaliação. |
| `skills/creator/*` | skill-creator: `SkillPlanner`, `SkillGenerator`, `SkillEvaluator`, `SkillCreatorLoop` (sem Android), `CreatorJson` (JSON tolerante), `CreatorModel` (porta; `OpenRouterCreatorModel` no app), `SkillCreatorRunner` (cartão no chat). |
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

```mermaid
flowchart TD
    A[Pedido] --> P[Planejar: casos de uso, gatilhos,<br/>SKILL.md x conhecimento x scripts]
    P --> G[Gerar arquivos + validar<br/>SkillFrontmatter, caminhos, &lt;500 linhas]
    G -->|inválido| F[fix_invalid, até 2x] --> G
    G --> D[(Rascunho em /root/workspace/skill-rascunhos)]
    D --> C[Casos: 10 positivos + 3 de não acionar]
    C --> E{Rodada N: para cada caso, chamadas isoladas}
    E --> T[Acionamento: só name + description]
    T --> X[Execução: system do agente geral + skill_load simulado]
    X --> J[Avaliador: JSON pass/motivo]
    J --> S{Tudo passou?}
    S -->|sim| I[installGenerated ativa<br/>link fluwy://skill/nome]
    S -->|não, N &lt; 5 e orçamento ok| R[Revisar a partir das falhas] --> E
    S -->|limite/orçamento| RD[Rascunho desativado + falhas no chat]
```

- Cada caso roda sem o histórico do chat; os arquivos complementares entram no system como "o que file_read devolveria".
- Caso negativo passa se o modelo NÃO acionaria a skill; positivo precisa acionar e passar no avaliador.
- Limites: 5 rodadas, 600 mil tokens; placar por rodada no passo `skill_create` do chat. Nome repetido ganha sufixo `-2`.

## Acionamento (nível 1 da divulgação progressiva)
O prompt do agente geral traz `<available_skills>` com `<skill><name/><description/><location/></skill>` de cada skill ativa
(texto escapado: descrição não abre/fecha tags). Regras (seção "Skills" de `agent_system`): carregar com `skill_load` ANTES de
começar tarefa coberta por uma skill; só as relevantes (normalmente uma); não carregar para conversa simples nem recarregar;
seguir as instruções carregadas; ler `conhecimento/` sob demanda; rodar `scripts/` pelo shell em vez de reescrevê-los; skill não
concede permissões. As 56 descrições nativas seguem "o que faz" + "Use quando …" com vários termos do usuário (teste).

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

## Pausar o skill-creator
Enquanto o skill-creator roda num chat (`SkillCreatorRunner.active`), o botão Enviar do composer vira Pausar. Pausar cancela a coroutine,
marca o passo como "pausado" e guarda a pasta do rascunho; `/skill-creator continuar` retoma do rascunho (`SkillCreatorLoop.run(request, seed)`
pula planejar/gerar quando o rascunho é válido). Pausas ficam em memória: fechar o app perde o ponto de retomada (o rascunho continua no workspace).

## Testes
`SkillCreatorSeedTest`, `CommandTokensTest`,
`SkillPromptBlockTest` (formato do bloco, escape, limite, qualidade das 56 descrições), `LineGutterTest`, `SkillActivityTest`, `QuickSkillFactoryTest`,
`SkillFrontmatterTest`, `SkillZipImporterTest`, `SkillRepositoryTest`, `BuiltinSkillsAssetsTest` (valida as 56 nativas),
`SkillEditorCreateTest` (criação pelo editor e gerenciador de arquivos), `SyntaxHighlighterTest`, `IncrementalHighlightTest`,
`SkillCreatorLoopTest` (modelo fake: passa na 2ª rodada, rascunho no limite, nome repetido, não acionamento, orçamento, JSON tolerante).

## Limitações
- Skills desativadas continuam visíveis em `/root/skills` (o `skill_load` recusa).
- Skill-creator: a avaliação não executa scripts/ (as chamadas isoladas não têm ferramentas); o fluxo vive na memória do processo
  (fechar o app interrompe) e o custo é alto (~3 chamadas por caso por rodada).
- O catálogo de bots (`agentbots.json`) foi removido; `tools/skills/build_skills.py` precisa do JSON do histórico do git para
  regenerar as nativas.
- Editor: com quebra ligada os números vêm do layout do campo (um quadro de atraso ao digitar); realce desligado acima de 1 milhão de caracteres (acima de 20 mil, com debounce); arquivos acima de 1 MB ou binários não abrem no editor.
