package home.kiosk

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sin

/*
 * Custom character evaluation: a port of evaluate(), resolveState(), sampleTrack(), sampleWave(), mixResolved() and
 * friends from sdk/lib/character.js. Pure Kotlin, no Android types. A layer's props are a map like the JavaScript
 * object: numbers are Double, "visible" is Boolean, colors are "#rrggbb[aa]" strings (or null), a gradient is a Map and
 * "pivot" is a List of two Doubles. Only call this with a character that passed [validateCharacter].
 */

/** The props of one layer at one moment. */
typealias Props = LinkedHashMap<String, Any?>

/** One layer of a parsed character. [pivot] is the explicit one or the default from [layerPivot]. */
class CharLayer(val raw: Obj, val id: String, val type: String, val children: List<CharLayer>, val pivot: List<Double>) {
    /** Path data parsed once; null for other types. */
    val ops: List<PathOp>? = if (type == "path") pathOps(raw["d"] as? String ?: "") else null
}

/** A validated character ready to evaluate and draw. */
class CharacterDef(val root: Obj) {
    val name = root["name"] as? String ?: ""
    val width = (asObj(root["canvas"])["width"] as Double)
    val height = (asObj(root["canvas"])["height"] as Double)
    /** The palette as written in the file: slot to literal color. */
    val palette: Map<String, String> = (root["palette"] as? Map<*, *>)?.entries?.associate { (k, v) -> k as String to v as String } ?: emptyMap()
    val states: Obj = (root["states"] as? Map<*, *>)?.let { asObj(it) } ?: emptyMap()
    val layers: List<CharLayer> = buildLayers(root["layers"] as? List<*> ?: emptyList<Any?>())
    /** Names of the image assets by name: path inside the package and optional frame size. */
    val assets: Map<String, Obj> = (root["assets"] as? Map<*, *>)?.entries?.associate { (k, v) -> k as String to asObj(v) } ?: emptyMap()
}

private fun buildLayers(list: List<*>): List<CharLayer> = list.map { l ->
    val raw = asObj(l)
    val type = raw["type"] as String
    val children = if (type == "group") buildLayers(raw["children"] as? List<*> ?: emptyList<Any?>()) else emptyList()
    val explicit = raw["pivot"] as? List<*>
    val pivot = if (explicit != null && explicit.size == 2) listOf(explicit[0] as Double, explicit[1] as Double) else layerPivot(raw)
    CharLayer(raw, raw["id"] as String, type, children, pivot)
}

/** Rows of a pixels layer for a frame index (wraps around the frame list). */
fun pixelRows(layer: Obj, frame: Int): List<String> {
    val frames = layer["frames"]
    if (frames is List<*> && frames.isNotEmpty()) {
        val rows = frames[((frame % frames.size) + frames.size) % frames.size]
        return (rows as? List<*>)?.map { it as String } ?: emptyList()
    }
    return (layer["grid"] as? List<*>)?.map { it as String } ?: emptyList()
}

/** Where a layer rotates and scales around when it has no explicit `pivot`. */
fun layerPivot(layer: Obj): List<Double> {
    fun n(k: String) = num(layer[k]) ?: 0.0
    return when (layer["type"]) {
        "rect" -> listOf(n("w") / 2, n("h") / 2)
        "circle", "ellipse" -> listOf(n("cx"), n("cy"))
        "path" -> {
            val b = (layer["d"] as? String)?.let { pathBounds(it) }
            if (b != null) listOf((b.minX + b.maxX) / 2, (b.minY + b.maxY) / 2) else listOf(0.0, 0.0)
        }
        "polygon" -> {
            val pts = (layer["points"] as? List<*>)?.filterIsInstance<List<*>>()?.map { doubleArrayOf(it[0] as Double, it[1] as Double) } ?: emptyList()
            val b = boundsOfPoints(pts)
            if (b != null) listOf((b.minX + b.maxX) / 2, (b.minY + b.maxY) / 2) else listOf(0.0, 0.0)
        }
        "pixels" -> {
            val rows = pixelRows(layer, 0)
            val s = num(layer["pixel"]) ?: 1.0
            listOf((rows.firstOrNull() ?: "").length * s / 2, rows.size * s / 2)
        }
        else -> listOf(0.0, 0.0)
    }
}

