package dev.fluwy.app.data

/**
 * Fluwy Video (estúdio de vídeo HyperFrames). NÃO é mais um chat fixo único: cada clique no atalho "Fluwy Video"
 * abre um chat NOVO e comum, marcado com [Session.videoMode] = true. Esse chat é listado normalmente na sidebar
 * (como qualquer conversa) assim que recebe a primeira mensagem. A marca videoMode é o que injeta a persona do
 * HyperFrames, o header do estúdio e a splash.
 */
object VideoChat {
    const val TITLE = "Novo vídeo"

    /** Este chat é um estúdio de vídeo? (pela marca da sessão). */
    fun isVideo(session: Session?): Boolean = session?.videoMode == true
}
