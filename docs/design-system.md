# Fluwy Kit — padrão visual das telas

Código: `app/src/main/java/dev/fluwy/app/ui/kit/FluwyKit.kt`. Toda tela nova de lista/configuração segue este guia.

## Princípios
1. **Visão geral primeiro.** A tela raiz mostra grupos curtos; o raro vai para uma subtela (máx. ~10 linhas por grupo).
2. **Estado, não descrição.** O subtítulo diz o que está valendo agora ("3 conectados", "Tema do sistema"), não o que a tela faz.
3. **Linguagem simples.** Títulos curtos, em pt-BR, sem jargão; cabeçalhos em frase normal (nada de CAIXA ALTA).
4. **Sem bordas.** O contraste vem da superfície (`c.surface`) sobre o fundo (`c.bg`). Linhas de um grupo são separadas por 2 dp.
5. **Assinatura pixel.** Ícones sempre num `KitTile`: gradiente da cor + textura xadrez nas bordas (mesmo DNA do mascote).

## Componentes
| Componente | Uso |
|---|---|
| `KitHeader(text, count?, action?)` | Título de grupo; ação opcional à direita ("Ver todos", "Adicionar"). |
| `KitGroup { … }` | Cartão de cantos 22 dp que agrupa linhas. |
| `KitRow(title, icon, hue, sub, value?, chevron?, trailing?)` | Linha padrão (mín. 60 dp). `danger = true` para ações destrutivas. |
| `KitToggle` | Linha com interruptor; a linha inteira é clicável. |
| `KitBlock` | Conteúdo livre dentro do grupo (slider, campo). |
| `KitNote` | Explicação curta abaixo de um grupo. |
| `KitTabs` | Abas em pílula com contador. |
| `KitEmpty` | Estado vazio com o mascote, título, texto e um botão. |
| `KitHeroCarousel` / `KitFeature` | Destaques no topo (gradiente da cor + ícone d'água). |
| `KitPagedList` / `KitCatalogItem` | Catálogo em colunas de 3 que rolam na horizontal. |
| `KitProfileHeader` | Cabeçalho de entidade (perfil, app). |
| `Modifier.kitBleed()` | Faz carrosséis irem até a borda dentro de listas com margem. |

## Cores (`KitHue`)
Blue, Indigo, Violet, Pink, Red, Orange, Amber, Green, Teal, Brown, Slate. Cor fixa por assunto
(Memória = Violet, Cofre = Slate, Notificações = Red…). Itens dinâmicos usam `KitHue.of(nome)`.

## Medidas (`KitSpace`)
Margem da tela 16 dp · cantos do grupo 22 dp · azulejo 40 dp · padding da linha 14×12 dp.

## Compatibilidade
`SettingsLink`, `SectionLabel`, `FluwyCard`, `EmptyState` e os atalhos da sidebar já desenham no padrão do Kit;
telas antigas herdam o visual sem mudança. Em código novo, use os componentes `Kit*` direto.
