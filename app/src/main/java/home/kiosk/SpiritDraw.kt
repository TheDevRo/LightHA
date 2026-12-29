package home.kiosk

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PaintingStyle
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.DrawScope
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

// The Spirit's drawing: a port of the approved mockup's draw(), in a 120 x 150 box. Only gradients, paths and clips (no
// blur, shaders or effects) so an old GPU copes. The head maths lives in SpiritMotion.kt; this only paints it.

/** What a drawing reuses from frame to frame, so the draw loop makes no paths of its own. */
internal class SpiritPaints {
    val clip = Path()
    val sprout = Path()
    val head = Path()
    val bucket = Array(6) { Path() }
    val lines = Paint().apply { color = Color.Black.copy(alpha = .24f); strokeWidth = .85f; style = PaintingStyle.Stroke; isAntiAlias = true }
    val pts = FloatArray(4 * CRT_LINES)
    val dots = DotBuckets()
}

private const val CRT_LINES = 70
private const val DEG = 57.29578f

private class BodySink(val p: Path) : PathSink {
    override fun moveTo(x: Float, y: Float) = p.moveTo(x, y)
    override fun lineTo(x: Float, y: Float) = p.lineTo(x, y)
    override fun quadTo(x1: Float, y1: Float, x: Float, y: Float) = p.quadraticTo(x1, y1, x, y)
    override fun cubicTo(x1: Float, y1: Float, x2: Float, y2: Float, x: Float, y: Float) = p.cubicTo(x1, y1, x2, y2, x, y)
    override fun close() = p.close()
}

private val BodyPaths by lazy { Array(3) { k -> Path().also { spiritBodyTrace(k, BodySink(it)) } } }

// Heads centred at (60, 50); each frame they are copied to where the head is.
private val HeadPaths by lazy {
    arrayOf(
        Path().apply { addRoundRect(RoundRect(35f, 17f, 85f, 81f, CornerRadius(25f))) },
        Path().apply { addOval(Rect(29f, 25f, 91f, 79f)) },
        Path().apply { addRoundRect(RoundRect(31f, 28f, 89f, 82f, CornerRadius(13f))) },
    )
}

private val CrtBand by lazy {
    Brush.verticalGradient(0f to Color.White.copy(alpha = 0f), .5f to Color.White.copy(alpha = .16f), 1f to Color.White.copy(alpha = 0f), startY = 0f, endY = 16f)
}

private val White0 = Color.White.copy(alpha = 0f)

private fun cl(v: Float, a: Float, b: Float) = min(b, max(a, v))
private fun mixf(a: Float, b: Float, t: Float) = a + (b - a) * t
private fun smoothf(a: Float, b: Float, v: Float): Float { val t = cl((v - a) / (b - a), 0f, 1f); return t * t * (3f - 2f * t) }

/** Colour [i] (the index into the rig's rgb array) at alpha [a]. */
private fun col(rgb: FloatArray, i: Int, a: Float = 1f) = Color(rgb[i] / 255f, rgb[i + 1] / 255f, rgb[i + 2] / 255f, cl(a, 0f, 1f))

private fun white(a: Float, c: Offset, r: Float) = Brush.radialGradient(listOf(Color.White.copy(alpha = cl(a, 0f, 1f)), White0), c, r)

/** Undoes the figure's overall scale about the base, leaving the canvas as it was before it. */
private fun undoZoom(c: Canvas, zs: Float) { c.translate(60f, 140f); c.scale(1f / zs, 1f / zs); c.translate(-60f, -140f) }

/** Dark lines scrolling down and a soft bright band rolling through, kept level however the head tilts. Call with the transform undone. */
private fun DrawScope.crtLines(c: Canvas, g: SpiritPaints, t: Float) {
    val gap = 2.2f; val off = (t * 3f) % gap
    for (i in 0 until CRT_LINES) { val y = -gap + off + i * gap + .425f; g.pts[4 * i] = 0f; g.pts[4 * i + 1] = y; g.pts[4 * i + 2] = 120f; g.pts[4 * i + 3] = y }
    c.drawRawPoints(PointMode.Lines, g.pts, g.lines)
    c.save(); c.translate(0f, (t * 20f) % 200f - 30f)
    drawRect(CrtBand, Offset.Zero, Size(120f, 16f))
    c.restore()
}

/** Dots as one filled path per alpha bucket. */
private fun DrawScope.paintDots(g: SpiritPaints) {
    val b = g.dots
    for (q in 0 until 6) {
        val n = b.n[q]; if (n == 0) continue
        val path = g.bucket[q]; path.rewind()
        val ap = path.asAndroidPath(); val a = b.xyr[q]
        var i = 0
        while (i < 3 * n) { ap.addCircle(a[i], a[i + 1], a[i + 2], android.graphics.Path.Direction.CW); i += 3 }
        drawPath(path, Color.White, alpha = min(.7f, (q + .5f) * .1f))
    }
}

