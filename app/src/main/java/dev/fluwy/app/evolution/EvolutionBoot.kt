package dev.fluwy.app.evolution

import android.content.Context

/** Liga a camada ao app: pasta local, log de atividade e erros. */
object EvolutionBoot {
    fun start(ctx: Context) {
        Evolution.log = { msg -> runCatching { dev.fluwy.app.diag.ActivityLog.write("evolução", msg) } }
        Evolution.init(ctx.filesDir)
        Evolution.repo?.extras = EvolutionExtrasPort(ctx.filesDir)
    }

    /** Pastas de dados extras incluídas no ZIP de exportação (skills, workflows e lições). */
    fun extras(ctx: Context): Map<String, java.io.File> = mapOf(
        "skills" to java.io.File(ctx.filesDir, "skills"),
        "workflows" to java.io.File(ctx.filesDir, "workflows"),
        "licoes" to java.io.File(java.io.File(ctx.filesDir, "memories"), dev.fluwy.app.agent.learning.LessonBook.DIR.removePrefix("/memories/").trimStart('/')),
    )
}
