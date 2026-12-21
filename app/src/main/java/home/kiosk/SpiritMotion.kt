package home.kiosk

import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh
import kotlin.random.Random

// The Spirit's motion and geometry, in plain Kotlin so JVM tests can run it. A port of the approved mockup, which ports
// visi (MIT): file names in comments (accents.ts, feelings.ts, ...) point at the visi source each part comes from.

/** How the Spirit feels; pleasure / arousal / dominance place it in visi's feeling space (pad.ts). */
enum class Feeling(val pleasure: Float, val arousal: Float, val dominance: Float) {
    NEUTRAL(0f, 0f, 0f), CALM(.7f, -1f, .4f), WARM(.5f, 0f, .25f), CURIOUS(1f, 1f, -1f), UNSURE(-.25f, .25f, -.5f),
    DELIGHTED(1f, 1f, 1f), STARTLED(-1f, 1f, -1f), ANGRY(-1f, 1f, 1f), DEFLATED(-1f, -1f, -1f), DOCILE(1f, -1f, -1f),
    DISDAINFUL(-1f, -1f, 1f),
}

private const val SPIRIT_EASE = 0.6f

/** Which feeling and head accent the current mode calls for, with timed follow-ups (a happy beat after a reply, deflated after an error). */
class SpiritMood {
    private var target = Feeling.CALM
    private var start = -10f
    private var then: Feeling? = null
    private var thenAt = 0f
    private var accent: String? = null

    private fun go(f: Feeling, at: Float, next: Feeling? = null, nextAt: Float = 0f) { target = f; start = at; then = next; thenAt = nextAt }

    private fun step(t: Float) { val n = then; if (n != null && t >= thenAt) go(n, thenAt) }

    fun onMode(prev: AssistantMode, next: AssistantMode, t: Float) {
        if (prev == next) return
        step(t)
        when (next) {
            AssistantMode.LISTENING -> { go(Feeling.CURIOUS, t); accent = "glance" }
            AssistantMode.THINKING -> go(Feeling.NEUTRAL, t)
            AssistantMode.SPEAKING -> { go(Feeling.WARM, t); accent = "up-nod" }
            AssistantMode.ERROR -> { go(Feeling.STARTLED, t, Feeling.DEFLATED, t + 0.6f); accent = "shake" }
            AssistantMode.IDLE ->
                if (prev == AssistantMode.ERROR) go(Feeling.DEFLATED, t, Feeling.CALM, t + 3f)
                else { go(Feeling.DELIGHTED, t, Feeling.CALM, t + 1.5f); accent = "tilt" }
        }
    }

    /** The accent the last mode change asked for, once. */
    fun takeAccent(): String? { val a = accent; accent = null; return a }

    fun feeling(t: Float): Feeling { step(t); return target }

    /** True while easing or holding a timed feeling, so the frame clock stays at full rate even in IDLE. */
    fun busy(t: Float): Boolean { step(t); return then != null || t - start < SPIRIT_EASE }
}

// ===== small helpers =====
private const val PI2 = 6.2831855f
private const val PIF = 3.1415927f
private const val UNIT = 200f // canvas units per visi figure unit
private const val AMP = 1.25f // lifts head/body/gaze moves a little so they read on a small canvas
private const val TURN = 0.6632251f // 38 degrees, figure.ts TURN_RANGE

private fun cl(v: Float, a: Float, b: Float) = min(b, max(a, v))
private fun smooth(a: Float, b: Float, v: Float): Float { val t = cl((v - a) / (b - a), 0f, 1f); return t * t * (3f - 2f * t) }
private fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t
private fun fract(v: Float) = v - floor(v)
private fun approach(from: Float, to: Float, dt: Float, rate: Float) = to + (from - to) * exp(-dt * rate)
private fun held(v: Float, free: Float, most: Float): Float { val s = abs(v); return if (s <= free) v else sign(v) * (free + (most - free) * tanh((s - free) / (most - free))) }
private fun wrapped(a: Float) = a - PI2 * floor(a / PI2 + .5f)
private fun hash(a: Float, b: Float): Float { val x = sin(a.toDouble() * 127.1 + b.toDouble() * 311.7) * 43758.5453; return (x - floor(x)).toFloat() } // sprouts.ts:57
private fun fr(v: Double) = v - floor(v)
private fun hash2(x: Double, y: Double): Float { // ball-glsl.ts: same idea
    var a = fr(x * .1031); var b = fr(y * .1031); var c = fr(x * .1031)
    val d = a * (b + 33.33) + b * (c + 33.33) + c * (a + 33.33); a += d; b += d; c += d
    return fr((a + b) * c).toFloat()
}

/** One spring step of [v]/[s] at [i], implicit like visi's (accents.ts:853: damping taken at the end of the step, or a fast spring shakes). */
private fun spring(v: FloatArray, s: FloatArray, i: Int, to: Float, w: Float, d: Float, dt: Float, n: Int) {
    val h = dt / n; var sp = s[i]; var x = v[i]
    for (k in 0 until n) { sp = (sp + w * w * (to - x) * h) / (1f + 2f * d * w * h); x += sp * h }
    v[i] = x; s[i] = sp
}

private fun substeps(dt: Float) = max(1, ceil(dt * 120f).toInt())

// ===== the feeling table (feelings.ts:133-484) =====
/** Index of each number a feeling carries; same names as visi. */
object K {
    const val eyeWide = 0; const val eyeTall = 1; const val eyeTilt = 2; const val eyeSize = 3; const val uneven = 4
    const val lidTop = 5; const val lidUneven = 6; const val lidTopLean = 7; const val lidBottom = 8; const val lidBottomLean = 9
    const val glow = 10; const val gazeX = 11; const val gazeY = 12
    const val headWide = 13; const val headTall = 14; const val shoulders = 15; const val chin = 16; const val sag = 17
    const val lift = 18; const val nod = 19; const val roll = 20; const val lean = 21
    const val sprout = 22; const val sproutAt = 23; const val sproutSpread = 24; const val sproutTall = 25; const val sproutFat = 26
    const val sproutBud = 27; const val sproutBeat = 28; const val sproutDroop = 29; const val sproutCount = 30; const val sproutUp = 31
    const val sproutJolt = 32
    const val fur = 33; const val furPace = 34; const val furLength = 35; const val furUp = 36; const val furRag = 37
    const val furFine = 38; const val furOften = 39; const val flowX = 40; const val flowY = 41; const val swirl = 42
    const val flowPace = 43; const val hue = 44; const val hueTake = 45; const val bounce = 46; const val dart = 47
    const val tremble = 48; const val pop = 49
    const val N = 50
}

val SPIRIT_FIELDS = arrayOf(
    "eyeWide", "eyeTall", "eyeTilt", "eyeSize", "uneven", "lidTop", "lidUneven", "lidTopLean", "lidBottom", "lidBottomLean", "glow", "gazeX", "gazeY",
    "headWide", "headTall", "shoulders", "chin", "sag", "lift", "nod", "roll", "lean",
    "sprout", "sproutAt", "sproutSpread", "sproutTall", "sproutFat", "sproutBud", "sproutBeat", "sproutDroop", "sproutCount", "sproutUp", "sproutJolt",
    "fur", "furPace", "furLength", "furUp", "furRag", "furFine", "furOften", "flowX", "flowY", "swirl", "flowPace", "hue", "hueTake", "bounce", "dart", "tremble", "pop",
)

private fun setAll(a: FloatArray, spec: String) {
    for (kv in spec.split(' ')) {
        if (kv.isEmpty()) continue
        val (k, v) = kv.split(':')
        val i = SPIRIT_FIELDS.indexOf(k); require(i >= 0) { "unknown field $k" }
        a[i] = v.toFloat()
    }
}

/** A feeling: [v] its numbers, [col] six head colours crown to chin then chest, shoulders, base (0..1 rgb). */
class Feel(val v: FloatArray, val col: FloatArray)

private val REST = FloatArray(K.N).also {
    setAll(it, "eyeWide:1 eyeTall:1 eyeSize:1 lidTop:2 lidBottom:2 glow:1 headWide:1 headTall:1 shoulders:1 sproutSpread:.3 sproutTall:.08 sproutFat:.02 " +
        "sproutBeat:4 sproutCount:7 fur:.5 furPace:.6 furLength:.6 furRag:1 furFine:1 furOften:.8 flowX:.5 flowY:.5 swirl:.2 flowPace:1 hueTake:1")
}

private fun feel(ramp: String, body: String, o: String): Feel {
    val col = (ramp + "," + body).split(',').map { it.toFloat() }.toFloatArray()
    require(col.size == 27) { "feeling needs 27 colour numbers" }
    return Feel(REST.copyOf().also { setAll(it, o) }, col)
}