/** Two soft colour blobs drifting round inside [shape]; their centres follow the colours' travel plus the follow-through slide. */
private fun DrawScope.flow(c: Canvas, shape: Path, r: SpiritRig, i0: Int, i1: Int, bx: Float, by: Float, rx: Float, ry: Float, rad: Float) {
    c.save(); c.clipPath(shape)
    for (k in 0..1) {
        val i = if (k == 0) i0 else i1; val ph = k * 3.1f
        val x = bx + sin((r.flowedX + r.layerFlowX) * 3f + ph + r.flowedSwirl) * rx
        val y = by + sin((r.flowedY + r.layerFlowY) * 3f + ph * 1.3f - r.flowedSwirl * .8f) * ry
        drawCircle(Brush.radialGradient(listOf(col(r.rgb, i, .6f), col(r.rgb, i, 0f)), Offset(x, y), rad), rad, Offset(x, y))
    }
    c.restore()
}

/** One eye: a pill cut by two level lids measured on its own size and rotated with it (shader.ts:229-250). [side] is -1 for the left eye. */
private fun DrawScope.eye(c: Canvas, g: SpiritPaints, ex: Float, ey: Float, rx: Float, ry: Float, side: Float, f: FloatArray, open: Float, swing: Float, alpha: Float) {
    val mul = 1f + f[K.uneven] * (if (side > 0f) 1f else -.4f); val ox = rx * f[K.eyeSize] * mul; val oy = ry * f[K.eyeSize] * mul; val mean = sqrt(ox * oy)
    val x = mixf(max(ox, 1.2f * mean), ox * f[K.eyeWide], open); val y = max(.5f, mixf(.16f * mean, oy * f[K.eyeTall], open)); val awake = smoothf(.2f, .8f, open)
    val halo = max(x, y) * 2.6f
    drawCircle(white(.38f * alpha * cl(f[K.glow], 0f, 1.6f), Offset(ex, ey), halo), halo, Offset(ex, ey))
    c.save(); c.translate(ex, ey); c.rotate(-side * f[K.eyeTilt] * swing * open)
    val rise = oy / 1.22f
    val lt = mixf(2f, f[K.lidTop] - (if (side > 0f) f[K.lidUneven] else 0f), awake) // lidUneven: one lid drops for a quizzical look
    val lb = mixf(2f, f[K.lidBottom], awake); val w = x + 4f
    val kt = f[K.lidTopLean] * side / ox; val kb = f[K.lidBottomLean] * side / ox
    val lid = g.clip; lid.rewind()
    lid.moveTo(-w, -rise * (lt - kt * w)); lid.lineTo(w, -rise * (lt + kt * w)); lid.lineTo(w, rise * (lb - kb * w)); lid.lineTo(-w, rise * (lb + kb * w)); lid.close()
    c.clipPath(lid)
    drawRoundRect(Color.White, Offset(-x, -y), Size(2f * x, 2f * y), CornerRadius(min(x, y)), alpha = alpha)
    c.restore()
}

/** The sprouts, behind the head and rooted inside it (sprouts.ts:239). */
private fun DrawScope.sprouts(r: SpiritRig, g: SpiritPaints) {
    val fig = r.fig; val p = r.pose; val sp = r.sprouts; val rgb = r.rgb
    val half = (fig.box1 - fig.box0) / 2f; val inset = SPROUT_INSET * half; val ox = SPROUT_OVAL * fig.hw; val oy = half - inset; val om = p.cy + (fig.box0 + fig.box1) / 2f
    for (i in 0 until 13) {
        val len = sp.length[i]; if (len < inset * .4f) continue
        val place = sp.place[i]; val speed = sp.speed[i]
        val rx = p.cx + sin(place) * ox; val ry = om - cos(place) * oy
        val way = place + sp.aim[i] - cl(.13f * speed, -1.1f, 1.1f) + r.slideX * .5f // tips trail a moving root
        val tx = rx + sin(way) * len; val ty = ry - cos(way) * len; val there = min(1f, len / inset)
        val rw = max(.01f, sp.root[i] * there); val tw = (sp.tip[i] + 2.4f * min(1f, abs(speed) / 4f)) * there
        val nx = cos(way); val ny = sin(way)
        val u = cl((1f - cos(place)) / 2f * 5f, 0f, 4.999f); val i0 = floor(u).toInt(); val k = u - i0
        val s = g.sprout; s.rewind()
        s.moveTo(rx - nx * rw, ry - ny * rw); s.lineTo(tx - nx * tw, ty - ny * tw)
        if (tw > .4f) s.arcTo(Rect(tx - tw, ty - tw, tx + tw, ty + tw), way * DEG, -180f, false)
        s.lineTo(tx + nx * tw, ty + ny * tw); s.lineTo(rx + nx * rw, ry + ny * rw); s.close()
        // the head's ramp at the root's height, a little lighter
        val a = 3 * i0; val b = 3 * (i0 + 1)
        val cr = mixf(mixf(rgb[a], rgb[b], k), 255f, .22f); val cg = mixf(mixf(rgb[a + 1], rgb[b + 1], k), 255f, .22f); val cb = mixf(mixf(rgb[a + 2], rgb[b + 2], k), 255f, .22f)
        drawPath(s, Color(cr / 255f, cg / 255f, cb / 255f))
    }
}