private val FALLBACK = mapOf(
    "listening" to listOf("idle"),
    "thinking" to listOf("idle"),
    "speaking" to listOf("listening", "idle"),
    "error" to listOf("idle"),
)

/** Falls back through the chain so a character never needs every state. */
fun resolveState(def: CharacterDef, name: String): String {
    if (def.states.containsKey(name)) return name
    for (candidate in FALLBACK[name] ?: emptyList()) if (def.states.containsKey(candidate)) return candidate
    return "idle"
}

fun ease(name: String?, x: Double): Double {
    val k = x.coerceIn(0.0, 1.0)
    return when (name) {
        "linear" -> k
        "in" -> k * k * k
        "out" -> 1 - cube(1 - k)
        "step" -> if (k < 1) 0.0 else 1.0
        else -> if (k < 0.5) 4 * k * k * k else 1 - cube(-2 * k + 2) / 2
    }
}

private fun cube(v: Double) = v * v * v

private fun resolveColor(value: Any?, palette: Map<String, String>): String? = parseColor(value, palette)?.let { colorToHex(it) }

private fun resolvePaint(value: Any?, palette: Map<String, String>): Any? {
    if (value is Map<*, *>) {
        val out = LinkedHashMap<String, Any?>()
        for ((k, v) in value) out[k as String] = v
        val stops = value["stops"] as? List<*> ?: emptyList<Any?>()
        out["stops"] = stops.map { s ->
            val pair = s as List<*>
            listOf(pair[0], resolveColor(pair[1], palette))
        }
        return out
    }
    return resolveColor(value, palette)
}

private object Skip

private fun sampleTrack(track: Obj, t: Double, palette: Map<String, String>): Any? {
    val keys = track["keys"] as List<*>
    fun key(i: Int) = keys[i] as List<*>
    val end = key(keys.size - 1)[0] as Double
    var time = t
    if (track["loop"] != false && end > 0) time = ((t % end) + end) % end

    val prop = track["prop"] as String
    val isColor = prop in COLOR_PROPS
    val stepped = prop in STEPPED_PROPS
    if (time <= (key(0)[0] as Double)) return key(0)[1]
    if (time >= end) return key(keys.size - 1)[1]

    var i = 0
    while ((key(i + 1)[0] as Double) <= time) i++
    val t0 = key(i)[0] as Double
    val v0 = key(i)[1]
    val t1 = key(i + 1)[0] as Double
    val v1 = key(i + 1)[1]
    if (stepped || track["ease"] == "step") return v0

    val k = ease((track["ease"] as? String) ?: "inOut", (time - t0) / (t1 - t0))
    if (isColor) {
        val a = parseColor(v0, palette)
        val b = parseColor(v1, palette)
        return if (a != null && b != null) colorToHex(lerpColor(a, b, k)) else Skip
    }
    val a = v0 as Double
    val b = v1 as Double
    return a + (b - a) * k
}

/**
 * One repeating wave, -1..1 except `pulse` (0..1, a quick blink-style spike for `duty` of the period).
 * `phase` is in periods (0.25 = a quarter period later).
 */
fun waveShape(shape: String, x: Double, duty: Double = 0.1): Double {
    val f = x - floor(x)
    return when (shape) {
        "triangle" -> 1 - 4 * abs(f - 0.5)
        "square" -> if (f < 0.5) 1.0 else -1.0
        "saw" -> 2 * f - 1
        "pulse" -> if (f < duty) sin(PI * (f / duty)) else 0.0
        else -> sin(2 * PI * f)
    }
}