// In Feeling's order.
private val FEELS = arrayOf(
    feel(".72,.64,.46,.76,.68,.5,.8,.73,.54,.84,.78,.59,.88,.83,.65,.92,.88,.72", ".9,.85,.66,.82,.75,.56,.74,.66,.5",
        "eyeWide:1.19 eyeSize:1.05 fur:.5 furPace:.7 furRag:.8 furOften:.6 furLength:.6 flowX:.4 flowY:.4 swirl:.15 hueTake:1.4"),
    feel(".2,.3,.78,.22,.42,.9,.26,.55,.96,.36,.68,.98,.5,.8,.99,.68,.9,1", ".55,.8,.98,.36,.56,.94,.34,.4,.86", ""),
    feel(".74,.6,.8,.74,.4,.62,.94,.36,.5,.96,.4,.4,.97,.55,.22,1,.9,.12", ".97,.5,.13,.64,.55,.84,.5,.82,.86",
        "eyeWide:1.18 eyeTilt:-19 eyeSize:1.12 lidBottom:.3 lidBottomLean:.2 headWide:1.05 headTall:.98 chin:.25 shoulders:1.02 sag:.012 nod:.04 roll:.06 lean:.02 pop:-.5 " +
            "fur:.4 furPace:.4 furRag:.6 furFine:1.1 furOften:.5 furLength:.9 flowX:.2 flowY:.7 swirl:.3"),
    feel(".72,.55,.96,.55,.55,.98,.4,.7,.98,.34,.86,.9,.46,.92,.7,.76,.96,.45", ".6,.94,.58,.4,.78,.94,.62,.56,.96",
        "eyeWide:1.02 eyeTall:1 eyeTilt:-13 eyeSize:.95 uneven:-.12 lidUneven:1.05 gazeX:.2 gazeY:.35 headTall:1.04 shoulders:.97 sag:-.008 lift:.01 nod:.03 roll:.24 lean:.04 pop:.5 " +
            "fur:.9 furPace:1.1 furFine:.9 furOften:.7 furLength:.35 flowX:1.6 flowY:.3 swirl:.3"),
    feel(".74,.73,.8,.69,.66,.82,.66,.7,.78,.68,.77,.71,.74,.81,.64,.82,.83,.6", ".76,.8,.64,.68,.7,.8,.64,.66,.84",
        "eyeTall:.96 eyeTilt:-21 uneven:.12 lidTop:.7 lidTopLean:-.3 headWide:.98 headTall:.98 chin:.1 shoulders:.94 sag:.02 lift:-.01 nod:.03 roll:-.09 lean:-.02 dart:1 pop:-.3 " +
            "fur:.8 furPace:.9 furRag:3 furFine:.9 furOften:.9 furLength:.22 flowX:-.6 flowY:.2 swirl:.9"),
    feel("1,.56,.76,1,.45,.6,1,.5,.4,1,.66,.25,1,.83,.2,1,.95,.36", "1,.86,.26,1,.58,.36,1,.48,.66",
        "eyeWide:1.25 eyeTall:1.1 eyeTilt:-25 eyeSize:1.28 lidBottom:.05 lidBottomLean:.3 headWide:1.1 headTall:1.02 chin:.4 shoulders:1.04 sag:-.03 lift:.02 nod:-.04 lean:.05 bounce:1 pop:1 " +
            "fur:1.2 furPace:1.4 furRag:1.2 furFine:1.1 furOften:1 furLength:.7 furUp:1 flowX:.8 flowY:1.4 swirl:1.2"),
    feel(".96,.98,1,.8,.93,1,.7,.9,.98,.8,.95,.86,.95,.97,.7,1,.95,.56", ".96,.96,.7,.76,.92,.96,.86,.9,1",
        "eyeWide:1.08 eyeTall:1.24 eyeTilt:-25 eyeSize:1.5 headWide:.93 headTall:1.15 shoulders:.9 sag:-.05 lift:.03 nod:-.06 lean:-.03 " +
            "sprout:1 sproutSpread:.2 sproutTall:.07 sproutFat:.024 sproutBeat:26 pop:1.6 sproutJolt:1 " +
            "fur:1.7 furPace:2.6 furRag:2.6 furFine:.8 furOften:1 furLength:.3 furUp:1 flowX:0 flowY:3 swirl:.2"),
    feel("1,.8,.26,1,.5,.15,.98,.28,.12,.9,.14,.14,.79,.08,.2,.62,.05,.22", ".8,.1,.16,.93,.24,.12,.6,.06,.24",
        "eyeWide:1.15 eyeTall:1.05 eyeTilt:-25 eyeSize:1.3 lidTop:.42 lidTopLean:.42 lidBottom:2 headWide:1.14 headTall:.94 chin:.55 shoulders:1.06 sag:-.045 lift:-.02 nod:.1 lean:.05 tremble:.5 pop:-1 " +
            "sprout:1 sproutSpread:.8 sproutTall:.03 sproutFat:.009 sproutCount:13 sproutBud:0 sproutBeat:9 sproutUp:1 " +
            "fur:1.8 furPace:2.2 furRag:1.6 furFine:1.5 furOften:1 furLength:.5 furUp:1 flowX:0 flowY:2.4 swirl:.15 hueTake:.38"),
    feel(".5,.56,.7,.46,.52,.68,.42,.5,.66,.42,.52,.62,.46,.56,.6,.52,.6,.6", ".5,.58,.6,.44,.5,.64,.4,.44,.6",
        "eyeWide:1.1 eyeTall:.8 eyeTilt:5 eyeSize:.95 lidTop:.3 lidTopLean:-.4 gazeY:-.9 headWide:.97 headTall:.94 chin:.5 shoulders:.88 sag:.06 lift:-.045 nod:.2 roll:.1 lean:-.04 " +
            "sproutCount:3 sprout:1 sproutAt:3.1416 sproutSpread:.34 sproutTall:.008 sproutFat:.012 sproutBud:.016 sproutBeat:1.3 pop:-.8 " +
            "fur:.25 furPace:.3 furRag:.5 furFine:1.3 furOften:.1 furLength:.8 furUp:-1 flowX:0 flowY:-.5 swirl:0"),
    feel(".3,.68,.52,.36,.74,.54,.45,.8,.56,.56,.86,.6,.68,.9,.66,.8,.95,.74", ".72,.92,.68,.44,.78,.58,.34,.66,.56",
        "eyeTall:.84 eyeSize:.85 gazeY:.45 headWide:.99 headTall:.98 chin:.2 shoulders:.95 sag:.018 lift:-.012 nod:.12 lean:-.03 pop:-.3 " +
            "fur:.35 furPace:.35 furRag:.4 furFine:1.1 furOften:.4 furLength:1.1 flowX:.15 flowY:.3 swirl:.1"),
    feel(".36,.22,.58,.44,.23,.6,.53,.25,.62,.62,.3,.64,.7,.4,.7,.78,.54,.8", ".72,.46,.74,.5,.26,.62,.36,.22,.52",
        "eyeWide:1.2 eyeTilt:-15 eyeSize:1.05 lidTop:.15 gazeY:-.3 headTall:1.02 chin:.1 shoulders:1.03 lift:.012 nod:-.1 lean:-.02 pop:.3 " +
            "fur:.6 furPace:.35 furRag:.3 furFine:1.2 furOften:.2 furLength:.5 furUp:-1 flowX:0 flowY:-.25 swirl:.05"),
)

fun spiritFeel(f: Feeling) = FEELS[f.ordinal]

// ===== activities (activities.ts:36-63): idle, listening, thinking, speaking =====
private val ADDED = intArrayOf(K.eyeTilt, K.gazeX, K.gazeY, K.nod, K.roll, K.lean, K.lift, K.sag, K.swirl)
private val SCALED = intArrayOf(K.eyeWide, K.eyeTall, K.eyeSize, K.glow, K.shoulders)
private val WAVES = intArrayOf(K.fur, K.furPace, K.furRag, K.furFine, K.furLength)
private val ACT_KEYS = intArrayOf(K.hue, K.flowPace) + ADDED + SCALED + WAVES

private fun layer(o: String) = FloatArray(K.N).also { a -> for (k in SCALED + WAVES) a[k] = 1f; a[K.flowPace] = 1f; setAll(a, o) }

private val LAYERS = arrayOf(
    layer(""),
    layer("hue:40 flowPace:.4 eyeTilt:-15 nod:.07 lean:.07 lift:.01 sag:-.008 eyeWide:1.08 eyeTall:1.14 eyeSize:1.2 shoulders:.98 fur:1.35 furPace:.3"),
    layer("hue:-40 flowPace:1.5 eyeTilt:-11 gazeX:.9 gazeY:1.3 nod:-.1 roll:.1 swirl:.5 eyeSize:.96 shoulders:.98 fur:.8 furPace:1.6 furLength:.6"),
    layer("hue:-20 flowPace:2.5 nod:.02 lean:.03 lift:.006 eyeTall:1.05 eyeSize:1.1 glow:1.4 fur:1.05 furPace:1.1"),
)

private fun actOf(m: AssistantMode) = when (m) { AssistantMode.LISTENING -> 1; AssistantMode.THINKING -> 2; AssistantMode.SPEAKING -> 3; else -> 0 } // ERROR reads as idle

private fun names(vararg n: String) = BooleanArray(K.N).also { a -> n.forEach { a[SPIRIT_FIELDS.indexOf(it)] = true } }
private val LOOSE = names("headWide", "headTall", "shoulders", "chin", "sag", "lift", "nod", "roll", "lean", "eyeWide", "eyeTall", "eyeTilt", "eyeSize", "uneven", "lidTop", "lidTopLean", "lidBottom", "lidBottomLean")
private val EYESET = names("eyeWide", "eyeTall", "eyeTilt", "eyeSize", "uneven", "lidTop", "lidUneven", "lidTopLean", "lidBottom", "lidBottomLean", "gazeX", "gazeY")

/** Eased change (feelings.ts:510-589): eyes first, shapes overshoot a little, colours last. */
private fun easeNumbers(now: FloatArray, to: FloatArray, sp: FloatArray, keys: IntArray, dt: Float, over: Float) {
    val base = 4.74f / max(.05f, over); val n = substeps(dt)
    for (k in keys) {
        val t = to[k]; if (now[k] == t && sp[k] == 0f) continue
        val shape = LOOSE[k] && !EYESET[k]
        spring(now, sp, k, t, base * (if (EYESET[k]) 1.5f else if (shape) 1.15f else 1f), if (shape) .7f else 1f, dt, n)
    }
}

private val ALL_KEYS = IntArray(K.N) { it }

/** The feeling with the activity [a] laid over it into [out] (activities.ts layered()). */
private fun layered(f: FloatArray, a: FloatArray, out: FloatArray) {
    f.copyInto(out)
    out[K.hue] = f[K.hue] + a[K.hue] * f[K.hueTake]; out[K.flowPace] = f[K.flowPace] * a[K.flowPace]
    for (k in ADDED) out[k] = f[k] + a[k]
    for (k in SCALED) out[k] = f[k] * a[k]
    for (k in WAVES) out[k] = f[k] * a[k]
}

// ===== accents (accents.ts) =====
private const val FPS = 24f
private const val BACK = 2.6f
private const val SOFT = 2.2f
private const val AC_HZ = 4.5f
private const val AC_SETTLE = 2.2f
private const val AC_FASTEST = 20f
private const val AC_SIZE_HIGH = .8f
private const val AC_SIZE_SAD = .4f
private const val AC_FASTER_HIGH = 1f
private const val AC_SLOWER_LOW = .4f
private const val AC_SIZE_SPREAD = .12f
private const val AC_LENGTH_SPREAD = .1f
private const val AC_WIDE_SIZE = .2f
private const val AC_WIDE_TALL = .08f
private const val AC_WIDE_LIDS = .5f
private const val AC_SQUINT = .5f
private const val AC_SQUINT_TALL = .12f
private const val AC_SQUINT_SIZE = .06f
private const val AC_SQUINT_AHEAD = .06f
private const val AC_SQUINT_HOLD = 2f
private const val AC_SQUINT_HZ = 5f
private const val AC_SQUINT_DAMP = 1.25f
private const val AC_SQUINT_BACK = 3f
private const val AC_BLINK_AFTER = 6f
private const val AC_FLOW_PUSH = 3f
private const val AC_PUSH_HZ = 7f
private const val AC_PUSH_BACK = 1.8f
private const val AC_PUSH_FRAMES = 3f
private const val AC_STEP = 1f / 120f // visi steps at 1/240; the implicit step is stable at 1/120

