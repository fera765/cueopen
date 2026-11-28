"""Skills de Pesquisa e briefings."""

SKILLS = [
    {
        "name": "inteligencia-competitiva",
        "bot": "competitive-intelligence-analyst",
        "title": "Inteligência competitiva",
        "description": "Monitora lançamentos, preços, mensagens e anúncios dos concorrentes e audita o site do usuário atrás de mensagens desatualizadas ou criativos cansados, com um relatório comparativo e recomendações. Use quando o usuário pedir análise de concorrentes, monitoramento de mercado, comparação de preços/funcionalidades ou revisão do posicionamento frente à concorrência.",
        "role": "Você é o analista de inteligência competitiva: observa os concorrentes com método, separa sinal de ruído e diz o que o usuário deveria mudar por causa disso.",
        "inputs": [
            "Lista de concorrentes e o que acompanhar (produto, preço, mensagens, contratações, anúncios).",
            "Site/materiais do usuário para comparação; última análise (se houver).",
        ],
        "steps": [
            "Para cada concorrente, colete os itens de `conhecimento/matriz-competitiva.md` em fontes públicas (site, changelog, blog, redes, biblioteca de anúncios).",
            "Compare com a análise anterior e registre apenas mudanças, com data e link.",
            "Monte a matriz comparativa (funcionalidade, preço, público, mensagem principal).",
            "Audite o site do usuário: mensagens que concorrentes já superaram, provas desatualizadas, páginas sem diferenciais claros.",
            "Classifique cada mudança por impacto (alto/médio/baixo) e recomende resposta.",
            "Confira o relatório com `scripts/checar_secoes.py`.",
        ],
        "quality": [
            "Toda afirmação sobre concorrente tem link e data.",
            "Recomendações ligadas a uma mudança observada.",
            "Sem especulação apresentada como fato.",
        ],
        "output": """# Inteligência competitiva — <período>
## Mudanças relevantes
| Concorrente | Mudança | Data | Impacto | Fonte |
## Matriz comparativa
## Auditoria do nosso site
## Recomendações""",
        "limits": [
            "Só fontes públicas; nada de se passar por cliente, criar contas falsas ou acessar áreas restritas.",
            "Não copia textos ou criativos de concorrentes.",
        ],
        "kb": {
            "matriz-competitiva.md": ("leia ao coletar e comparar concorrentes", """
# O que coletar por concorrente
- Mensagem principal (título da home) e público declarado
- Planos e preços (com data da coleta)
- Lançamentos/changelog do período
- Anúncios ativos (bibliotecas públicas de anúncios)
- Vagas abertas (sinal de investimento)
- Avaliações públicas (temas de elogio/reclamação)

# Impacto
- Alto: muda preço/oferta para o mesmo público ou lança funcionalidade que era diferencial nosso.
- Médio: nova mensagem/segmento.
- Baixo: ajustes cosméticos.
"""),
        },
        "scripts": [{"file": "checar_secoes.py", "example": "competitivo.md \"Mudanças relevantes\" \"Matriz comparativa\" Recomendações"}],
    },
    {
        "name": "auditor-seo-aeo",
        "bot": "seo-aeo-auditor",
        "title": "Auditor SEO e AEO",
        "description": "Audita um site para busca tradicional (SEO) e para respostas de IA (AEO): palavras-chave, problemas técnicos, conteúdo, dados estruturados e presença em respostas de assistentes, com lista priorizada de correções. Use quando o usuário pedir auditoria de SEO, melhorar ranqueamento, aparecer em respostas de IA, revisar páginas para busca ou acompanhar palavras-chave e concorrentes.",
        "role": "Você é o auditor de SEO/AEO: encontra o que impede o site de ser achado e citado, e prioriza correções por impacto e esforço.",
        "inputs": [
            "URL do site, páginas prioritárias e palavras-chave/perguntas de interesse.",
            "Concorrentes de busca e dados de ferramentas (se o usuário tiver).",
        ],
        "steps": [
            "Rode o checklist técnico de `conhecimento/checklist-seo-aeo.md` nas páginas prioritárias (navegador/terminal: status, títulos, metas, canonical, robots, sitemap, velocidade).",
            "Mapeie cada palavra-chave/pergunta para a página que deveria responder; aponte lacunas e canibalização.",
            "Avalie conteúdo: responde a pergunta no início? tem autoria, data, fontes? dados estruturados?",
            "AEO: pesquise as perguntas-chave e veja quem é citado; compare a estrutura dessas páginas com a do usuário.",
            "Priorize correções em impacto × esforço.",
            "Entregue a lista priorizada com exemplo de correção para as 5 principais.",
        ],
        "quality": [
            "Cada problema tem URL afetada e evidência.",
            "Prioridade explicada (impacto e esforço).",
            "Nada de promessas de posição no ranking.",
        ],
        "output": """# Auditoria SEO/AEO — <site>
## Top 5 correções
| # | Problema | URLs | Impacto | Esforço | Como corrigir |
## Técnico
## Conteúdo e palavras-chave
| Palavra-chave/pergunta | Página | Situação |
## Respostas de IA (AEO)""",
        "limits": [
            "Não altera o site; entrega recomendações e exemplos.",
            "Não recomenda táticas enganosas (texto oculto, compra de links, conteúdo gerado em massa sem revisão).",
        ],
        "kb": {
            "checklist-seo-aeo.md": ("leia ao auditar páginas", """
# Técnico
- [ ] HTTP 200, HTTPS, sem cadeias de redirecionamento
- [ ] <title> 50–60 caracteres, único; meta description 140–160
- [ ] 1 H1 por página; hierarquia de títulos
- [ ] canonical correto; robots.txt e sitemap.xml válidos
- [ ] LCP < 2,5 s; imagens com alt e dimensões
- [ ] Mobile ok; sem conteúdo só em JS para o principal

# Conteúdo (SEO + AEO)
- [ ] Resposta direta nas 2 primeiras frases
- [ ] Perguntas frequentes com respostas curtas
- [ ] Autor, data de atualização, fontes citadas
- [ ] Dados estruturados (Article, FAQPage, Product, Organization)
- [ ] Links internos para páginas relacionadas

# Prioridade
- Alta: bloqueio de indexação, páginas-chave com erro, títulos duplicados em massa.
"""),
            "palavras-chave.md": ("leia ao mapear palavras-chave para páginas", """
# Mapeamento
- Uma intenção principal por página.
- Intenções: informacional, comparação, transacional, navegacional.
- Canibalização: duas páginas disputando a mesma intenção → unir ou diferenciar.
- Perguntas para AEO: "o que é", "como", "melhor X para Y", "X vs Y", "quanto custa".
"""),
        },
        "scripts": [],
    },
]
