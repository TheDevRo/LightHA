package home.kiosk

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** One command of SVG path data as written: [cmd] is the letter (lower case = relative), [args] its numbers. */
class PathCmd(val cmd: Char, val args: DoubleArray)

/** Result of [parsePathData]: [commands] are in the order written, with implicit repeats expanded. */
class PathParse(val ok: Boolean, val error: String?, val commands: List<PathCmd>)

/** A command in absolute coordinates, as drawn: 'M' x y, 'L' x y, 'Q' x1 y1 x y, 'C' x1 y1 x2 y2 x y, 'Z'. Arcs are already cubics. */
class PathOp(val kind: Char, val v: DoubleArray)

class PathBounds(val minX: Double, val maxX: Double, val minY: Double, val maxY: Double)

private val PATH_ARGS = mapOf('M' to 2, 'L' to 2, 'H' to 1, 'V' to 1, 'C' to 6, 'Q' to 4, 'A' to 7, 'Z' to 0)
private val PATH_TOKEN = java.util.regex.Pattern.compile("[\\s,]*(?:([A-Za-z])|([-+]?(?:\\d+\\.?\\d*|\\.\\d+)(?:[eE][-+]?\\d+)?))")

private class PathTok(val cmd: Char?, val num: Double)

/**
 * Checks SVG path data against the supported subset (M L H V C Q A Z, absolute and relative), exactly like the SDK's
 * parsePathSubset. Extra number groups after a command repeat it (after a moveto they are linetos).
 */
fun parsePathData(d: String): PathParse {
    fun fail(error: String) = PathParse(false, error, emptyList())
    if (d.trim().isEmpty()) return fail("path data must be a non-empty string")

    val toks = ArrayList<PathTok>()
    val m = PATH_TOKEN.matcher(d)
    var pos = 0
    while (pos < d.length) {
        m.region(pos, d.length)
        if (!m.lookingAt()) break
        pos = m.end()
        val letter = m.group(1)
        if (letter != null) {
            val c = letter[0]
            if (!PATH_ARGS.containsKey(c.uppercaseChar())) return fail("unsupported path command '$c'")
            toks.add(PathTok(c, 0.0))
        } else {
            toks.add(PathTok(null, m.group(2)!!.toDouble()))
        }
    }
    val tail = d.substring(pos)
    if (!tail.all { it == ',' || it.isWhitespace() }) {
        val bad = tail.trim().firstOrNull() ?: ' '
        return fail("unexpected character '$bad' in path data")
    }
    val first = toks.firstOrNull()?.cmd
    if (first == null || first.uppercaseChar() != 'M') return fail("path data must start with 'M'")

    val commands = ArrayList<PathCmd>()
    var i = 0
    while (i < toks.size) {
        val tc = toks[i].cmd ?: return fail("number without a path command")
        i++
        val upper = tc.uppercaseChar()
        val count = PATH_ARGS[upper] ?: 0
        if (count == 0) {
            commands.add(PathCmd(tc, DoubleArray(0)))
            continue
        }
        var cmd = tc
        var groups = 0
        while (i < toks.size && toks[i].cmd == null) {
            val args = DoubleArray(count)
            for (j in 0 until count) {
                if (i >= toks.size || toks[i].cmd != null) return fail("'$cmd' needs $count numbers per group")
                args[j] = toks[i].num
                i++
            }
            if (upper == 'A' && !((args[3] == 0.0 || args[3] == 1.0) && (args[4] == 0.0 || args[4] == 1.0))) return fail("arc flags must be 0 or 1")
            if (!args.all { it.isFinite() }) return fail("path numbers must be finite")
            commands.add(PathCmd(cmd, args))
            groups++
            if (upper == 'M') cmd = if (tc == 'M') 'L' else 'l'
        }
        if (groups == 0) return fail("'$tc' needs $count numbers")
    }
    return PathParse(true, null, commands)
}