private const val CHN = 13
private val CH_NAMES = arrayOf("nod", "lift", "roll", "turn", "gazeX", "gazeY", "wide", "squint", "sag", "lean", "sway", "pause", "push")
private const val C_NOD = 0
private const val C_TURN = 3
private const val C_WIDE = 6
private const val C_SQUINT = 7
private const val C_SWAY = 10
private const val C_PAUSE = 11
private const val C_PUSH = 12
private val C_SIDE = booleanArrayOf(false, false, true, true, true, false, false, false, false, false, true, false, false) // roll, turn, gazeX, sway flip with each firing
private val C_PART = intArrayOf(1, 1, 1, 1, 0, 0, 0, 0, 2, 2, 2, -1, -1) // whose lag a channel waits: 0 eyes, 1 head, 2 body
private val C_FULL = floatArrayOf(.065f, .01f, .05f, .3f, 1f, 1f, 1f, 1f, .014f, .012f, .012f, 1f, 1f)

/** An accent: [moves] per channel as [frame, to (share of full), hz, damping] with NaN for the default; [lag] is the frames eyes, head and body wait. */
class Accent(
    val name: String, val lag: FloatArray, val stroke: FloatArray?, val beat: Float, val weight: Float, val rest: Int,
    val moves: Array<Array<FloatArray>?>, val blink: Float, val turns: Boolean,
) { val sided = moves.indices.any { moves[it] != null && C_SIDE[it] } }

private fun moves(spec: String): Array<Array<FloatArray>?> {
    val out = arrayOfNulls<Array<FloatArray>>(CHN)
    for (part in spec.split(' ')) {
        if (part.isEmpty()) continue
        val (name, list) = part.split(':')
        val ch = CH_NAMES.indexOf(name); require(ch >= 0) { "unknown channel $name" }
        out[ch] = list.split('|').map { m ->
            val a = FloatArray(4) { Float.NaN }
            m.split(',').forEachIndexed { i, s -> a[i] = when (s) { "B" -> BACK; "S" -> SOFT; else -> s.toFloat() } }
            a
        }.toTypedArray()
    }
    return out
}

private fun ac(name: String, lag: FloatArray, stroke: FloatArray?, beat: Float, weight: Float, rest: Int, spec: String, blink: Float = 0f, turns: Boolean = false) =
    Accent(name, lag, stroke, beat, weight, rest, moves(spec), blink, turns)

private fun f3(a: Float, b: Float, c: Float) = floatArrayOf(a, b, c)
private fun f2(a: Float, b: Float) = floatArrayOf(a, b)
private val NONE = Float.NaN

// accents.ts:236-507. `weight` and `rest` are visi's pick weights and cooldowns (other accents that must fire first).
val SPIRIT_ACCENTS = arrayOf(
    ac("up-nod", f3(0f, 2f, 4f), f2(4f, -1f), 8.5f, 2f, 1, "gazeY:0,.5|11,0 nod:0,.35,3|4,-1|8.5,0,B lift:0,-.3,3|4,1|8.5,0,B roll:4,.35|8.5,0,B sag:4,-.4|8.5,0,S"),
    ac("hard-nod", f3(0f, 2f, 3f), f2(4f, 1f), 8f, 1.5f, 1, "gazeY:0,-.5|10,0 nod:0,-.15,3|4,1,3.4,.5|9,0,3 lift:0,.15,3|4,-.8,3.4,.5|9,0,3 sag:4,.5|9,0,S", blink = .5f),
    ac("soft-nod", f3(0f, 3f, 5f), f2(4f, 1f), 9.15f, 2f, 1, "gazeY:0,-.3,3|12,0,1.5 nod:0,-.1,2.5|4,.7,3.2|9.1,0,2.5 lift:0,.1,2.5|4,-.5,3.2|9.1,0,2.5 roll:4,.4,3.2|9.1,0,2.5 turn:4,.25,3.2|9.1,0,2.5 sag:4,.3,2|9.1,0,1.6", turns = true),
    ac("small-beat", f3(0f, 1.5f, 3f), f2(0f, 1f), 3f, 3f, 1, "nod:0,.4,5|3,0,3.6 lift:0,-.3,5|3,0,3.6 turn:0,.3,5|3,0,3.6"),
    ac("eye-lead", f3(0f, 3f, 5f), f2(0f, 1f), 4.5f, 1.5f, 1, "gazeY:0,-1|9,0,3 gazeX:0,.5|9,0,3 turn:0,.45|4.5,0,B nod:0,.7|4.5,0,B lift:0,-.5|4.5,0,B sag:0,.3|4.5,0,S"),
    ac("body-lift", f3(2f, 4f, 0f), f2(0f, -1f), 5f, 1.5f, 1, "sag:0,-1|9,0,S lean:0,1|9,0,S gazeY:0,.4|7,0 nod:0,-.6|5,0,S lift:0,.8|5,0,S"),
    ac("reverse", f3(1f, 3f, 0f), f2(5f, 0f), 8.5f, .7f, 3, "sway:0,-.5|5,1|24,0,1 gazeX:0,-.3|5,.6|14,0,2 roll:0,-.5|5,1|24,0,1 turn:0,-.4|5,.8|24,0,1", blink = .4f),
    ac("gap", f3(5f, 7f, 9f), f2(0f, -1f), 4f, 1f, 2, "pause:0,1,8|6,0,5 gazeY:0,.3|5,0 nod:0,-.35|4,0,S lift:0,.4|4,0,S sag:0,-.25|4,0,S"),
    ac("hold", f3(0f, 0f, 0f), null, NONE, .6f, 3, "pause:0,.85,3|20,0,1.5"),
    ac("take", f3(0f, 2f, 4f), f2(4f, -1f), 8f, .4f, 3, "gazeY:0,-.5|5,.4|10,0 wide:7,1,8|11,0,2.5 nod:0,.8|4,-1,8|8,0,2 lift:0,-.7|4,1.2,8|8,0,2 sag:0,.6|3,-.8,8|7,0,S", blink = .6f),
    ac("shake", f3(0f, 0f, 2f), f2(0f, 0f), 2.5f, .8f, 2, "turn:0,.7,6|2.5,-.7,6|5.5,.4,6|8.5,0,3 gazeX:0,-.25,6|2.5,.25,6|5.5,-.15,6|8.5,0,3 sway:0,-.2,4|2.5,.2,4|8.5,0,S"),
    ac("tilt", f3(0f, 1f, 3f), f2(0f, 0f), 6f, 1f, 2, "roll:0,1,3|14,0,1.6 lift:0,.3,3|14,0,1.6 gazeY:0,.2|12,0 sway:0,-.35,2.5|14,0,1.4"),
    ac("look-away", f3(0f, 3f, 6f), f2(0f, 0f), 6f, .8f, 3, "gazeX:0,1|16,0,3 gazeY:0,.6|16,0,3 turn:0,.8,2.6|16,0,2.2 nod:0,-.3,2.6|16,0,2.2 roll:0,.3,2.6|16,0,2"),
    ac("glance", f3(0f, 2f, 4f), f2(0f, 0f), 4.5f, 1f, 0, "gazeX:0,.8|9,0,3 turn:0,.7|10,0,2.4 nod:0,.25|4.5,0,B sway:0,.4,3|10,0,1.8"),
    ac("lean-in", f3(1f, 0f, 2f), f2(0f, 1f), 6f, .8f, 2, "wide:0,.25,4|15,0,1.6 lean:0,1,4|16,0,1.5 sag:0,-.3,4|16,0,1.5 nod:0,.35,4|16,0,1.6 lift:0,-.2,4|16,0,1.6"),
)

fun spiritAccentIndex(name: String) = SPIRIT_ACCENTS.indexOfFirst { it.name == name }

private val LISTENING_ACCENTS = intArrayOf(spiritAccentIndex("soft-nod"), spiritAccentIndex("tilt"), spiritAccentIndex("shake"), spiritAccentIndex("glance"))
private val ALL_ACCENTS = IntArray(SPIRIT_ACCENTS.size) { it }

// follow-through (accents.ts:133-160)
private const val FOLLOW_HZ = 2f
private const val FOLLOW_DAMP = .5f
private const val FOLLOW_COLOUR = .12f
private const val FOLLOW_FRONT = .08f

// voice (accents.ts:175-197): babble stands in for a measured loudness
private const val VOICE_HZ = 6f
private const val VOICE_HEAD_HZ = 2.2f
private const val VOICE_HEAD_DAMP = .6f
private const val VOICE_PHRASE_HZ = .9f
private const val VOICE_BREATH = .5f
private const val VOICE_PUSH = .7f
private const val VOICE_NOD = .012f
private const val VOICE_DROP = .0015f
private const val VOICE_RISE = .004f
private const val VOICE_SHOULDERS = .004f
private const val VOICE_LEAN = .006f
private const val VOICE_ROLL = .02f
private const val BABBLE_SYLLABLES = 4.6f
private val BABBLE_PHRASES = floatArrayOf(2.3f, 1.4f, 3.1f)
private val BABBLE_BREATHS = floatArrayOf(.6f, .55f, .8f)
private val BABBLE_TOTAL = BABBLE_PHRASES.sum() + BABBLE_BREATHS.sum()

private fun babble(clock: Float): Float {
    var into = clock % BABBLE_TOTAL; var turn = 0
    while (turn < BABBLE_PHRASES.size - 1 && into >= BABBLE_PHRASES[turn] + BABBLE_BREATHS[turn]) { into -= BABBLE_PHRASES[turn] + BABBLE_BREATHS[turn]; turn++ }
    if (into >= BABBLE_PHRASES[turn]) return 0f
    return (.75f + .25f * sin(1.7f * clock)) * (.4f + .6f * (.5f - .5f * cos(PI2 * BABBLE_SYLLABLES * into)))
}