fun sampleWave(wave: Obj, t: Double, level: Double = 0.0): Double {
    val raw = waveShape((wave["shape"] as? String) ?: "sin", t / (wave["period"] as Double) + (num(wave["phase"]) ?: 0.0), num(wave["duty"]) ?: 0.1)
    var amp = num(wave["amp"]) ?: 1.0
    if (wave["by"] == "level") amp *= level.coerceIn(0.0, 1.0)
    else if (wave["by"] == "inverseLevel") amp *= 1 - level.coerceIn(0.0, 1.0)
    // Waves combine like binds: added to x/y/rotate, multiplied into scale/opacity.
    val neutral = if ((wave["prop"] as String) in MULTIPLICATIVE_PROPS) 1.0 else 0.0
    return (num(wave["offset"]) ?: neutral) + amp * raw
}

private fun mapBind(bind: Obj, input: Double): Double {
    val from = bind["from"] as List<*>
    val to = bind["to"] as List<*>
    val f0 = from[0] as Double; val f1 = from[1] as Double
    val t0 = to[0] as Double; val t1 = to[1] as Double
    var k = (input - f0) / (f1 - f0)
    if (bind["clamp"] != false) k = k.coerceIn(0.0, 1.0)
    return t0 + (t1 - t0) * k
}

private fun setProp(p: Props, prop: String, value: Any?) {
    if (prop == "scale") {
        p["scaleX"] = value
        p["scaleY"] = value
    } else {
        p[prop] = value
    }
}

private fun mul(p: Props, key: String, v: Double) { p[key] = ((p[key] as? Double) ?: 0.0) * v }

private fun bindProp(p: Props, prop: String, value: Double) {
    if (prop in ADDITIVE_PROPS) p[prop] = ((p[prop] as? Double) ?: 0.0) + value
    else if (prop == "scale") { mul(p, "scaleX", value); mul(p, "scaleY", value) }
    else if (prop in MULTIPLICATIVE_PROPS) mul(p, prop, value)
    else p[prop] = value
}

private fun baseProps(layer: CharLayer): Props {
    val raw = layer.raw
    val p = Props()
    for ((k, v) in raw) if (k != "children" && k != "id" && k != "scale") p[k] = v
    val scale = raw["scale"]
    val sx: Double
    val sy: Double
    if (scale is List<*> && scale.size == 2) { sx = scale[0] as Double; sy = scale[1] as Double }
    else { val s = num(scale) ?: 1.0; sx = s; sy = s }
    p["x"] = num(raw["x"]) ?: 0.0
    p["y"] = num(raw["y"]) ?: 0.0
    p["rotate"] = num(raw["rotate"]) ?: 0.0
    p["scaleX"] = sx
    p["scaleY"] = sy
    p["opacity"] = num(raw["opacity"]) ?: 1.0
    p["visible"] = (raw["visible"] as? Boolean) ?: true
    p["blend"] = (raw["blend"] as? String) ?: "normal"
    p["pivot"] = layer.pivot
    return p
}

private fun evaluateLayer(
    layer: CharLayer, state: Obj, tracks: List<Obj>, waves: List<Obj>, binds: List<Obj>, t: Double, level: Double, palette: Map<String, String>,
): Props {
    val p = baseProps(layer)
    val overrides = (state["set"] as? Map<*, *>)?.get(layer.id) as? Map<*, *>
    if (overrides != null) for ((prop, value) in overrides) setProp(p, prop as String, value)

    for (track in tracks) {
        val value = sampleTrack(track, t, palette)
        if (value !== Skip) setProp(p, track["prop"] as String, value)
    }
    for (wave in waves) bindProp(p, wave["prop"] as String, sampleWave(wave, t, level))
    for (bind in binds) bindProp(p, bind["prop"] as String, mapBind(bind, if (bind["input"] == "level") level else t))

    p["opacity"] = ((p["opacity"] as? Double) ?: 1.0).coerceIn(0.0, 1.0)
    if (layer.type == "image" || layer.type == "pixels") p["frame"] = max(0.0, floor((p["frame"] as? Double) ?: 0.0))
    for (key in COLOR_PROPS) if (p.containsKey(key)) p[key] = resolvePaint(p[key], palette)
    if (p.containsKey("tint")) p["tint"] = resolveColor(p["tint"], palette)
    val colors = p["colors"]
    if (colors is Map<*, *>) {
        val out = LinkedHashMap<String, Any?>()
        for ((k, v) in colors) out[k as String] = resolveColor(v, palette)
        p["colors"] = out
    }
    return p
}