/**
 * The whole figure for this frame of [r]. [surface]: 0 smooth, 1 CRT lines, 2 dots. The canvas is 120 wide by 150 tall;
 * the bottom of the body sits at y 140 and the figure is drawn at .88 scale about it, which leaves room for sprouts and a lifted head.
 */
internal fun DrawScope.spirit(r: SpiritRig, surface: Int, g: SpiritPaints) {
    val c = drawContext.canvas; val p = r.pose; val f = r.drawn; val fig = r.fig; val rgb = r.rgb; val t = r.t
    c.save()
    if (surface == 1 && (t + fig.kind * 1.7f) % 5.3f < .1f) c.translate(sin(t * 90f) * 1.3f, 0f) // a rare glitch, part of the CRT look
    val zs = .88f * p.zoom
    c.save(); c.translate(60f, 140f); c.scale(zs, zs); c.translate(-60f, -140f)

    // body: shoulders drop with sag and narrow or widen; the base stays put
    c.save()
    val sh = f[K.shoulders]; val sy = p.sc * p.breathe
    c.translate(p.bodyDX, 140f); c.translate(60f, 0f); c.scale(sh, sy); c.translate(-60f, -140f)
    val body = BodyPaths[fig.kind]
    drawPath(body, Brush.verticalGradient(0f to col(rgb, 18), .42f to col(rgb, 21), .78f to col(rgb, 24, .9f), 1f to col(rgb, 24, 0f), startY = 70f, endY = 140f))
    drawPath(body, Brush.radialGradient(listOf(col(rgb, 3, .3f), col(rgb, 3, 0f)), Offset(80f, 96f), 30f))
    flow(c, body, r, 9, 15, 60f, 98f, 26f, 8f, 24f)
    if (surface == 1) {
        c.save(); c.clipPath(body)
        c.translate(60f, 140f); c.scale(1f / sh, 1f / sy); c.translate(-60f, 0f); c.translate(-p.bodyDX, -140f); undoZoom(c, zs)
        crtLines(c, g, t); c.restore()
    } else if (surface == 2) {
        c.save(); c.clipPath(body); r.collectDots(false, g.dots); paintDots(g); c.restore()
    }
    c.restore()

    // head: reach and lift, roll about the chin, squash and stretch about the chin
    c.save()
    val cx = p.cx; val cy = p.cy; val py = cy + 28f
    c.translate(cx, py); c.rotate(p.roll * DEG); c.scale(p.hsx, p.hsy); c.translate(-cx, -py)
    val glowR = min(36f, 32f + 2.5f * r.A.quick + 2.5f * cl(f[K.fur] - .5f, 0f, 1.3f)) // capped so it never reaches the canvas edge
    drawCircle(Brush.radialGradient(listOf(col(rgb, 6, cl(.18f + .14f * f[K.glow], 0f, .5f)), col(rgb, 6, 0f)), Offset(cx, cy), glowR), glowR, Offset(cx, cy))
    sprouts(r, g)
    val head = g.head; head.rewind(); head.addPath(HeadPaths[fig.kind], Offset(cx - 60f, cy - 50f))
    val slide = .1f * (fig.box1 - fig.box0) * sin(r.flowedY * 3f) // the colour bands slide a little
    drawPath(head, Brush.verticalGradient(List(6) { col(rgb, it * 3) }, startY = cy + fig.box0 + slide, endY = cy + fig.box1 + slide))
    drawPath(head, white(.22f, Offset(cx - 10f, cy - 14f), 52f)) // lit from the upper left
    drawCircle(white(.5f, Offset(cx - 11f, cy - 17f), 9f), 9f, Offset(cx - 11f, cy - 17f))
    flow(c, head, r, 6, 12, cx, cy + 2f, 18f, 16f, 26f)
    val la = if (r.mode == AssistantMode.LISTENING) 1f else .95f
    eye(c, g, p.exL, p.ey, fig.eRx, fig.eRy, -1f, f, r.mind.open, fig.eSwing, la)
    eye(c, g, p.exR, p.ey, fig.eRx, fig.eRy, 1f, f, r.mind.open, fig.eSwing, la)
    if (surface == 1) {
        c.save(); c.clipPath(head)
        c.translate(cx, py); c.scale(1f / p.hsx, 1f / p.hsy); c.rotate(-p.roll * DEG); c.translate(-cx, -py); undoZoom(c, zs)
        crtLines(c, g, t); c.restore()
    } else if (surface == 2) {
        c.save(); c.clipPath(head); r.collectDots(true, g.dots); paintDots(g); c.restore()
    }
    c.restore()
    c.restore()

    // thinking dots orbit
    if (r.mode == AssistantMode.THINKING) for (i in 0..2) {
        val a = t * 2.4f + i * 2.1f
        drawCircle(col(rgb, 0, .5f + .5f * sin(a)), 2.4f, Offset(60f + cos(a) * 40f, 46f + sin(a) * 14f))
    }
    c.restore()
}
