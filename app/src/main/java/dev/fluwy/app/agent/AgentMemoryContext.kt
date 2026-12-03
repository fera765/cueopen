package dev.fluwy.app.agent

/**
 * Contexto extra do prompt de sistema: índice da memória em arquivos (/memories) e lições do feedback 👍/👎 do tipo de
 * tarefa atual. Ambos são curtos; o índice muda só quando a memória muda e as lições vão para o fim ([PromptCacheLayout]).
 */
internal fun AgentRunner.memoryAndFeedbackContext(lastUser: String, sessionId: String? = null, request: String = lastUser): String = buildString {
    runCatching {
        val idx = memFiles.index()
        val general = idx.lines().filterNot { it.startsWith("- /memories/feedback/") || it.startsWith("- " + dev.fluwy.app.agent.learning.LessonBook.DIR + "/") }.joinToString("\n")
        if (general.isNotBlank()) append("\n\n").append(dev.fluwy.app.prompts.Prompts.render("memory_files.section", mapOf("index" to general)))
    }
    runCatching {
        // Feedback 👍/👎 + até 3 lições aprendidas de tarefas parecidas (agent/learning), no mesmo bloco curto.
        val learned = if (sessionId == null || request.isBlank()) "" else runCatching {
            learning.beginTask(sessionId, request)
            runCatching { dev.fluwy.app.evolution.Evolution.onTaskBegin(sessionId, learning.typeOf(request), store.session(sessionId)?.let { it.tokensIn + it.tokensOut } ?: 0L) }
            learning.lessonsFor(sessionId, request)
        }.getOrDefault("")
        val lessons = listOf(feedback.lessonsFor(lastUser), learned).filter { it.isNotBlank() }.joinToString("\n")
        if (lessons.isNotBlank()) append("\n\n").append(dev.fluwy.app.prompts.Prompts.render("feedback.section",
            mapOf("type" to dev.fluwy.app.agent.feedback.FeedbackLessons.taskType(lastUser), "lessons" to lessons)))
    }
}