/** accents.ts accentFeel(): how big and how fast accents are for a feeling. */
fun spiritAccentSize(pleasure: Float, arousal: Float): Float {
    val high = max(0f, arousal); val low = max(0f, -arousal)
    return 1f + AC_SIZE_HIGH * high + AC_SIZE_SAD * low * max(0f, -pleasure)
}

class SpiritAccents(private val rnd: Random) {
    val value = FloatArray(CHN)
    private val speed = FloatArray(CHN)
    private val to = FloatArray(CHN)
    private val hz = FloatArray(CHN) { AC_SETTLE }
    private val damp = FloatArray(CHN) { 1f }
    private val dueT = Array(CHN) { FloatArray(8) }
    private val dueTo = Array(CHN) { FloatArray(8) }
    private val dueHz = Array(CHN) { FloatArray(8) }
    private val dueD = Array(CHN) { FloatArray(8) }
    private val dueN = IntArray(CHN)
    private val duePos = IntArray(CHN)
    var since = 0f; private set
    private val way = IntArray(SPIRIT_ACCENTS.size) { -1 }
    private var side = -1
    val waits = IntArray(SPIRIT_ACCENTS.size)
    // the next ripple for the dots: from/at in seconds since the firing
    var rippling = false; private set
    var rFrom = 0f; private set
    var rAt = 0f; private set
    var rUp = 0f; private set
    var rAcross = 0f; private set
    var rSpeed = 1f; private set
    private var blinkAt = Float.NaN
    // voice followers [value, speed] x quick, head, phrase, tilt
    private val vf = FloatArray(8)
    private var vClock = 0f
    private var vQuiet = VOICE_BREATH
    private var vSide = -1f
    // follow-through
    var trailX = 0f; private set
    var trailY = 0f; private set
    private var trailVx = 0f
    private var trailVy = 0f
    var swell = 0f; private set
    private var swellV = 0f

    val quick get() = vf[0]
    val phrase get() = vf[4]

    fun endRipple() { rippling = false }

    /** True once every queued moment has been applied. */
    fun done() = (0 until CHN).all { duePos[it] >= dueN[it] }

    /** The pending moments and spring speeds are dropped, so everything eases back to rest (accents.ts calmAccents). */
    fun calm() {
        for (c in 0 until CHN) { dueN[c] = 0; duePos[c] = 0; to[c] = 0f; hz[c] = AC_SETTLE; damp[c] = 1f }
        rippling = false; blinkAt = Float.NaN
    }

    private fun queue(c: Int, t: Float, toV: Float, h: Float, d: Float) {
        val n = dueN[c]; if (n >= 8) return
        dueT[c][n] = t; dueTo[c][n] = toV; dueHz[c][n] = h; dueD[c][n] = d; dueN[c] = n + 1
    }

    fun pick(among: IntArray): Int {
        var free = among.filter { waits[it] == 0 }; if (free.isEmpty()) free = among.toList()
        var roll = rnd.nextFloat() * free.sumOf { SPIRIT_ACCENTS[it].weight.toDouble() }.toFloat()
        for (n in free) { roll -= SPIRIT_ACCENTS[n].weight; if (roll < 0f) return n }
        return free.last()
    }

    /** accents.ts fireAccent(), always playing the wind-up. */
    fun fire(idx: Int, pleasure: Float, arousal: Float) {
        val a = SPIRIT_ACCENTS[idx]
        fun vary(s: Float) = 1f + s * (2f * rnd.nextFloat() - 1f)
        val high = max(0f, arousal); val low = max(0f, -arousal)
        val speedK = (1f + AC_FASTER_HIGH * high) / (1f + AC_SLOWER_LOW * low)
        val size = spiritAccentSize(pleasure, arousal) * vary(AC_SIZE_SPREAD); val length = vary(AC_LENGTH_SPREAD) / speedK
        var sideNow = 1; if (a.sided) { side = -side; sideNow = side }
        var wayNow = 1; if (a.turns) { wayNow = -way[idx]; way[idx] = wayNow }
        since = 0f
        fun after(lag: Float, fr: Float) = lag / FPS + fr * length / FPS
        val st = a.stroke
        val beat = if (a.beat.isNaN()) Float.NaN else after(a.lag[1], a.beat)
        if (beat.isNaN() || st == null) rippling = false else {
            rippling = true; rFrom = after(a.lag[1], st[0]); rAt = beat; rUp = -st[1] * wayNow
            rAcross = if (st[1] == 0f) sideNow.toFloat() else 0f; rSpeed = 1f / length
        }
        blinkAt = if (!beat.isNaN() && a.blink > 0f && rnd.nextFloat() < a.blink) beat + AC_BLINK_AFTER * length / FPS else Float.NaN
        for (c in 0 until CHN) {
            dueN[c] = 0; duePos[c] = 0
            if (c == C_SQUINT) {
                var reach = 0f
                if (st != null) a.moves[C_NOD]?.firstOrNull { it[0] == st[0] }?.let { reach = abs(it[1]) }
                if (st == null || beat.isNaN() || st[1] == 0f || a.moves[C_WIDE] != null || reach == 0f) { queue(c, 0f, 0f, AC_SETTLE, 1f); continue }
                queue(c, max(0f, after(a.lag[1], st[0]) - AC_SQUINT_AHEAD), -st[1] * wayNow * reach * AC_SQUINT * size, AC_SQUINT_HZ / length, AC_SQUINT_DAMP)
                queue(c, after(a.lag[1], a.beat + AC_SQUINT_HOLD), 0f, AC_SQUINT_BACK / length, 1f); continue
            }
            if (c == C_PUSH) {
                if (beat.isNaN()) queue(c, 0f, 0f, AC_PUSH_BACK, 1f)
                else { queue(c, beat, size, AC_PUSH_HZ, 1f); queue(c, beat + AC_PUSH_FRAMES * length / FPS, 0f, AC_PUSH_BACK, 1f) }
                continue
            }
            val mm = a.moves[c]; if (mm == null) { queue(c, 0f, 0f, AC_SETTLE, 1f); continue }
            val lag = if (C_PART[c] < 0) 0f else a.lag[C_PART[c]]
            val scale = C_FULL[c] * (if (c == C_PAUSE) 1f else size * (if (C_SIDE[c]) sideNow.toFloat() else wayNow.toFloat()))
            for (m in mm) queue(c, after(lag, m[0]), m[1] * scale, min(AC_FASTEST, (if (m[2].isNaN()) AC_HZ else m[2]) / length), if (m[3].isNaN()) 1f else m[3])
        }
        for (o in waits.indices) waits[o] = max(0, waits[o] - 1)
        waits[idx] = a.rest
    }

    private fun follow(i: Int, toV: Float, hzV: Float, d: Float, h: Float) {
        val w = PI2 * hzV; vf[i + 1] = (vf[i + 1] + w * w * (toV - vf[i]) * h) / (1f + 2f * d * w * h); vf[i] += vf[i + 1] * h
    }

    private fun voiceNod() = VOICE_NOD * vf[2]
    private fun voiceLift() = VOICE_RISE * vf[4] - VOICE_DROP * vf[2]
    private fun voiceRoll() = VOICE_ROLL * vf[6]

    /** accents.ts accenting(): moves the channels, the voice and the follow-through trail. [amount] is how strongly the voice moves the figure. */
    fun step(dt: Float, speaking: Boolean, amount: Float) {
        val steps = max(1, ceil(dt / AC_STEP).toInt()); val h = dt / steps
        for (i in 0 until steps) {
            since += h
            for (c in 0 until CHN) {
                while (duePos[c] < dueN[c] && dueT[c][duePos[c]] <= since) {
                    val p = duePos[c]; duePos[c] = p + 1; to[c] = dueTo[c][p]; hz[c] = dueHz[c][p]; damp[c] = dueD[c][p]
                }
                val w = PI2 * hz[c]; speed[c] = (speed[c] + w * w * (to[c] - value[c]) * h) / (1f + 2f * damp[c] * w * h); value[c] += speed[c] * h
            }
            vClock += h
            val loud = if (speaking) babble(vClock) else 0f
            if (loud > 0f) { if (vQuiet >= VOICE_BREATH) vSide = -vSide; vQuiet = 0f } else vQuiet += h
            val talking = if (vQuiet < VOICE_BREATH) amount else 0f
            follow(0, loud * amount, VOICE_HZ, 1f, h); follow(2, loud * amount, VOICE_HEAD_HZ, VOICE_HEAD_DAMP, h)
            follow(4, talking, VOICE_PHRASE_HZ, 1f, h); follow(6, talking * vSide, VOICE_PHRASE_HZ, 1f, h)
            val down = FOLLOW_NOD * (value[0] + voiceNod()) / C_FULL[0] - FOLLOW_NOD * (value[1] + voiceLift()) / C_FULL[1] + FOLLOW_SAG * value[8] / C_FULL[8]
            val across = FOLLOW_NOD * (value[2] + voiceRoll()) / C_FULL[2] + FOLLOW_NOD * value[3] / C_FULL[3] + FOLLOW_NOD * value[C_SWAY] / C_FULL[C_SWAY]
            val w = PI2 * FOLLOW_HZ; val k = 1f + 2f * FOLLOW_DAMP * w * h
            trailVx = (trailVx + w * w * (across - trailX) * h) / k; trailVy = (trailVy + w * w * (down - trailY) * h) / k
            trailX += trailVx * h; trailY += trailVy * h
            val far = sqrt(down * down + across * across)
            swellV = (swellV + w * w * (far - swell) * h) / k; swell += swellV * h
        }
    }

    /** The turn spring held to visi's range on top of the attention's own head turn. */
    fun turnOf(own: Float): Float { val free = max(1f, abs(own)); return held(own + held(value[C_TURN], .6f, 1f), free, free + .2f) }

    fun pause() = cl(value[C_PAUSE], 0f, 1f)
    fun push() = AC_FLOW_PUSH * max(0f, value[C_PUSH]) + VOICE_PUSH * max(0f, vf[0])
    fun sway() = value[C_SWAY]

    /** A blink the accent asked for, once its time has come. */
    fun blinkDue(): Boolean { if (blinkAt.isNaN() || since < blinkAt) return false; blinkAt = Float.NaN; return true }

