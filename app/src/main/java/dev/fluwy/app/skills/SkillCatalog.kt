package dev.fluwy.app.skills

import java.text.Normalizer

/**
 * Lógica pura da tela de Skills: categoria, busca, filtro e seções (do usuário primeiro, depois do sistema).
 *
 * Categoria: `metadata.category` (ou `metadata.categoria`) do frontmatter, se houver; senão heurística estável por
 * palavras-chave em name + description (a primeira regra que casa vence; a ordem é fixa).
 */
object SkillCatalog {
    const val OTHER = "Outros"

    private val RULES: List<Pair<String, List<String>>> = listOf(
        "Código" to listOf("codigo", "code", "programa", "script", "api", "bug", "git", "kotlin", "python", "javascript", "sql", "deploy", "app", "software", "dev"),
        "Dados" to listOf("dados", "data", "planilha", "excel", "csv", "grafico", "analise", "estatistica", "dashboard", "relatorio de dados"),
        "Finanças" to listOf("financ", "dinheiro", "invest", "trade", "cripto", "bolsa", "orcamento", "contab", "imposto", "preco"),
        "Marketing" to listOf("marketing", "vendas", "anuncio", "seo", "copy", "campanha", "instagram", "tiktok", "youtube", "redes sociais", "vsl", "lead"),
        "Escrita" to listOf("texto", "escrev", "redac", "roteiro", "artigo", "blog", "email", "e-mail", "revis", "tradu", "historia", "conteudo", "post"),
        "Design" to listOf("design", "imagem", "logo", "visual", "cor", "ui", "layout", "slide", "apresentacao", "video"),
        "Pesquisa" to listOf("pesquis", "research", "busca", "fonte", "estudo", "resumo", "noticia", "compar"),
        "Produtividade" to listOf("agenda", "tarefa", "plano", "organiz", "produtiv", "rotina", "reuniao", "lembrete", "documento", "pdf"),
        "Saúde e bem-estar" to listOf("saude", "treino", "dieta", "nutri", "medit", "fitness", "sono"),
        "Educação" to listOf("aula", "ensin", "aprend", "estud", "professor", "curso", "quiz", "idioma"),
    )
    val CATEGORIES: List<String> = RULES.map { it.first } + OTHER

    fun norm(s: String): String = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

    fun category(name: String, description: String, metadata: Map<String, String> = emptyMap()): String {
        (metadata["category"] ?: metadata["categoria"])?.trim()?.takeIf { it.isNotEmpty() }?.let { m ->
            return CATEGORIES.firstOrNull { norm(it) == norm(m) } ?: m.replaceFirstChar { it.uppercase() }
        }
        val words = norm("$name ${description}").replace('-', ' ')
        val tokens = words.split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
        return RULES.firstOrNull { (_, kws) -> kws.any { k -> if (k.length <= 3) k in tokens else words.contains(k) } }?.first ?: OTHER
    }

    fun category(p: SkillPackage) = category(p.name, p.description, p.metadata)

    /** Busca em nome, descrição e conteúdo (o [content] é o SKILL.md; null se não lido). Sem acento e sem caixa. */
    fun matches(query: String, name: String, description: String, content: String?): Boolean {
        val terms = norm(query).split(Regex("\\s+")).filter { it.isNotBlank() }
        if (terms.isEmpty()) return true
        val hay = norm("$name ${name.replace('-', ' ')} $description ${content.orEmpty()}")
        return terms.all { hay.contains(it) }
    }

    data class Section(val title: String, val items: List<SkillPackage>)

    /**
     * Aplica busca + categoria e agrupa: "Minhas skills" (criadas/importadas) antes de "Do sistema" (nativas).
     * Dentro de cada seção, ordem alfabética estável. Seções vazias são omitidas.
     */
    fun sections(all: List<SkillPackage>, query: String, category: String?, content: (SkillPackage) -> String? = { null }): List<Section> {
        val filtered = all.filter { s -> (category == null || category(s) == category) && matches(query, s.name, s.description, if (query.isBlank()) null else content(s)) }
            .sortedWith(compareBy({ it.builtIn }, { it.name }))
        return listOf(
            Section("Minhas skills", filtered.filter { !it.builtIn }),
            Section("Do sistema", filtered.filter { it.builtIn }),
        ).filter { it.items.isNotEmpty() }
    }

    /** Categorias presentes (para os chips), na ordem fixa de [CATEGORIES], extras do metadata no fim. */
    fun presentCategories(all: List<SkillPackage>): List<String> {
        val present = all.map { category(it) }.toSet()
        return CATEGORIES.filter { it in present } + (present - CATEGORIES.toSet()).sorted()
    }
}
