package dev.fluwy.app.ui.mascot

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin

// ---------- família "Formas": forma lisa na cor do Agent, sem contorno, olhinhos brancos ----------

/** Cache de caminhos por (forma, tamanho): o desenho por quadro só aplica transformações. */
private val shapePathCache = android.util.LruCache<String, Path>(64)

internal fun shapePath(key: String, s: Float): Path {
    val k = "$key|${s.toInt()}"
    shapePathCache.get(k)?.let { return it }
    return buildShapePath(key, s).also { shapePathCache.put(k, it) }
}

private fun pt(s: Float, x: Float, y: Float) = Offset(x * s, y * s)

/** Polígono com cantos arredondados (quadráticas em cada vértice); [k] = fração da aresta usada no arredondamento. */
private fun roundedPoly(pts: List<Offset>, k: Float): Path = Path().apply {
    val n = pts.size
    fun lerp(a: Offset, b: Offset, t: Float) = Offset(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
    for (i in 0 until n) {
        val prev = pts[(i - 1 + n) % n]; val cur = pts[i]; val next = pts[(i + 1) % n]
        val a = lerp(cur, prev, k); val b = lerp(cur, next, k)
        if (i == 0) moveTo(a.x, a.y) else lineTo(a.x, a.y)
        quadraticBezierTo(cur.x, cur.y, b.x, b.y)
    }
    close()
}

private fun regular(n: Int, cx: Float, cy: Float, r: Float, rot: Float = -90f, sx: Float = 1f): List<Offset> =
    (0 until n).map { i ->
        val a = ((rot + 360f * i / n) * PI / 180).toFloat()
        Offset(cx + cos(a) * r * sx, cy + sin(a) * r)
    }

/** Curva polar amostrada (bolha, squircle, onda). */
private fun polar(cx: Float, cy: Float, steps: Int = 96, f: (Float) -> Offset): Path = Path().apply {
    for (i in 0..steps) {
        val p = f((2 * PI * i / steps).toFloat())
        if (i == 0) moveTo(cx + p.x, cy + p.y) else lineTo(cx + p.x, cy + p.y)
    }
    close()
}

private fun circles(s: Float, vararg c: Triple<Float, Float, Float>): Path = Path().apply {
    c.forEach { (x, y, r) -> addOval(Rect(Offset(x * s, y * s), r * s)) }
}

private fun buildShapePath(key: String, s: Float): Path {
    val c = s / 2
    return when (key) {
        "circle" -> Path().apply { addOval(Rect(Offset(c, c), s * .4f)) }
        "egg" -> Path().apply {
            moveTo(c, s * .08f)
            cubicTo(s * .78f, s * .08f, s * .86f, s * .62f, s * .82f, s * .7f)
            cubicTo(s * .76f, s * .9f, s * .24f, s * .9f, s * .18f, s * .7f)
            cubicTo(s * .14f, s * .62f, s * .22f, s * .08f, c, s * .08f)
            close()
        }
        "squircle" -> polar(c, c) { a ->
            val cs = cos(a); val sn = sin(a); val r = s * .4f
            Offset(r * sign(cs) * abs(cs).pow(.5f), r * sign(sn) * abs(sn).pow(.5f))
        }
        "pill" -> Path().apply { addRoundRect(RoundRect(s * .08f, s * .28f, s * .92f, s * .72f, CornerRadius(s * .22f))) }
        "capsule" -> Path().apply { addRoundRect(RoundRect(s * .28f, s * .06f, s * .72f, s * .94f, CornerRadius(s * .22f))) }
        "triangle" -> roundedPoly(listOf(pt(s, .5f, .1f), pt(s, .92f, .86f), pt(s, .08f, .86f)), .22f)
        "drop" -> Path().apply {
            moveTo(c, s * .06f)
            cubicTo(s * .6f, s * .24f, s * .84f, s * .44f, s * .84f, s * .62f)
            cubicTo(s * .84f, s * .82f, s * .68f, s * .94f, c, s * .94f)
            cubicTo(s * .32f, s * .94f, s * .16f, s * .82f, s * .16f, s * .62f)
            cubicTo(s * .16f, s * .44f, s * .4f, s * .24f, c, s * .06f)
            close()
        }
        "cloud" -> Path().apply {
            addPath(circles(s, Triple(.3f, .58f, .2f), Triple(.5f, .44f, .26f), Triple(.72f, .56f, .2f)))
            addRoundRect(RoundRect(s * .1f, s * .54f, s * .9f, s * .78f, CornerRadius(s * .12f)))
        }
        "hexagon" -> roundedPoly(regular(6, c, c, s * .44f, rot = 0f), .2f)
        "pentagon" -> roundedPoly(regular(5, c, s * .53f, s * .44f), .2f)
        "octagon" -> roundedPoly(regular(8, c, c, s * .44f, rot = 22.5f), .2f)
        "diamond" -> roundedPoly(regular(4, c, c, s * .46f, sx = .85f), .22f)
        "trapezoid" -> roundedPoly(listOf(pt(s, .28f, .2f), pt(s, .72f, .2f), pt(s, .92f, .8f), pt(s, .08f, .8f)), .2f)
        "blob" -> polar(c, c) { a ->
            val r = s * .38f * (1f + .08f * sin(3 * a + .6f) + .05f * cos(5 * a) + .03f * sin(2 * a))
            Offset(cos(a) * r, sin(a) * r)
        }
        "wave" -> polar(c, c) { a ->
            val r = s * .4f * (1f + .07f * sin(8 * a))
            Offset(cos(a) * r, sin(a) * r * .82f)
        }
        "heart" -> Path().apply {
            moveTo(c, s * .88f)
            cubicTo(s * .2f, s * .64f, s * .04f, s * .44f, s * .1f, s * .28f)
            cubicTo(s * .18f, s * .08f, s * .44f, s * .1f, c, s * .28f)
            cubicTo(s * .56f, s * .1f, s * .82f, s * .08f, s * .9f, s * .28f)
            cubicTo(s * .96f, s * .44f, s * .8f, s * .64f, c, s * .88f)
            close()
        }
        "clover" -> circles(s, Triple(.5f, .28f, .21f), Triple(.72f, .5f, .21f), Triple(.5f, .72f, .21f), Triple(.28f, .5f, .21f), Triple(.5f, .5f, .2f))
        "flower" -> Path().apply {
            for (i in 0 until 6) {
                val a = (i * PI / 3 - PI / 2).toFloat()
                addOval(Rect(Offset(c + cos(a) * s * .27f, c + sin(a) * s * .27f), s * .17f))
            }
            addOval(Rect(Offset(c, c), s * .26f))
        }
        "star4" -> {
            val pts = (0 until 8).map { i ->
                val a = (i * PI / 4 - PI / 2).toFloat(); val r = if (i % 2 == 0) s * .46f else s * .2f
                Offset(c + cos(a) * r, c + sin(a) * r)
            }
            roundedPoly(pts, .3f)
        }
        "moon" -> Path().apply {
            val full = Path().apply { addOval(Rect(Offset(c, c), s * .42f)) }
            val cut = Path().apply { addOval(Rect(Offset(c + s * .26f, c - s * .12f), s * .32f)) }
            op(full, cut, PathOperation.Difference)
        }
        "shield" -> Path().apply {
            moveTo(s * .14f, s * .2f)
            quadraticBezierTo(s * .14f, s * .1f, s * .26f, s * .1f)
            lineTo(s * .74f, s * .1f)
            quadraticBezierTo(s * .86f, s * .1f, s * .86f, s * .2f)
            lineTo(s * .86f, s * .48f)
            cubicTo(s * .86f, s * .72f, s * .64f, s * .86f, c, s * .93f)
            cubicTo(s * .36f, s * .86f, s * .14f, s * .72f, s * .14f, s * .48f)
            close()
        }
        "arch" -> Path().apply {
            moveTo(s * .14f, s * .86f)
            lineTo(s * .14f, s * .5f)
            cubicTo(s * .14f, s * .02f, s * .86f, s * .02f, s * .86f, s * .5f)
            lineTo(s * .86f, s * .86f)
            close()
        }
        else -> Path().apply { addOval(Rect(Offset(c, c), s * .4f)) }
    }
}

/**
 * Desenha uma forma da família "Formas": respiração sutil, olhos que piscam e olham para os lados,
 * mais o movimento escolhido (Flutuar, Pular…). Em [MascotMotion.NONE] o corpo fica parado; os olhos seguem vivos.
 */
internal fun DrawScope.drawShapeMascot(shape: ShapeMascot, color: Color, pose: MascotPose, motion: MascotMotion) {
    val w = size.width; val h = size.height
    val s = minOf(w, h)
    val path = shapePath(shape.key, s)
    val breath = if (motion == MascotMotion.NONE || pose.t == 0f) 0f else sin(pose.t * 2.1f) * .025f
    withTransform({
        applyMotion(motion, pose.t, w, h, pose.state)
        translate((w - s) / 2, (h - s) / 2)
        scale(1f + breath, 1f - breath * .6f, Offset(s / 2, s * .9f))
    }) {
        drawPath(path, color)
        shapeEyes(shape, s, pose)
    }
    if (pose.state == MascotState.SLEEPING) mascotZzz(w * .74f, h * .22f, w * .1f, pose.t, color)
}

private fun DrawScope.shapeEyes(shape: ShapeMascot, s: Float, pose: MascotPose) {
    val white = Color.White
    val cx = s / 2 + pose.lookX * s * .035f
    val cy = s * shape.eyeY + pose.lookY * s * .025f
    val gap = s * shape.eyeGap
    val open = (1f - pose.blink).coerceIn(0f, 1f)
    val sw = s * .045f
    for (side in intArrayOf(-1, 1)) {
        val x = cx + side * gap
        if (pose.state == MascotState.SLEEPING || open < .15f) {
            val r = s * .045f
            val p = Path().apply { moveTo(x - r, cy); quadraticBezierTo(x, cy + r * .9f, x + r, cy) }
            drawPath(p, white, style = Stroke(sw * .8f, cap = StrokeCap.Round))
            continue
        }
        when (shape.eyes) {
            ShapeEyes.DOTS -> {
                val r = s * .042f
                drawOval(white, Offset(x - r, cy - r * open), Size(r * 2, r * 2 * open))
            }
            ShapeEyes.LINES -> {
                // traços inclinados, apontando para dentro no topo: \ /
                val half = s * .05f * open
                val dx = s * .022f * -side
                drawLine(white, Offset(x - dx, cy - half), Offset(x + dx, cy + half), sw, StrokeCap.Round)
            }
        }
    }
    if (pose.talk > .06f) {
        val mw = s * .07f; val mh = s * (.02f + .05f * pose.talk)
        drawOval(white, Offset(s / 2 - mw / 2, cy + s * .09f), Size(mw, mh))
    }
}