    /** accents.ts accented(): the accents laid over the drawn feeling [o]. */
    fun accented(f: FloatArray, o: FloatArray) {
        f.copyInto(o)
        val wide = held(value[C_WIDE], 1f, 1.6f); val sq = held(value[C_SQUINT], 1f, 1.5f)
        o[K.nod] += value[0] + voiceNod(); o[K.lift] += value[1] + voiceLift(); o[K.roll] += value[2] + voiceRoll()
        o[K.gazeX] += held(value[4], 1.2f, 2f); o[K.gazeY] += held(value[5], 1.2f, 2f)
        o[K.eyeSize] *= (1f + AC_WIDE_SIZE * wide) * (1f + AC_SQUINT_SIZE * sq); o[K.eyeTall] *= (1f + AC_WIDE_TALL * wide) * (1f + AC_SQUINT_TALL * sq)
        o[K.lidTop] += AC_WIDE_LIDS * wide; o[K.lidBottom] += AC_WIDE_LIDS * wide
        o[K.sag] += value[8] - VOICE_SHOULDERS * vf[4]; o[K.lean] += value[9] + VOICE_LEAN * vf[4]
    }
}

private const val FOLLOW_NOD = .5f // nod, lift, roll, turn and sway all weigh .5 in the trail
private const val FOLLOW_SAG = .25f

// ===== attention (attention.ts, CAT temperament) and blinking =====
private const val PACE = 1.15f
private const val BLINK_LENGTH = .11f
private const val BLINK_MIN = 1.4f
private const val BLINK_MAX = 3.6f
private const val HEAD_REACH_X = .03f
private const val HEAD_REACH_Y = .022f
private const val BODY_SWAY = .035f
private const val LEAN_ZOOM = .06f
private const val LEAN_IN = .35f
private const val GAZE_X = .108f
private const val GAZE_Y = .048f

/** Where the head, eyes and body look. There is no pointer on a wall tablet, so it only follows idle look targets. */
class SpiritMind {
    var focusX = 0f; var focusY = 0f
    val head = FloatArray(4) // x, y, then their speeds
    val gaze = FloatArray(4)
    val body = FloatArray(4)
    var tilt = 0f
    var interest = 0f
    var open = 1f

    private fun spring2(a: FloatArray, i: Int, to: Float, hz: Float, d: Float, dt: Float) {
        val w = PI2 * hz * PACE; val s = a[i + 2] + (w * w * (to - a[i]) - 2f * d * w * a[i + 2]) * dt
        a[i + 2] = s; a[i] += s * dt
    }

    private fun tick(lids: Float, dt: Float, has: Boolean, tx: Float, ty: Float) {
        val floor = if (has) .45f else 0f
        interest = cl(interest - .9f * (interest - floor) * dt, 0f, 1f)
        val rate = 22f * PACE * (if (has) 2f else .2f + interest)
        focusX = approach(focusX, cl(if (has) tx else 0f, -1.2f, 1.2f), dt, rate); focusY = approach(focusY, cl(if (has) ty else 0f, -1.2f, 1.2f), dt, rate)
        spring2(head, 0, focusX, 2.4f, .9f, dt); spring2(head, 1, focusY, 2.4f, .9f, dt)
        spring2(body, 0, focusX * .45f, 1.3f, .95f, dt); spring2(body, 1, focusY * .45f, 1.3f, .95f, dt)
        spring2(gaze, 0, cl((focusX - head[0]) * 2.2f, -1f, 1f), 5f, .95f, dt); spring2(gaze, 1, cl((focusY - head[1]) * 2.2f, -1f, 1f), 5f, .95f, dt)
        tilt = approach(tilt, .1f * interest * cl(focusX * 3f, -1f, 1f), dt, 3f * PACE)
        open = approach(open, lids, dt, if (lids < open) 30f else 12f)
    }

    fun think(lids: Float, dt: Float, has: Boolean, tx: Float, ty: Float) {
        val n = substeps(dt); repeat(n) { tick(lids, dt / n, has, tx, ty) }
    }
}

// ===== waves that lift the dots (melt.ts:44-159, ball-glsl.ts:108-122) =====
private const val START = -1.25f
private const val RIPPLE_START = -1.05f
private const val CLEARV = .02f
private const val HURRY = 8f
private const val RIPPLE_LATE = .12f
private const val SPIKE_GAP = .045f
private const val SPIKE_SIZE = 1.3f

class Wave(var x: Float = 1f, var y: Float = 0f, var z: Float = 0f, var front: Float = START, var fast: Float = Float.NaN) {
    fun aim(h: Float, up: Float) {
        val lean = .35f * sin(h * 1.7f); val flat = sqrt(1f - lean * lean); val b = abs(up)
        val ax = cos(h) * flat * (1f - b) + .18f * sin(h) * b; val ay = sin(h) * flat * (1f - b) + sign(up) * b; val az = lean * (1f - b) + .1f * b
        var n = sqrt(ax * ax + ay * ay + az * az); if (n == 0f) n = 1f
        x = ax / n; y = ay / n; z = az / n
    }
}

private fun reachOf(rag: Float, gap: Float) = rag * (.11f + 1.2f * gap)

class Melt {
    val waves = arrayOf(Wave().also { it.aim(.4f, 0f) }, Wave(front = 99f).also { it.aim(.4f, 0f) })
    var heading = .4f
    var lead = START

    private fun clear(w: Wave, len: Float, rag: Float, gap: Float): Boolean { val r = reachOf(rag, gap) + CLEARV; return w.front <= -1f - r || w.front >= 1f + 1.1f * len + r }

    /** The slot that has run its course and can take a new wave, or -1. */
    private fun spare(len: Float, rag: Float, gap: Float) = if (clear(waves[1], len, rag, gap)) 1 else if (clear(waves[0], len, rag, gap)) 0 else -1

    /** Recycles slot [s] for a new wave in slot 0; the other keeps slot 1. */
    private fun put(s: Int, front: Float, fast: Float): Wave {
        val w = waves[s]; val keep = waves[1 - s]; waves[0] = w; waves[1] = keep
        w.front = front; w.fast = fast; return w
    }

    fun rolling(pace: Float, len: Float, up: Float, often: Float, dt: Float, rag: Float, gap: Float) {
        for (w in waves) w.front += dt * pace * (if (w.fast.isNaN()) 1f else w.fast)
        lead += dt * pace
        val setOff = max(.2f, .55f * len + .02f) + (1f - often) * 1.8f
        val s = if (waves[0].fast.isNaN() && waves[1].fast.isNaN()) { if (waves[0].front >= setOff) 1 else -1 } else if (lead >= setOff) spare(len, rag, gap) else -1
        if (s >= 0) { heading += 2.4f; lead = START; put(s, START, Float.NaN).aim(heading, up) }
    }

    /** An accent's ripple: takes a free slot on its beat, or hurries the leading wave off. Returns true once it has been launched. */
    fun ripple(wait: Float, begun: Boolean, up: Float, across: Float, fast: Float, len: Float, rag: Float, gap: Float, dt: Float): Boolean {
        val s = spare(len, rag, gap)
        if (s >= 0) {
            if (wait > 0f) return false
            val w = put(s, min(RIPPLE_START, -1f - reachOf(rag, gap) - CLEARV), fast)
            if (across != 0f) w.aim(if (across > 0f) 0f else PIF, 0f) else w.aim(heading, up)
            return true
        }
        if (!begun) return false
        val lv = if (waves[0].front >= waves[1].front) waves[0] else waves[1]
        val left = 1f + 1.1f * len + reachOf(rag, gap) + CLEARV - lv.front
        if (left > HURRY * (wait + RIPPLE_LATE)) return false
        lv.front += min(if (wait > 0f) left * min(1f, dt / wait) else left, HURRY * dt); if (lv.fast.isNaN()) lv.fast = 1f
        return false
    }
}

/** How far the wave [w] at [front] has lifted dot [i] (ball-glsl.ts waveLift). */
private fun waveLift(d: Dots, i: Int, w: Wave, front: Float, gap: Float, wl: Float, rag: Float): Float {
    val bend = .07f * sin(d.a1[i] + 1.3f * front) + d.b2[i]
    val behind = front - (d.mx[i] * w.x + d.my[i] * w.y + d.mz[i] * w.z) + rag * (bend + (d.own[i] - .5f) * 2.4f * gap)
    val len = wl * (.7f + .4f * fract(d.own[i] * 7.31f))
    val up = smooth(0f, 1.5f * gap + .02f, behind); val down = 1f - smooth(.5f * len, len, behind)
    if (up <= 0f || down <= 0f) return 0f // also keeps exp() below from overflowing far behind the front
    return up * down * (.75f + .25f * exp(-behind / (.3f * len + .02f)))
}

// ===== sprouts (sprouts.ts): 13 strokes on springs, shared by every feeling =====
private const val BLOBS = 13
const val SPROUT_INSET = .19f
const val SPROUT_OVAL = .775f
private const val ROW_MOST = 3f

/** The top edge of a head of [kind] at [x] from its centre, relative to the centre. */
fun spiritSurfaceY(kind: Int, x: Float): Float {
    val dx = abs(x)
    return when (kind) {
        0 -> -33f + (25f - sqrt(max(0f, 625f - dx * dx)))
        1 -> { val k = min(dx / 31f, .999f); 2f - 27f * sqrt(1f - k * k) }
        else -> { val e = max(0f, dx - 16f); -22f + (13f - sqrt(max(0f, 169f - e * e))) }
    }
}

class Sprouts {
    val place = FloatArray(BLOBS); val aim = FloatArray(BLOBS); val length = FloatArray(BLOBS); val root = FloatArray(BLOBS); val tip = FloatArray(BLOBS)
    private val ps = FloatArray(BLOBS); private val aS = FloatArray(BLOBS); private val lS = FloatArray(BLOBS)
    val speed get() = ps
    // what each shape wants, before sorting and spreading over the 13 strokes
    private val sP = FloatArray(BLOBS); private val sA = FloatArray(BLOBS); private val sL = FloatArray(BLOBS); private val sR = FloatArray(BLOBS); private val sT = FloatArray(BLOBS)
    private val ord = IntArray(BLOBS); private val rIdx = IntArray(2 * BLOBS); private val rPlace = FloatArray(2 * BLOBS)
    private val wP = FloatArray(BLOBS); private val wA = FloatArray(BLOBS); private val wL = FloatArray(BLOBS); private val wR = FloatArray(BLOBS); private val wT = FloatArray(BLOBS)