/** Bounding box of a list of x,y points, or null when empty. */
fun boundsOfPoints(pts: List<DoubleArray>): PathBounds? {
    if (pts.isEmpty()) return null
    var minX = pts[0][0]; var maxX = minX; var minY = pts[0][1]; var maxY = minY
    for (p in pts) {
        if (p[0] < minX) minX = p[0]
        if (p[0] > maxX) maxX = p[0]
        if (p[1] < minY) minY = p[1]
        if (p[1] > maxY) maxY = p[1]
    }
    return PathBounds(minX, maxX, minY, maxY)
}

/** Bounding box of a path's end and control points (close enough for a pivot), as the SDK's pathBounds. */
fun pathBounds(d: String): PathBounds? {
    val parsed = parsePathData(d)
    if (!parsed.ok) return null
    var cx = 0.0; var cy = 0.0; var sx = 0.0; var sy = 0.0
    val pts = ArrayList<DoubleArray>()
    for (c in parsed.commands) {
        val rel = c.cmd.isLowerCase()
        val ox = if (rel) cx else 0.0
        val oy = if (rel) cy else 0.0
        val a = c.args
        when (c.cmd.uppercaseChar()) {
            'M' -> { cx = ox + a[0]; cy = oy + a[1]; sx = cx; sy = cy; pts.add(doubleArrayOf(cx, cy)) }
            'L' -> { cx = ox + a[0]; cy = oy + a[1]; pts.add(doubleArrayOf(cx, cy)) }
            'H' -> { cx = ox + a[0]; pts.add(doubleArrayOf(cx, cy)) }
            'V' -> { cy = oy + a[0]; pts.add(doubleArrayOf(cx, cy)) }
            'C' -> {
                pts.add(doubleArrayOf(ox + a[0], oy + a[1])); pts.add(doubleArrayOf(ox + a[2], oy + a[3]))
                cx = ox + a[4]; cy = oy + a[5]; pts.add(doubleArrayOf(cx, cy))
            }
            'Q' -> { pts.add(doubleArrayOf(ox + a[0], oy + a[1])); cx = ox + a[2]; cy = oy + a[3]; pts.add(doubleArrayOf(cx, cy)) }
            'A' -> { cx = ox + a[5]; cy = oy + a[6]; pts.add(doubleArrayOf(cx, cy)) }
            else -> { cx = sx; cy = sy }
        }
    }
    return boundsOfPoints(pts)
}

/** Parsed path data as absolute drawing operations (relative forms resolved, arcs turned into cubics). Empty when [d] is not valid. */
fun pathOps(d: String): List<PathOp> {
    val parsed = parsePathData(d)
    return if (parsed.ok) pathOps(parsed.commands) else emptyList()
}

fun pathOps(commands: List<PathCmd>): List<PathOp> {
    val out = ArrayList<PathOp>()
    var cx = 0.0; var cy = 0.0; var sx = 0.0; var sy = 0.0
    for (c in commands) {
        val rel = c.cmd.isLowerCase()
        val ox = if (rel) cx else 0.0
        val oy = if (rel) cy else 0.0
        val a = c.args
        when (c.cmd.uppercaseChar()) {
            'M' -> { cx = ox + a[0]; cy = oy + a[1]; sx = cx; sy = cy; out.add(PathOp('M', doubleArrayOf(cx, cy))) }
            'L' -> { cx = ox + a[0]; cy = oy + a[1]; out.add(PathOp('L', doubleArrayOf(cx, cy))) }
            'H' -> { cx = ox + a[0]; out.add(PathOp('L', doubleArrayOf(cx, cy))) }
            'V' -> { cy = oy + a[0]; out.add(PathOp('L', doubleArrayOf(cx, cy))) }
            'C' -> {
                out.add(PathOp('C', doubleArrayOf(ox + a[0], oy + a[1], ox + a[2], oy + a[3], ox + a[4], oy + a[5])))
                cx = ox + a[4]; cy = oy + a[5]
            }
            'Q' -> {
                out.add(PathOp('Q', doubleArrayOf(ox + a[0], oy + a[1], ox + a[2], oy + a[3])))
                cx = ox + a[2]; cy = oy + a[3]
            }
            'A' -> {
                val ex = ox + a[5]; val ey = oy + a[6]
                if (a[0] == 0.0 || a[1] == 0.0) out.add(PathOp('L', doubleArrayOf(ex, ey)))
                else for (seg in arcToCubics(cx, cy, a[0], a[1], a[2], a[3] != 0.0, a[4] != 0.0, ex, ey)) out.add(PathOp('C', seg))
                cx = ex; cy = ey
            }
            else -> { out.add(PathOp('Z', DoubleArray(0))); cx = sx; cy = sy }
        }
    }
    return out
}

