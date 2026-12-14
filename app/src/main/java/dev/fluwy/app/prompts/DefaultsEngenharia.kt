package dev.fluwy.app.prompts

// Padrões de engenharia de software aplicados ao agente geral e ao exército (estrutura de pastas,
// injeção de dependência, versionamento e limite de tamanho de arquivo).
internal object DefaultsEngenharia {
    private fun p(id: String, title: String, default: String) = PromptDef(
        id = id, group = "Engenharia e estrutura", title = title,
        description = "Convenções de estrutura de código, DI, git e limite de arquivo, aplicadas quando o agente desenvolve software.",
        default = default,
    )

    val all = listOf(
        p("eng.conventions", "Convenções de estrutura (frontend, backend, git)", """## Estrutura de código (ao desenvolver software)
Ao criar ou editar projetos de software, siga uma estrutura de pastas profissional, com um arquivo por responsabilidade e arquivos pequenos (sempre abaixo de 800 linhas — divida antes de passar disso).

Frontend (React/TypeScript, padrão atual tipo Lovable / bulletproof-react):
- UM componente por pasta, nomeada em PascalCase, com o ponto de entrada em index.tsx. Ex.: src/components/Header/index.tsx.
- O estilo vai SEMPRE num arquivo ao lado: styles.ts (CSS-in-JS) ou styles.module.css. Nunca deixe o CSS solto — cada componente tem o seu styles. Ex.: src/components/Header/index.tsx + src/components/Header/styles.ts.
- Arquivos extras na mesma pasta quando precisar: types.ts, utils.ts, hooks.ts. O import continua curto, ex.: "@/components/Header".
- Pastas base do src: components (e components/ui para primitivos/shadcn), pages, hooks, lib, services, types. Em apps maiores, agrupe por funcionalidade em src/features/NOME.
- Exporte o componente por nome (named export) a partir do index; evite default export genérico.

Backend (Node/TypeScript em camadas, com injeção de dependência):
- Separe responsabilidades em src/config, src/controllers (ou routes), src/services, src/repositories, src/entities (ou models), src/dtos, src/middlewares, src/loaders e src/utils; a entrada fica em src/index.ts ou src/server.ts.
- Use injeção de dependência por CONSTRUTOR: o service recebe o repository pronto pelo construtor e nunca instancia a dependência dentro da própria classe (fica testável e desacoplado). Em projetos grandes, agrupe por domínio em src/modules/NOME (controller, service, repository, dto, entity).
- Cada pasta tem um único propósito: não misture regra de negócio com definição de rota.

Versionamento (git):
- Trabalhe sempre dentro de um repositório git. Faça commits pequenos e frequentes no formato Conventional Commits: tipo(escopo): resumo. Ex.: feat(header): adiciona menu responsivo.
- NUNCA faça push para um remoto sem aprovação explícita do usuário — push é ação irreversível."""),

        p("eng.file_too_long", "Aviso: arquivo acima de 800 linhas", """⚠ ERRO DE ESTRUTURA: o arquivo {{path}} ficou com {{lines}} linhas, acima do limite de 800. Um arquivo tão grande junta responsabilidades demais num só lugar. O conteúdo foi salvo, mas ANTES de seguir: divida-o em arquivos menores por responsabilidade (extraia componentes, hooks, estilos, tipos, rotas ou services para arquivos/pastas próprios) e deixe cada arquivo abaixo de 800 linhas."""),
    )
}