    private fun wanted(f: FloatArray, clock: Float, fig: SpiritFig, out: Float) {
        val top = fig.box0; val bot = fig.box1; val half = (bot - top) / 2f; val inset = SPROUT_INSET * half; val ox = SPROUT_OVAL * fig.hw; val oy = half - inset; val om = (top + bot) / 2f
        val count = cl(floor(f[K.sproutCount] + .5f), 1f, BLOBS.toFloat()).toInt(); val beat = clock * f[K.sproutBeat]
        if (f[K.sproutUp] >= .5f) { // rowFor: angry, tips on one level line
            val reach = min(f[K.sproutSpread] * fig.hw, .97f * ox * count / max(count - 1, 1)); val pitch = 2f * reach / count
            for (k in 0 until count) {
                val n = k - .5f * (count - 1); val x = n * pitch; val place = asin(cl(x / ox, -.99f, .99f)); val rootY = om - cos(place) * oy
                val skin = spiritSurfaceY(fig.kind, x)
                val flare = .5f + .5f * sin(beat * .6f - abs(n) * .9f); val flick = .5f * flare * flare * flare + .3f * sin(beat * 1.3f + n * 2.4f) + .2f * sin(beat * 2.9f + n * 5.1f)
                val high = f[K.sproutTall] * UNIT * (1f + flick); val tipY = skin - cl(skin - (top - high), 0f, ROW_MOST * high) * out; val length = max(rootY - tipY, 0f)
                sP[k] = place; sA[k] = -place + .1f * sin(beat * .5f + n * 1.7f); sL[k] = length
                sR[k] = min(f[K.sproutFat] * UNIT, .48f * pitch) * min(length / max(skin - tipY, 1f), 4f); sT[k] = 0f
            }
        } else { // fanFor
            val slim = out.pow(.75f); val jolt = f[K.sproutJolt]
            for (k in 0 until count) {
                val n = k - .5f * (count - 1); val tick = beat * .33f + n * .37f + .6f * sin(beat * .11f + n)
                val jerk = mix(hash(floor(tick), n + 9f), hash(floor(tick) + 1f, n + 9f), smooth(0f, .18f, fract(tick))); val quiver = mix(sin(beat + n * 2.1f), 2f * jerk - 1f, jolt)
                val lean = mix(.12f * sin(beat * .5f + n * 1.9f), .5f * (hash(floor(tick + .4f), n + 31f) - .5f), jolt)
                val place = f[K.sproutAt] + n * f[K.sproutSpread]; val way = f[K.sproutAt] + n * f[K.sproutSpread] * 1.25f + lean
                val droop = f[K.sproutDroop]; val heading = atan2(sin(way) + .9f * droop, cos(way) - .7f * droop)
                sP[k] = wrapped(place); sA[k] = wrapped(heading - place)
                sL[k] = f[K.sproutTall] * UNIT * out * (.85f + .25f * sin(n * 4.1f + 1f)) * (1f + mix(.1f, .55f, jolt) * quiver) + inset
                sR[k] = f[K.sproutFat] * UNIT * slim; sT[k] = f[K.sproutBud] * UNIT * slim
            }
        }
        for (i in 0 until count) ord[i] = i // insertion sort by place
        for (i in 1 until count) { val v = ord[i]; var j = i - 1; while (j >= 0 && sP[ord[j]] > sP[v]) { ord[j + 1] = ord[j]; j-- }; ord[j + 1] = v }
        var rn = 0
        for (i in 0 until count) if (abs(sP[ord[i]]) > PIF - .05f) { rIdx[rn] = ord[i]; rPlace[rn++] = -PIF } // strokes under the chin wrap both ways
        for (i in 0 until count) if (abs(sP[ord[i]]) <= PIF - .05f) { rIdx[rn] = ord[i]; rPlace[rn++] = sP[ord[i]] }
        for (i in 0 until count) if (abs(sP[ord[i]]) > PIF - .05f) { rIdx[rn] = ord[i]; rPlace[rn++] = PIF }
        for (i in 0 until BLOBS) {
            val e = min(rn - 1, floor((i + .5f) / BLOBS * rn).toInt()); val s = rIdx[e]
            wP[i] = rPlace[e]; wA[i] = sA[s]; wL[i] = sL[s]; wR[i] = sR[s]; wT[i] = sT[s]
        }
    }

    private fun spring2(v: FloatArray, s: FloatArray, i: Int, to: Float, hz: Float, d: Float, h: Float) {
        val w = PI2 * hz; s[i] += (w * w * (to - v[i]) - 2f * d * w * s[i]) * h; v[i] += s[i] * h
    }

    fun update(f: FloatArray, clock: Float, fig: SpiritFig, grow: Float, dt: Float) {
        val amount = smooth(.2f, .8f, f[K.sprout]) * cl(grow, 0f, 1f); val outNow = amount > .01f
        if (outNow) wanted(f, clock, fig, amount)
        val steps = substeps(dt); val h = dt / steps; val keep = exp(-dt * 9f)
        for (i in 0 until BLOBS) {
            val tp = if (outNow) wP[i] else place[i]; val ta = if (outNow) wA[i] else aim[i]; val tl = if (outNow) wL[i] else 0f
            val tr = if (outNow) wR[i] else root[i]; val tt = if (outNow) wT[i] else tip[i]
            if (length[i] < .8f && lS[i] <= 0f && outNow) { place[i] = tp; aim[i] = ta; root[i] = tr; tip[i] = tt; ps[i] = 0f; aS[i] = 0f } // comes up where it stands
            val own = 1f + .22f * sin(i * 2.4f + 1f)
            for (s in 0 until steps) {
                spring2(place, ps, i, tp, 1.25f * own, .42f, h); spring2(aim, aS, i, ta, 3.4f * own, .35f, h); spring2(length, lS, i, tl, 3.8f * own, .32f, h)
                if (length[i] < 0f) { length[i] = 0f; lS[i] = 0f }
            }
            root[i] = tr + (root[i] - tr) * keep; tip[i] = tt + (tip[i] - tt) * keep
        }
    }
}

// ===== figures, shapes and the dots lattice =====
interface PathSink { fun moveTo(x: Float, y: Float); fun lineTo(x: Float, y: Float); fun quadTo(x1: Float, y1: Float, x: Float, y: Float); fun cubicTo(x1: Float, y1: Float, x2: Float, y2: Float, x: Float, y: Float); fun close() }

/** The body outline, shared by the drawing and the dots lattice. 120 wide, shoulders from y 76, base at 140. */
fun spiritBodyTrace(kind: Int, s: PathSink) {
    val w = when (kind) { 1 -> 30f; 2 -> 46f; else -> 40f }; val top = 76f; val cx = 60f
    s.moveTo(cx - 8f, 67f); s.quadTo(cx - 9f, top - 2f, cx - 12f, top) // a short curved neck: covers a lift, and no point shows when the head tilts
    if (kind == 2) { s.lineTo(cx - w + 6f, top + 6f); s.quadTo(cx - w, top + 8f, cx - w, top + 18f) } else s.cubicTo(cx - 20f, top + 2f, cx - w, top + 8f, cx - w, top + 30f)
    s.lineTo(cx - w, 140f); s.lineTo(cx + w, 140f)
    if (kind == 2) { s.lineTo(cx + w, top + 18f); s.quadTo(cx + w, top + 8f, cx + w - 6f, top + 6f); s.lineTo(cx + 12f, top) }
    else { s.lineTo(cx + w, top + 30f); s.cubicTo(cx + w, top + 8f, cx + 20f, top + 2f, cx + 12f, top) }
    s.quadTo(cx + 9f, top - 2f, cx + 8f, 67f); s.close()
}

private class PolySink : PathSink {
    val pts = ArrayList<Float>()
    private var cx = 0f; private var cy = 0f
    private fun add(x: Float, y: Float) { pts.add(x); pts.add(y); cx = x; cy = y }
    override fun moveTo(x: Float, y: Float) = add(x, y)
    override fun lineTo(x: Float, y: Float) = add(x, y)
    override fun quadTo(x1: Float, y1: Float, x: Float, y: Float) {
        val x0 = cx; val y0 = cy
        for (i in 1..12) { val t = i / 12f; val m = 1f - t; add(m * m * x0 + 2f * m * t * x1 + t * t * x, m * m * y0 + 2f * m * t * y1 + t * t * y) }
    }
    override fun cubicTo(x1: Float, y1: Float, x2: Float, y2: Float, x: Float, y: Float) {
        val x0 = cx; val y0 = cy
        for (i in 1..12) { val t = i / 12f; val m = 1f - t; add(m * m * m * x0 + 3f * m * m * t * x1 + 3f * m * t * t * x2 + t * t * t * x, m * m * m * y0 + 3f * m * m * t * y1 + 3f * m * t * t * y2 + t * t * t * y) }
    }
    override fun close() {}
}

private fun insidePoly(p: List<Float>, x: Float, y: Float): Boolean {
    var inside = false; val n = p.size / 2; var j = n - 1
    for (i in 0 until n) {
        val xi = p[2 * i]; val yi = p[2 * i + 1]; val xj = p[2 * j]; val yj = p[2 * j + 1]
        if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) inside = !inside
        j = i
    }
    return inside
}

private fun insideRound(x: Float, y: Float, l: Float, t: Float, r: Float, b: Float, rad: Float): Boolean {
    if (x < l || x > r || y < t || y > b) return false
    val dx = max(max(l + rad - x, x - (r - rad)), 0f); val dy = max(max(t + rad - y, y - (b - rad)), 0f)
    return dx * dx + dy * dy <= rad * rad
}

/** Is (x, y) inside the head of [kind] drawn centred at (60, 50)? */
fun spiritInsideHead(kind: Int, x: Float, y: Float) = when (kind) {
    0 -> insideRound(x, y, 35f, 17f, 85f, 81f, 25f)
    1 -> ((x - 60f) / 31f).let { a -> ((y - 52f) / 27f).let { b -> a * a + b * b <= 1f } }
    else -> insideRound(x, y, 31f, 28f, 89f, 82f, 13f)
}

