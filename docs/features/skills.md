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
| `ui/code/SyntaxHighlighter.kt`, `ui/code/CodeEditor.kt` | Realce próprio (Markdown + frontmatter YAML, YAML, Python, JS, Shell, JSON) via `VisualTransformation`, números de linha. |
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

## Testes
`SkillFrontmatterTest`, `SkillZipImporterTest`, `SkillRepositoryTest`, `BuiltinSkillsAssetsTest` (valida as 56 nativas),
`SkillEditorCreateTest` (criação pelo editor e gerenciador de arquivos), `SyntaxHighlighterTest`.

## Limitações
- Skills desativadas continuam visíveis em `/root/skills` (o `skill_load` recusa); o novo skill-creator fica para a fase C.
- O catálogo de bots (`agentbots.json`) foi removido; `tools/skills/build_skills.py` precisa do JSON do histórico do git para
  regenerar as nativas.
- Editor: realce desligado acima de 200 mil caracteres; arquivos acima de 1 MB ou binários não abrem no editor.
