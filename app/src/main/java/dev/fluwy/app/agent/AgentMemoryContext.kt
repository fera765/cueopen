package dev.fluwy.app.agent

/**
 * Contexto extra do prompt de sistema: índice da memória em arquivos (/memories) e lições do feedback 👍/👎 do tipo de
 * tarefa atual. Ambos são curtos; o índice muda só quando a memória muda e as lições vão para o fim ([PromptCacheLayout]).
 */
internal fun AgentRunner.memoryAndFeedbackContext(lastUser: String): String = buildString {
    runCatching {
        val idx = memFiles.index().filterNot { it.isBlank() }
        val general = idx.lines().filterNot { it.startsWith("- /memories/feedback/") }.joinToString("\n")
        if (general.isNotBlank()) append("\n\n").append(dev.fluwy.app.prompts.Prompts.render("memory_files.section", mapOf("index" to general)))
    }
    runCatching {
        val lessons = feedback.lessonsFor(lastUser)
        if (lessons.isNotBlank()) append("\n\n").append(dev.fluwy.app.prompts.Prompts.render("feedback.section",
            mapOf("type" to dev.fluwy.app.agent.feedback.FeedbackLessons.taskType(lastUser), "lessons" to lessons)))
    }
}