/** Dots of one lattice with what the waves need: [x], [y] as placed, a hash [own], the middle vector [mx], [my], [mz] and two bend terms. */
class Dots(val n: Int) {
    val x = FloatArray(n); val y = FloatArray(n); val own = FloatArray(n)
    val mx = FloatArray(n); val my = FloatArray(n); val mz = FloatArray(n); val a1 = FloatArray(n); val b2 = FloatArray(n)
}

class Lattice(val head: Dots, val body: Dots, val pitch: Float)

private fun buildLattice(kind: Int): Lattice {
    val sink = PolySink(); spiritBodyTrace(kind, sink)
    var p = 7f
    while (true) {
        fun make(isIn: (Float, Float) -> Boolean, x0: Float, x1: Float, y0: Float, y1: Float, ox: Float, oy: Float): Dots {
            val rows = ArrayList<FloatArray>()
            var row = 0; var y = y0
            while (y < y1) {
                var col = 0; var x = x0 + (row % 2) * p / 2f
                while (x < x1) {
                    if (isIn(x, y)) {
                        val px = (x - 60f) / UNIT; val py = (76f - y) / UNIT + .05f; val n = sqrt(px * 1.7f * px * 1.7f + py * 2.3f * py * 2.3f + .25f)
                        val mx = px * 1.7f / n; val my = py * 2.3f / n; val mz = .5f / n
                        rows.add(floatArrayOf(x - ox, y - oy, hash2(col + 23.0, row + 23.0), mx, my, mz, (mx * 3.1f - my * 2.3f + mz * 1.7f) * 2f, .04f * sin((-2.2f * mx + 4.1f * my + 3.3f * mz) * 2.6f)))
                    }
                    col++; x = x0 + (row % 2) * p / 2f + col * p
                }
                row++; y = y0 + row * p * .866f
            }
            return Dots(rows.size).also { d -> rows.forEachIndexed { i, r -> d.x[i] = r[0]; d.y[i] = r[1]; d.own[i] = r[2]; d.mx[i] = r[3]; d.my[i] = r[4]; d.mz[i] = r[5]; d.a1[i] = r[6]; d.b2[i] = r[7] } }
        }
        val head = make({ x, y -> spiritInsideHead(kind, x, y) }, 20f, 100f, 10f, 90f, 60f, 50f)
        val body = make({ x, y -> y > 74f && insidePoly(sink.pts, x, y) }, 6f, 114f, 74f, 140f, 0f, 0f)
        if (head.n + body.n <= MAX_DOTS) return Lattice(head, body, p)
        p += .25f
    }
}

const val MAX_DOTS = 180

/** The three heads and the numbers that set them apart; [box0], [box1] are the head's top and bottom relative to its centre. */
class SpiritFig(
    val kind: Int, val grow: Float, val hw: Float, val box0: Float, val box1: Float,
    val eRx: Float, val eRy: Float, val eSep: Float, val eDy: Float, val eSwing: Float,
) {
    /** Built on first use (only the Dots surface needs it). */
    val lattice by lazy { buildLattice(kind) }
}

private val FIGS = arrayOf(
    SpiritFig(0, .55f, 25f, -33f, 31f, 4.2f, 7.5f, 12f, -6f, 0f), // Visitor: capsule
    SpiritFig(1, .45f, 31f, -25f, 29f, 3.8f, 6.6f, 12.5f, 0f, 0f), // Lantern: pebble
    SpiritFig(2, 1f, 29f, -22f, 32f, 6.4f, 4.6f, 14.2f, 1f, .5f), // Sentinel: block
)

fun spiritFig(kind: Int) = FIGS[if (kind in 0..2) kind else 0]

/** Dots to draw, in six alpha buckets of x, y, radius triples. */
class DotBuckets {
    val xyr = Array(6) { FloatArray(3 * MAX_DOTS) }
    val n = IntArray(6)
    fun clear() { n.fill(0) }
    fun add(q: Int, x: Float, y: Float, r: Float) { val k = n[q]; if (k < MAX_DOTS) { val a = xyr[q]; a[3 * k] = x; a[3 * k + 1] = y; a[3 * k + 2] = r; n[q] = k + 1 } }
    fun total() = n.sum()
}

/** Everything the drawing needs about where the figure is this frame. */
class SpiritPose {
    var bounce = 0f; var tremble = 0f; var dart = 0f; var stretch = 1f
    var yaw = 0f; var roll = 0f; var bodyDX = 0f; var zoom = 1f; var cosY = 1f; var featX = 0f; var featY = 0f
    var cx = 60f; var cy = 50f; var breathe = 1f; var sc = 1f; var hsx = 1f; var hsy = 1f
    var ey = 0f; var exL = 0f; var exR = 0f; var clear = 0f
}

/** A swatch as 0..1 colours: highlight, light, dark. */
private fun swatchRgb(argb: Int, o: FloatArray, i: Int) { o[i] = ((argb shr 16) and 255) / 255f; o[i + 1] = ((argb shr 8) and 255) / 255f; o[i + 2] = (argb and 255) / 255f }

/**
 * One Spirit character: everything it carries between frames (render.ts step). Call [setMode], [setFeeling] and [accent]
 * when things change and [step] once per frame, then draw from [pose], [drawn], [rgb] and the rest.
 */
class SpiritRig(val fig: SpiritFig, start: Feeling = Feeling.NEUTRAL, private val rnd: Random = Random.Default) {
    var mode = AssistantMode.IDLE; private set
    var feeling = start; private set
    var autoAccents = true
    /** False hides the sprouts (the Spikes option). */
    var sproutsOn = true
    var t = 0f; private set
    var clock = 0f; private set // the figure's own clock; an accent's pause stops it
    val A = SpiritAccents(rnd)
    val mind = SpiritMind()
    val melt = Melt()
    val sprouts = Sprouts()
    val pose = SpiritPose()
    val feel = FloatArray(K.N) // feeling with the activity on it
    val drawn = FloatArray(K.N) // ... and the accents
    val rgb = FloatArray(27) // colours as drawn, 0..255
    var pop = 0f; private set
    var flowedX = 0f; private set
    var flowedY = 0f; private set
    var flowedSwirl = 0f; private set
    var layerFlowX = 0f; private set
    var layerFlowY = 0f; private set
    var slideX = 0f; private set
    var slideY = 0f; private set
    var tint = -1; private set

    private var goal = spiritFeel(start)
    private val goalCol = goal.col.copyOf()
    private val base = goal.v.copyOf(); private val baseSp = FloatArray(K.N)
    private val baseCol = goal.col.copyOf(); private val colSp = FloatArray(27)
    private val act = LAYERS[0].copyOf(); private val actSp = FloatArray(K.N)
    private var actIdx = 0
    private var pleasure = start.pleasure; private var arousal = start.arousal; private var dominance = start.dominance
    private var popSpeed = 0f
    private var settleAt = 0f
    private var nextAcc = 2f; private var nextGaze = 2f
    private var hasTarget = false; private var tx = 0f; private var ty = 0f; private var targetUntil = 0f
    private var nextBlink = BLINK_MIN + rnd.nextFloat() * (BLINK_MAX - BLINK_MIN); private var blinkUntil = 0f

    init { base.copyInto(feel); base.copyInto(drawn); colours(); layout() }

    /** A fixed tint (a swatch index from 1) instead of the feeling's colours; anything else goes back to the feeling's. */
    fun setTint(swatch: Int) { tint = if (swatch in 1 until ASSISTANT_SWATCHES.size) swatch else -1; retarget() }

    private fun retarget() {
        if (tint < 0) { goal.col.copyInto(goalCol); return }
        val s = ASSISTANT_SWATCHES[tint]; val hl = FloatArray(3); val li = FloatArray(3); val da = FloatArray(3)
        swatchRgb(s.light, li, 0); swatchRgb(s.dark, da, 0); for (j in 0..2) hl[j] = mix(li[j], 1f, .5f)
        for (i in 0..5) { val u = i / 5f; for (j in 0..2) goalCol[3 * i + j] = if (u < .5f) mix(hl[j], li[j], u * 2f) else mix(li[j], da[j], (u - .5f) * 2f) }
        for (j in 0..2) { goalCol[18 + j] = li[j]; goalCol[21 + j] = mix(li[j], da[j], .5f); goalCol[24 + j] = da[j] }
    }

    /** What visi's pop does on a change of feeling: a squash and stretch that scales with how far the feeling moved (render.ts:259). */
    fun setFeeling(f: Feeling) {
        val dp = f.pleasure - pleasure; val da = f.arousal - arousal; val dd = f.dominance - dominance
        val far = sqrt(dp * dp + da * da + dd * dd)
        goal = spiritFeel(f); popSpeed += 9f * goal.v[K.pop] * min(1f, far / .5f) * min(1f, .35f / OVER)
        feeling = f; pleasure = f.pleasure; arousal = f.arousal; dominance = f.dominance; settleAt = t
        retarget()
    }

    /** A mode change cancels the accents in flight, so they ease back to rest. */
    fun setMode(m: AssistantMode) {
        mode = m; actIdx = actOf(m); A.calm(); nextAcc = t + (if (m == AssistantMode.LISTENING) 1.2f else .4f)
    }

    fun accent(name: String) { val i = spiritAccentIndex(name); if (i >= 0) A.fire(i, pleasure, arousal) }

    fun accent(i: Int) = A.fire(i, pleasure, arousal)

    /** Brings the rig in line with the mood, mode and the pending accent. */
    fun follow(mood: SpiritMood, m: AssistantMode, at: Float) {
        if (m != mode) setMode(m)
        val f = mood.feeling(at); if (f != feeling) setFeeling(f)
        mood.takeAccent()?.let { accent(it) }
    }

