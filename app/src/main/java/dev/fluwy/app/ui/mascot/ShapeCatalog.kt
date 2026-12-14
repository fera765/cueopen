package dev.fluwy.app.ui.mascot

/** Estilo dos olhinhos das "Formas": dois traços inclinados ou dois pontos. */
enum class ShapeEyes { LINES, DOTS }

/** Forma lisa e colorida com olhinhos (família "Formas"). [eyeY] é a altura dos olhos (0 = topo, 1 = base). */
data class ShapeMascot(val key: String, val name: String, val eyes: ShapeEyes, val eyeY: Float = .45f, val eyeGap: Float = .15f) {
    val id: String get() = ShapeMascots.PREFIX + key
}

/**
 * Catálogo da família "Formas". O valor salvo em `AgentProfile.face` é "shape:<key>" ou
 * "shape:<key>@<MOVIMENTO>" (ex.: "shape:heart@BOUNCE"); sem movimento, usa Flutuar.
 * Puro (sem Android) para ser testável na JVM.
 */
object ShapeMascots {
    const val PREFIX = "shape:"

    val all: List<ShapeMascot> = listOf(
        ShapeMascot("circle", "Círculo", ShapeEyes.DOTS),
        ShapeMascot("egg", "Ovo", ShapeEyes.LINES, eyeY = .5f),
        ShapeMascot("squircle", "Squircle", ShapeEyes.DOTS),
        ShapeMascot("pill", "Pílula", ShapeEyes.LINES, eyeY = .47f),
        ShapeMascot("triangle", "Triângulo", ShapeEyes.DOTS, eyeY = .62f, eyeGap = .12f),
        ShapeMascot("drop", "Gota", ShapeEyes.LINES, eyeY = .6f),
        ShapeMascot("cloud", "Nuvem", ShapeEyes.DOTS, eyeY = .55f),
        ShapeMascot("hexagon", "Hexágono", ShapeEyes.LINES),
        ShapeMascot("pentagon", "Pentágono", ShapeEyes.DOTS, eyeY = .5f),
        ShapeMascot("diamond", "Losango", ShapeEyes.LINES, eyeY = .47f, eyeGap = .12f),
        ShapeMascot("trapezoid", "Trapézio", ShapeEyes.DOTS, eyeY = .52f),
        ShapeMascot("blob", "Bolha", ShapeEyes.LINES),
        ShapeMascot("heart", "Coração", ShapeEyes.DOTS, eyeY = .42f),
        ShapeMascot("clover", "Trevo", ShapeEyes.LINES, eyeY = .47f, eyeGap = .1f),
        ShapeMascot("flower", "Flor", ShapeEyes.DOTS, eyeY = .47f, eyeGap = .1f),
        ShapeMascot("star4", "Estrela", ShapeEyes.LINES, eyeY = .47f, eyeGap = .09f),
        // extras
        ShapeMascot("moon", "Lua", ShapeEyes.DOTS, eyeY = .47f, eyeGap = .1f),
        ShapeMascot("shield", "Escudo", ShapeEyes.LINES, eyeY = .42f),
        ShapeMascot("capsule", "Cápsula", ShapeEyes.DOTS, eyeY = .38f, eyeGap = .1f),
        ShapeMascot("wave", "Onda", ShapeEyes.LINES, eyeY = .5f),
        ShapeMascot("octagon", "Octógono", ShapeEyes.DOTS),
        ShapeMascot("arch", "Arco", ShapeEyes.LINES, eyeY = .5f),
    )

    val ids: List<String> = all.map { it.id }

    fun isShape(face: String): Boolean = face.startsWith(PREFIX)

    /** Forma de um valor salvo; null se não for "shape:" ou a chave não existir. */
    fun find(face: String): ShapeMascot? =
        if (!isShape(face)) null else face.removePrefix(PREFIX).substringBefore('@').let { k -> all.firstOrNull { it.key == k } }

    fun motion(face: String): MascotMotion =
        face.substringAfter('@', "").let { if (it.isBlank()) MascotMotion.FLOAT else MascotMotion.of(it) }

    /** Monta o valor salvo; Flutuar (padrão) não entra no id. */
    fun face(key: String, motion: MascotMotion): String =
        PREFIX + key + if (motion == MascotMotion.FLOAT) "" else "@" + motion.name
}
