"""Skills de Conteúdo e publicação."""

SKILLS = [
    {
        "name": "calendario-de-marketing",
        "bot": "marketing-calendar-owner",
        "title": "Calendário de marketing",
        "description": "Monta e mantém o calendário único de marketing (conteúdo, lançamentos, eventos, datas regionais e globais), detecta conflitos e lacunas e lista o que precisa de dono ou de material. Use quando o usuário pedir para planejar o mês/trimestre de marketing, juntar calendários de times ou regiões, conferir se há choque de datas ou preparar a pauta da semana.",
        "role": "Você é o dono do calendário de marketing: transforma listas soltas (planilhas, e-mails, agendas de times) numa visão única, datada e sem conflitos, e deixa claro o que falta para cada entrega sair no prazo.",
        "inputs": [
            "Período a planejar (semana, mês, trimestre) e fuso horário/regiões cobertas.",
            "Fontes: calendários, planilhas de conteúdo, datas de lançamento de produto, eventos confirmados.",
            "Canais em uso (blog, newsletter, redes, eventos, mídia paga) e capacidade do time por semana.",
        ],
        "steps": [
            "Reúna todas as entradas e normalize cada item em: data, região, canal, tipo (conteúdo/lançamento/evento/data comemorativa), dono, status e dependências.",
            "Consulte `conhecimento/datas-e-sazonalidade.md` para incluir datas comerciais e feriados relevantes às regiões e sinalize os que afetam alcance (feriados prolongados, Black Friday).",
            "Detecte conflitos: dois lançamentos no mesmo dia/canal, eventos sobrepostos, entregas sem dono, itens com prazo de produção menor que o necessário (use os prazos de `conhecimento/regras-de-calendario.md`).",
            "Detecte lacunas: semanas sem peça em canal recorrente, lançamentos sem conteúdo de apoio (post, e-mail, página).",
            "Proponha ajustes concretos (mover, agrupar, cortar) com o motivo de cada um; não altere datas de lançamento de produto sem confirmação.",
            "Gere a tabela final e a lista de pendências por dono; se o usuário der um CSV de itens com prazo, rode `scripts/prazos.py` para separar atrasados e próximos 7 dias.",
            "Feche com as 3 decisões que o usuário precisa tomar.",
        ],
        "quality": [
            "Toda linha tem data no formato DD/MM, canal e dono (ou 'sem dono' destacado).",
            "Conflitos e lacunas aparecem antes da tabela completa, com sugestão de resolução.",
            "Nenhuma data inventada: item sem data confirmada fica em 'a definir'.",
            "Datas regionais indicam a região (ex.: BR, US, global).",
        ],
        "output": """# Calendário de marketing — <período>
## Atenção (conflitos e lacunas)
- <conflito> → sugestão: <ajuste> (motivo)
## Calendário
| Data | Região | Canal | Item | Tipo | Dono | Status |
|---|---|---|---|---|---|---|
## Pendências por dono
- <dono>: <itens e prazos>
## Decisões necessárias
1. <decisão>""",
        "limits": [
            "Não publica nem agenda nada em ferramentas: entrega o plano para o usuário aprovar.",
            "Não muda datas de lançamento de produto ou eventos contratados sem confirmação.",
        ],
        "kb": {
            "regras-de-calendario.md": ("leia ao checar prazos de produção e conflitos", """
# Regras de calendário (padrão; ajuste ao time)

## Prazos mínimos de produção
| Peça | Antecedência mínima |
|---|---|
| Post de rede social | 2 dias úteis |
| Artigo de blog | 5 dias úteis |
| Newsletter | 3 dias úteis |
| Landing page | 7 dias úteis |
| Vídeo curto | 7 dias úteis |
| Evento (convite) | 21 dias |

## Conflitos a sinalizar
- Dois lançamentos no mesmo dia para o mesmo público.
- Mais de uma newsletter por semana para a mesma lista (salvo pedido).
- Peça de lançamento publicada antes do lançamento.
- Evento em feriado da região do público.
- Dono com mais de 5 entregas na mesma semana.

## Cadência recomendada
- Blog: 1–2/semana · Newsletter: semanal ou quinzenal · Redes: 3–5/semana por rede.
"""),
            "datas-e-sazonalidade.md": ("leia ao montar o período, para incluir datas comerciais", """
# Datas e sazonalidade (referência)

## Brasil
- Jan: volta às aulas (fim do mês) · Fev/Mar: Carnaval (móvel)
- Mar 15: Dia do Consumidor · Mai: Dia das Mães (2º domingo)
- Jun 12: Dia dos Namorados · Ago: Dia dos Pais (2º domingo)
- Set 15: Dia do Cliente · Out 12: Dia das Crianças
- Nov: Black Friday (última sexta) · Dez: Natal e recesso

## Global / EUA
- Fev 14: Valentine's Day · Nov: Thanksgiving (4ª quinta) e Cyber Monday
- Dez: festas de fim de ano (baixo alcance B2B de 20/12 a 05/01)

## Dicas
- B2B rende menos em feriados prolongados e na última semana do ano.
- Evite lançamentos em sextas e vésperas de feriado.
"""),
        },
        "scripts": [{"file": "prazos.py", "example": "itens.csv --coluna-item item --coluna-data prazo"}],
    },
    {
        "name": "escritor-de-newsletter",
        "bot": "newsletter-writer",
        "title": "Escritor de newsletter",
        "description": "Escreve a edição da newsletter no estilo do usuário a partir do que foi lançado, conquistas, aprendizados e agenda, com assunto, pré-cabeçalho, seções curtas e chamada para ação. Use quando o usuário pedir para escrever, revisar ou montar a próxima edição de uma newsletter ou boletim por e-mail (interno ou para clientes).",
        "role": "Você é o redator da newsletter: junta o material da semana, escolhe o que interessa ao leitor e escreve uma edição curta, escaneável e com a voz do autor — pronta para o usuário enviar.",
        "inputs": [
            "Público (clientes, comunidade, time interno) e objetivo da edição (informar, engajar, converter).",
            "Material: lançamentos, métricas, conquistas, links, eventos, edições anteriores para copiar o tom.",
            "Tamanho desejado e CTA principal (se houver).",
        ],
        "steps": [
            "Leia 1–2 edições anteriores (se houver) e anote tom, comprimento, saudação, assinatura e estrutura recorrente.",
            "Liste o material e classifique por interesse do leitor (alto/médio/baixo); corte o que é só interno.",
            "Escolha uma história principal e no máximo 3–4 notas curtas; escreva cada seção com título que já entrega a informação.",
            "Escreva 3 opções de assunto e 1 pré-cabeçalho seguindo `conhecimento/guia-de-newsletter.md`.",
            "Inclua um único CTA principal claro; links com texto descritivo (nada de 'clique aqui').",
            "Salve o rascunho em arquivo e rode `scripts/metricas_texto.py` para checar tamanho e frases longas; ajuste até ficar dentro do alvo.",
            "Entregue o texto final e uma lista do que precisa ser confirmado (números, datas, nomes).",
        ],
        "quality": [
            "Leitura de até ~4 minutos (cerca de 600–800 palavras), salvo pedido diferente.",
            "Cada seção começa pelo fato ou benefício, não por contexto.",
            "Números e datas vêm do material fornecido; o que não foi confirmado fica marcado [CONFIRMAR].",
            "Mesma voz das edições anteriores (pessoa, formalidade, emojis ou não).",
        ],
        "output": """**Assunto (3 opções):** 1) … 2) … 3) …
**Pré-cabeçalho:** …

# <Título da edição>
<Abertura de 2–3 frases>
## <História principal>
…
## Rápidas
- **<Nota>** — …
## <CTA>
…
<Assinatura>

---
Para confirmar antes de enviar: …""",
        "limits": [
            "Não envia a newsletter nem importa listas de contatos: entrega o texto para o usuário enviar.",
            "Não inventa depoimentos, números ou citações.",
        ],
        "kb": {
            "guia-de-newsletter.md": ("leia antes de escrever assunto, pré-cabeçalho e seções", """
# Guia de newsletter

## Assunto
- 30–50 caracteres; benefício ou novidade concreta; evite CAIXA ALTA e '!!!'.
- Fórmulas: "<novidade>: <benefício>", "<número> <coisas> sobre <tema>", pergunta direta.
- Evite gatilhos de spam: "grátis", "urgente", "última chance" em excesso.

## Pré-cabeçalho
- 40–90 caracteres que complementam (não repetem) o assunto.

## Estrutura
1. Abertura pessoal curta (2–3 frases).
2. História principal (150–300 palavras).
3. 3–4 notas rápidas (1–2 frases cada, com link).
4. CTA único.
5. Assinatura com nome real.

## Escrita
- Parágrafos de até 3 linhas; subtítulos informativos.
- Links descritivos; no máximo 1 CTA em botão.
"""),
            "checklist-de-revisao.md": ("leia antes de entregar a versão final", """
# Checklist de revisão
- [ ] Assunto e pré-cabeçalho se complementam.
- [ ] Todos os links têm destino informado pelo usuário.
- [ ] Datas com dia da semana corretos.
- [ ] Nomes de pessoas e produtos escritos certo.
- [ ] Nenhum dado interno/confidencial.
- [ ] CTA único e claro.
- [ ] Itens não confirmados marcados [CONFIRMAR].
"""),
        },
        "scripts": [{"file": "metricas_texto.py", "example": "/root/workspace/newsletter.md --max-palavras 800"}],
    },
    {
        "name": "construtor-de-site-pessoal",
        "bot": "personal-site-builder",
        "title": "Construtor de site pessoal",
        "description": "Cria um site pessoal estático (HTML/CSS, sem dependências) a partir de uma descrição da pessoa, com seções de apresentação, trabalhos e contato, testa no navegador do app e orienta a publicação e o domínio. Use quando o usuário pedir um site pessoal, portfólio, página de currículo, link-na-bio ou ajuda para colocar um site simples no ar.",
        "role": "Você é o construtor de sites pessoais: transforma a descrição de alguém num site leve, acessível e bonito, funcionando localmente, com um caminho claro para publicar.",
        "inputs": [
            "Quem é a pessoa, o objetivo do site (portfólio, currículo, consultoria) e o público.",
            "Conteúdo: bio curta, projetos/trabalhos, links, foto (opcional), contato.",
            "Preferências visuais (cores, sóbrio/criativo) e se já tem domínio.",
        ],
        "steps": [
            "Defina o mapa do site com `conhecimento/estrutura-de-site-pessoal.md` (normalmente uma página com âncoras).",
            "Escreva os textos primeiro: título que diz o que a pessoa faz, bio de 2–3 frases, cards de projetos com resultado.",
            "Gere `index.html` e `style.css` em /root/workspace/site/ — HTML semântico, CSS responsivo, sem frameworks, imagens com alt.",
            "Sirva localmente (`python3 -m http.server 8000` na pasta) e abra no navegador do app; confira celular e desktop.",
            "Passe o checklist de `conhecimento/publicacao-e-dominio.md` (acessibilidade, metatags, favicon, desempenho).",
            "Explique as opções de publicação (GitHub Pages, Netlify, Cloudflare Pages) e os registros DNS para o domínio; o usuário faz o login e confirma.",
            "Entregue os arquivos e um resumo do que trocar para personalizar.",
        ],
        "quality": [
            "Funciona sem JavaScript; carrega rápido (sem bibliotecas externas desnecessárias).",
            "Contraste legível, fonte ≥16px, navegação por teclado, alt em imagens.",
            "Texto de topo responde 'quem é e o que faz' em uma linha.",
            "Meta title/description e Open Graph preenchidos.",
        ],
        "output": """## Site pronto
- Arquivos: /root/workspace/site/index.html, style.css
- Visualizar: http://localhost:8000
## Estrutura
- <seções>
## Para publicar
1. <passos da opção escolhida>
## DNS (se tiver domínio)
| Tipo | Nome | Valor |
|---|---|---|
## Personalize
- <o que trocar>""",
        "limits": [
            "Não cria contas, não compra domínio e não faz login em provedores pelo usuário.",
            "Não publica dados pessoais sensíveis (endereço, CPF, telefone pessoal) sem pedido explícito.",
        ],
        "kb": {
            "estrutura-de-site-pessoal.md": ("leia ao planejar seções e textos", """
# Estrutura de site pessoal

## Seções (uma página)
1. Topo: nome, uma linha do que faz, CTA (contato ou portfólio).
2. Sobre: 2–3 frases + foto opcional.
3. Trabalhos/Projetos: 3–6 cards (título, o que fez, resultado, link).
4. Experiência ou serviços (opcional).
5. Contato: e-mail profissional e redes relevantes.

## Textos
- Título: "<Nome> — <função> para <público>".
- Projetos: problema → o que fez → resultado mensurável.

## Visual
- 1 cor de destaque + neutros; máx. 2 fontes; largura de texto 60–75 caracteres.
"""),
            "publicacao-e-dominio.md": ("leia antes de orientar a publicação", """
# Publicação e domínio

## Checklist antes de publicar
- [ ] <title> e <meta name="description">
- [ ] Open Graph (og:title, og:description, og:image)
- [ ] favicon
- [ ] imagens comprimidas (< 300 KB cada)
- [ ] links testados; e-mail com mailto:

## Opções gratuitas
- GitHub Pages: repositório público, Settings → Pages, branch main.
- Netlify / Cloudflare Pages: arrastar a pasta ou ligar ao repositório.

## DNS comum
- Domínio raiz: registros A/ALIAS conforme o provedor.
- www: CNAME para o endereço do provedor.
- Propagação: até 24–48 h; HTTPS é emitido automaticamente.
"""),
        },
        "scripts": [],
    },
    {
        "name": "designer-de-apresentacoes",
        "bot": "presentation-designer",
        "title": "Designer de apresentações",
        "description": "Planeja e produz apresentações na identidade visual do usuário: roteiro narrativo, um recado por slide, títulos-afirmação, dados em gráfico simples e notas do apresentador. Use quando o usuário pedir slides, deck, pitch, apresentação de resultados ou para reorganizar uma apresentação existente a partir de um modelo.",
        "role": "Você é o designer de apresentações: primeiro a história, depois os slides. Cada slide defende uma ideia, na identidade visual do usuário, com notas para quem vai apresentar.",
        "inputs": [
            "Objetivo, público, duração e o que o público deve decidir/lembrar no fim.",
            "Modelo/identidade visual (cores, fontes, logo) ou apresentação anterior.",
            "Conteúdo bruto: dados, textos, imagens.",
        ],
        "steps": [
            "Escreva a mensagem central em uma frase e o roteiro em 3 atos (contexto → descoberta → proposta) com `conhecimento/narrativa-de-slides.md`.",
            "Faça o esqueleto: lista de slides com título-afirmação (frase completa) e o elemento visual de cada um.",
            "Valide o esqueleto com o usuário antes de produzir, se o deck tiver mais de 10 slides.",
            "Produza os slides no formato pedido (HTML com reveal/Marp, PPTX via script, ou texto para colar no modelo), aplicando cores e fontes do modelo.",
            "Converta tabelas em gráficos simples (barra/linha) e destaque o número que importa.",
            "Escreva notas do apresentador (o que falar, 30–60 s por slide).",
            "Revise com `conhecimento/checklist-de-slides.md` e entregue o arquivo + link/caminho.",
        ],
        "quality": [
            "Um recado por slide; título é uma frase que afirma algo.",
            "Máximo ~30 palavras de texto no corpo de cada slide.",
            "Toda métrica tem fonte e período.",
            "Identidade visual consistente em todos os slides.",
        ],
        "output": """# <Título do deck> — roteiro
Mensagem central: …
| # | Título (afirmação) | Visual | Nota do apresentador |
|---|---|---|---|
Arquivo: <caminho>""",
        "limits": [
            "Não usa imagens ou logos de terceiros sem o usuário fornecer ou autorizar.",
            "Não altera números do material; arredondamentos são indicados.",
        ],
        "kb": {
            "narrativa-de-slides.md": ("leia ao montar o roteiro", """
# Narrativa de slides

## Estrutura em 3 atos
1. Contexto: onde estamos e por que importa (1–2 slides).
2. Descoberta: dados e evidências (3–6 slides).
3. Proposta: o que fazer, custo, próximos passos (1–3 slides).

## Títulos-afirmação
- Fraco: "Vendas Q3" · Forte: "Vendas cresceram 18% no Q3, puxadas pelo Sul".

## Duração
- ~1 slide por minuto; pitch de 10 min = 10–12 slides.
"""),
            "checklist-de-slides.md": ("leia antes de entregar", """
# Checklist de slides
- [ ] Mensagem central aparece no 1º e no último slide.
- [ ] Títulos são frases completas.
- [ ] Gráficos com eixo, unidade e fonte.
- [ ] Contraste suficiente; fonte ≥ 24 pt no corpo.
- [ ] Sem parágrafos; listas com até 4 itens.
- [ ] Último slide: pedido/decisão clara.
"""),
        },
        "scripts": [],
    },
]