    fun step(dt0: Float) {
        if (!(dt0 > 0f)) return
        val dt = min(dt0, .1f); t += dt
        // Accent timing is LightHA's (visi leaves it to the app): a beat every so often while speaking, a slow nod, tilt or glance while listening.
        if (t >= nextAcc && autoAccents) {
            when (mode) {
                AssistantMode.SPEAKING -> { accent(A.pick(ALL_ACCENTS)); nextAcc = t + .55f + rnd.nextFloat() * .75f }
                AssistantMode.LISTENING -> { accent(A.pick(LISTENING_ACCENTS)); nextAcc = t + 2.2f + rnd.nextFloat() * 2.6f }
                else -> nextAcc = t + .5f
            }
        }
        val speaking = actIdx == 3
        A.step(dt, speaking, if (speaking) spiritAccentSize(pleasure, arousal) else 0f)
        val paused = A.pause(); val moving = dt * (1f - paused); clock += moving
        // Idle look targets: with no pointer on a wall tablet the figure picks a spot to look at now and then.
        if (actIdx != 2) {
            if (t >= nextGaze) {
                if (rnd.nextFloat() < .55f) { tx = (rnd.nextFloat() - .5f) * 1.1f; ty = (rnd.nextFloat() - .4f) * .5f; hasTarget = true; targetUntil = t + .7f + rnd.nextFloat() * 1.4f }
                nextGaze = t + 2.2f + rnd.nextFloat() * 4f
            }
            if (hasTarget && t > targetUntil) hasTarget = false
        } else hasTarget = false
        if (A.blinkDue()) nextBlink = max(nextBlink, clock + BLINK_MIN).also { blinkUntil = clock + BLINK_LENGTH }
        if (nextBlink - clock > BLINK_MAX) nextBlink = clock + BLINK_MIN + rnd.nextFloat() * (BLINK_MAX - BLINK_MIN)
        if (clock >= nextBlink) { blinkUntil = clock + BLINK_LENGTH; nextBlink = clock + BLINK_MIN + rnd.nextFloat() * (BLINK_MAX - BLINK_MIN) }
        mind.think(if (clock < blinkUntil) 0f else 1f, dt, hasTarget, tx, ty)
        // eased feeling and activity, the pop spring (hz 3.1, damping .3), then layers
        easeNumbers(base, goal.v, baseSp, ALL_KEYS, dt, OVER)
        val bw = 4.74f / OVER * .8f; val n = substeps(dt)
        for (i in 0 until 27) spring(baseCol, colSp, i, goalCol[i], bw, 1f, dt, n)
        easeNumbers(act, LAYERS[actIdx], actSp, ACT_KEYS, dt, .7f)
        run { val w = PI2 * 3.1f; val h = dt / n; for (i in 0 until n) { popSpeed += (-w * w * pop - 2f * .3f * w * popSpeed) * h; pop += popSpeed * h } }
        layered(base, act, feel)
        val pace = moving * feel[K.flowPace] * .2f * (1f + A.push()) // follow-through.ts flowing()
        flowedX += pace * feel[K.flowX]; flowedY += pace * feel[K.flowY]; flowedSwirl += pace * (.4f + feel[K.swirl])
        A.accented(feel, drawn)
        // accentLayers: what the follow-through trail slides
        val x = A.trailX; val y = A.trailY; val far = sqrt(x * x + y * y)
        fun kept(each: Float, free: Float, most: Float) = if (far > 0f) held(each * far, free, most) / far else each
        val colour = kept(FOLLOW_COLOUR, .25f, .5f); val front = kept(FOLLOW_FRONT, .2f, .35f)
        layerFlowX = colour * x; layerFlowY = -colour * y; slideX = front * x; slideY = -front * y
        // waves for the dots
        val gap = SPIKE_GAP * SPIKE_SIZE * feel[K.furFine]; val wlen = feel[K.furLength]; val rag = feel[K.furRag]
        melt.rolling(feel[K.furPace] * (1f - paused), wlen, feel[K.furUp], feel[K.furOften], dt, rag, gap)
        if (A.rippling) {
            val wait = A.rAt - A.since
            val launched = melt.ripple(wait, A.since >= A.rFrom, A.rUp, A.rAcross, 4f * sqrt(A.rSpeed) / max(feel[K.furPace], .2f), wlen, rag, gap, dt)
            if (launched || wait < -RIPPLE_LATE) A.endRipple()
        }
        sprouts.update(goal.v, clock, fig, if (sproutsOn) fig.grow else 0f, dt)
        colours(); layout()
    }

    // colours as drawn: each swings round the wheel on its own beat (feelings.ts drifting), the activity turns the hue
    private fun colours() {
        val turn = feel[K.hue]
        for (i in 0 until 9) {
            val a = baseCol; val o = i * 3
            if (tint >= 0) { for (j in 0..2) rgb[o + j] = cl(a[o + j], 0f, 1f) * 255f; continue }
            val clk = if (i < 6) clock else clock + 40f; val nn = if (i < 6) i else i - 6
            val deg = turn + 24f * (sin(clk * .47f + nn * 1.3f) + .6f * sin(clk * .83f + nn * 2.9f)); val ang = deg * PIF / 180f
            val r = a[o]; val g = a[o + 1]; val b = a[o + 2]
            val yy = .299f * r + .587f * g + .114f * b; val ii = .596f * r - .274f * g - .322f * b; val qq = .211f * r - .523f * g + .312f * b
            val i2 = cos(ang) * ii - sin(ang) * qq; val q2 = sin(ang) * ii + cos(ang) * qq
            rgb[o] = cl(yy + .956f * i2 + .621f * q2, 0f, 1f) * 255f; rgb[o + 1] = cl(yy - .272f * i2 - .647f * q2, 0f, 1f) * 255f; rgb[o + 2] = cl(yy - 1.106f * i2 + 1.703f * q2, 0f, 1f) * 255f
        }
    }

    private fun layout() {
        val f = drawn; val m = mind; val q = pose; val u = UNIT * AMP
        val calm = 1f - .92f * smooth(0f, 1f, (t - settleAt) / 2f) // quieter after ~2 s, as visi's settleMotion
        q.bounce = f[K.bounce] * calm * abs(sin(clock * 5.2f))
        q.tremble = f[K.tremble] * calm * sin(clock * 41f) * (.6f + .4f * sin(clock * 7.3f))
        q.dart = f[K.dart] * calm * tanh(5f * sin(clock * 2.3f)) * (.75f + .25f * sin(clock * .9f))
        q.stretch = exp(.16f * pop + .05f * q.bounce)
        val headX = A.turnOf(m.head[0]); q.yaw = headX * TURN
        val pitchUp = m.head[1] * TURN * .6f - f[K.nod]; q.roll = m.tilt + f[K.roll]
        q.bodyDX = (m.body[0] * BODY_SWAY + A.sway()) * u
        val liftPx = (m.head[1] * HEAD_REACH_Y + f[K.lift] + .016f * q.bounce + .02f * pop) * u; val sagPx = (f[K.sag] - .012f * q.bounce) * u
        q.zoom = 1f + LEAN_ZOOM * LEAN_IN * m.interest + f[K.lean] * AMP
        q.cosY = cos(q.yaw); q.featX = sin(q.yaw) * fig.hw * .8f; q.featY = -sin(pitchUp) * 32f * .9f
        q.cx = 60f + q.bodyDX + headX * HEAD_REACH_X * u + sin(q.yaw) * fig.hw * .2f + q.tremble * .0035f * u; q.cy = 50f - liftPx
        q.breathe = 1f + sin(clock * 1.3f) * .008f; q.sc = cl((64f - sagPx * .8f) / 64f, .6f, 1.2f)
        q.hsx = f[K.headWide] / sqrt(q.stretch) * (1f - (1f - q.cosY) * .5f); q.hsy = f[K.headTall] * q.stretch
        // eyes: gaze + face turn + pitch, each kept inside the outline (visi's eyeRoom)
        val gx = (m.gaze[0] + f[K.gazeX] + q.dart) * GAZE_X * fig.hw * AMP * 2f; val gy = (m.gaze[1] + f[K.gazeY] + .3f * q.dart) * GAZE_Y * 32f * AMP * 2f
        q.ey = q.cy + fig.eDy + q.featY - gy; val sepX = fig.eSep * mix(1f, q.cosY, .6f)
        val hc = (fig.box0 + fig.box1) / 2f; val hh = (fig.box1 - fig.box0) / 2f; val dyn = (q.ey - q.cy - hc) / hh
        val xe = fig.eRx * f[K.eyeWide] * f[K.eyeSize] * (1f + max(f[K.uneven], 0f))
        val lim = max(0f, (if (fig.kind == 1) fig.hw * sqrt(max(.15f, 1f - dyn * dyn)) else fig.hw) - 3f - xe)
        q.exL = q.cx + cl(q.featX - sepX + gx, -lim, lim); q.exR = q.cx + cl(q.featX + sepX + gx, -lim, lim)
        q.clear = 1.1f * max(fig.eRx * f[K.eyeWide], fig.eRy * f[K.eyeTall]) * f[K.eyeSize] + 2f
    }

    /**
     * Fills [out] with the dots to draw for the head or the body (ball-glsl.ts waveLift, shader.ts:307-336 lattice). Head dots
     * shrink toward the rim, as seen end on, and none are drawn around the eyes.
     */
    fun collectDots(head: Boolean, out: DotBuckets) {
        out.clear()
        val lat = fig.lattice; val d = if (head) lat.head else lat.body
        val gap = SPIKE_GAP * SPIKE_SIZE * feel[K.furFine]; val wl = feel[K.furLength]; val rag = feel[K.furRag]; val dotR = .4f * lat.pitch
        val wa = melt.waves[0]; val wb = melt.waves[1]
        val fa = wa.front + slideX * wa.x + slideY * wa.y; val fb = wb.front + slideX * wb.x + slideY * wb.y
        val ox = if (head) pose.cx + pose.featX * .5f else 0f; val oy = if (head) pose.cy else 0f
        for (i in 0 until d.n) {
            var lift = .06f + .94f * max(waveLift(d, i, wa, fa, gap, wl, rag), waveLift(d, i, wb, fb, gap, wl, rag))
            val x = ox + d.x[i]; val y = oy + d.y[i]
            if (head) {
                val dl = sqrt((x - pose.exL) * (x - pose.exL) + (y - pose.ey) * (y - pose.ey)); val dr = sqrt((x - pose.exR) * (x - pose.exR) + (y - pose.ey) * (y - pose.ey))
                val dist = min(dl, dr); if (dist < pose.clear) continue
                lift *= smooth(1f, 1.7f, dist / pose.clear)
            }
            val a = (.03f + .6f * lift) * (if (head) 1f else 1f - smooth(.4f, 1f, (d.y[i] - 76f) / 64f))
            if (a < .02f) continue
            val sx = d.x[i] / fig.hw; val r = (if (head) sqrt(max(.35f, 1f - .55f * sx * sx)) else 1f) * dotR
            out.add(min(5, floor(a / .1f).toInt()), x, y, r)
        }
    }
}

private const val OVER = .7f