/**
 * An SVG elliptical arc from (x1,y1) to (x2,y2) as cubic Béziers of at most a quarter turn each (SVG implementation
 * notes F.6.5). Each result is x1 y1 x2 y2 x y (two control points and the end). Same end points give no curve.
 */
fun arcToCubics(x1: Double, y1: Double, rxIn: Double, ryIn: Double, rotDeg: Double, large: Boolean, sweep: Boolean, x2: Double, y2: Double): List<DoubleArray> {
    if (x1 == x2 && y1 == y2) return emptyList()
    var rx = abs(rxIn); var ry = abs(ryIn)
    if (rx == 0.0 || ry == 0.0) return listOf(doubleArrayOf(x1, y1, x2, y2, x2, y2))
    val phi = Math.toRadians(rotDeg % 360.0)
    val cosPhi = cos(phi); val sinPhi = sin(phi)
    val dx2 = (x1 - x2) / 2; val dy2 = (y1 - y2) / 2
    val x1p = cosPhi * dx2 + sinPhi * dy2
    val y1p = -sinPhi * dx2 + cosPhi * dy2
    val lambda = x1p * x1p / (rx * rx) + y1p * y1p / (ry * ry)
    if (lambda > 1) { val s = sqrt(lambda); rx *= s; ry *= s }
    val rx2 = rx * rx; val ry2 = ry * ry
    val num = rx2 * ry2 - rx2 * y1p * y1p - ry2 * x1p * x1p
    val den = rx2 * y1p * y1p + ry2 * x1p * x1p
    var co = if (den == 0.0) 0.0 else sqrt(max(0.0, num / den))
    if (large == sweep) co = -co
    val cxp = co * rx * y1p / ry
    val cyp = -co * ry * x1p / rx
    val cx = cosPhi * cxp - sinPhi * cyp + (x1 + x2) / 2
    val cy = sinPhi * cxp + cosPhi * cyp + (y1 + y2) / 2
    val theta1 = atan2((y1p - cyp) / ry, (x1p - cxp) / rx)
    var dTheta = atan2((-y1p - cyp) / ry, (-x1p - cxp) / rx) - theta1
    if (sweep && dTheta < 0) dTheta += 2 * PI
    if (!sweep && dTheta > 0) dTheta -= 2 * PI
    val n = max(1, ceil(abs(dTheta) / (PI / 2) - 1e-9).toInt())
    val delta = dTheta / n
    val t = 4.0 / 3.0 * tan(delta / 4)
    val out = ArrayList<DoubleArray>()
    var a = theta1
    for (k in 0 until n) {
        val b = a + delta
        val cosA = cos(a); val sinA = sin(a); val cosB = cos(b); val sinB = sin(b)
        val e1x = cosA - t * sinA; val e1y = sinA + t * cosA
        val e2x = cosB + t * sinB; val e2y = sinB - t * cosB
        fun px(x: Double, y: Double) = cosPhi * rx * x - sinPhi * ry * y + cx
        fun py(x: Double, y: Double) = sinPhi * rx * x + cosPhi * ry * y + cy
        val endX = if (k == n - 1) x2 else px(cosB, sinB)
        val endY = if (k == n - 1) y2 else py(cosB, sinB)
        out.add(doubleArrayOf(px(e1x, e1y), py(e1x, e1y), px(e2x, e2y), py(e2x, e2y), endX, endY))
        a = b
    }
    return out
}