/**
 * Resolves every layer for one moment. Pure: same input, same output. Order of application: the layer definition,
 * then the state's `set`, then its tracks, waves and binds. Each layer's props are its own (local) values; parents'
 * transforms are applied by the renderer.
 */
fun evaluateCharacter(
    def: CharacterDef, stateName: String, t: Double, level: Double = 0.0, palette: Map<String, String> = def.palette,
): LinkedHashMap<String, Props> {
    val state = (def.states[resolveState(def, stateName)] as? Map<*, *>)?.let { asObj(it) } ?: emptyMap()
    fun group(key: String): Map<String, List<Obj>> {
        val m = HashMap<String, MutableList<Obj>>()
        for (e in state[key] as? List<*> ?: emptyList<Any?>()) {
            val o = asObj(e)
            m.getOrPut(o["layer"] as String) { ArrayList() }.add(o)
        }
        return m
    }
    val tracks = group("tracks")
    val waves = group("waves")
    val binds = group("bind")
    val out = LinkedHashMap<String, Props>()
    fun walk(layers: List<CharLayer>) {
        for (layer in layers) {
            out[layer.id] = evaluateLayer(
                layer, state, tracks[layer.id] ?: emptyList(), waves[layer.id] ?: emptyList(), binds[layer.id] ?: emptyList(), t, level, palette,
            )
            walk(layer.children)
        }
    }
    walk(def.layers)
    return out
}

/** Cross-fade between two [evaluateCharacter] results; k=0 is all [a], k=1 all [b]. Numbers and colors blend, everything else switches halfway. */
fun mixResolved(a: Map<String, Props>, b: Map<String, Props>, k: Double): LinkedHashMap<String, Props> {
    val out = LinkedHashMap<String, Props>()
    for ((id, pb) in b) {
        val pa = a[id]
        out[id] = if (pa == null || k >= 1) pb else if (k <= 0) pa else mixProps(pa, pb, k)
    }
    return out
}

private fun mixProps(pa: Props, pb: Props, k: Double): Props {
    val out = Props(pb)
    for (key in pb.keys) {
        if (!pa.containsKey(key)) continue
        val va = pa[key]
        val vb = pb[key]
        if (key != "frame" && va is Double && vb is Double && va.isFinite() && vb.isFinite()) out[key] = va + (vb - va) * k
        else if ((key == "fill" || key == "stroke" || key == "tint") && va is String && vb is String && parseColor(va) != null && parseColor(vb) != null) {
            out[key] = colorToHex(lerpColor(parseColor(va)!!, parseColor(vb)!!, k))
        } else out[key] = if (k < 0.5) va else vb
    }
    return out
}

/** How long a state change cross-fades when the new state has no `transition`. */
const val DEFAULT_TRANSITION = 0.2

/**
 * Plays a character: remembers the state it is in and the one it came from, and cross-fades between them for the new
 * state's `transition` seconds, like the SDK previewer. Times are in seconds on any steady clock.
 */
class CharacterPlayer(val def: CharacterDef) {
    private var current = ""
    private var currentStart = 0.0
    private var previous: String? = null
    private var previousStart = 0.0

    fun frame(state: String, now: Double, level: Double, palette: Map<String, String> = def.palette): Map<String, Props> {
        if (state != current) {
            if (current.isNotEmpty()) { previous = current; previousStart = currentStart }
            current = state
            currentStart = now
        }
        val t = now - currentStart
        val props = evaluateCharacter(def, current, t, level, palette)
        val before = previous ?: return props
        val seconds = num((def.states[current] as? Map<*, *>)?.get("transition")) ?: DEFAULT_TRANSITION
        val k = if (seconds > 0) t / seconds else 1.0
        if (k >= 1) { previous = null; return props }
        return mixResolved(evaluateCharacter(def, before, now - previousStart, level, palette), props, k)
    }
}
