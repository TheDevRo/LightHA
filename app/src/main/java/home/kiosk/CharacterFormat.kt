package home.kiosk

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.floor

/*
 * Custom character format (sdk/FORMAT.md): plain-data model and validation.
 *
 * This is a port of sdk/lib/character.js, function for function. A parsed character.json is held as plain values the
 * way JavaScript sees it (Map for objects, List for arrays, Double for every number, String, Boolean, null), so the
 * checks below read like the reference. Pure Kotlin (org.json only to read text), so it runs in JVM tests.
 */

object CharacterLimits {
    const val JSON_BYTES = 1024 * 1024
    const val ZIP_BYTES = 8 * 1024 * 1024
    const val ZIP_ENTRIES = 64
    const val PNG_BYTES = 4 * 1024 * 1024
    const val PNG_SIDE = 2048
    const val ASSETS = 32
    const val LAYERS = 300
    const val LAYERS_WARN = 150
    const val GROUP_DEPTH = 8
    const val TRACKS_PER_STATE = 200
    const val KEYS_PER_TRACK = 64
    const val PIXEL_SIDE = 256
    const val PIXEL_FRAMES = 64
    const val PATH_CHARS = 20000
    const val CANVAS_MIN = 16
    const val CANVAS_MAX = 2048
    /** Characters that can be installed at once. */
    const val INSTALLED = 20
}

val CHARACTER_STATE_NAMES = listOf("idle", "listening", "thinking", "speaking", "error")
val CHARACTER_LAYER_TYPES = listOf("group", "rect", "circle", "ellipse", "path", "polygon", "text", "image", "pixels")
private val BLENDS = listOf("normal", "add", "screen", "multiply")
private val EASES = listOf("linear", "in", "out", "inOut", "step")
private val PROPS = listOf("x", "y", "rotate", "scale", "scaleX", "scaleY", "opacity", "frame", "fill", "stroke", "visible", "r", "w", "h", "rx", "ry")
private val INPUTS = listOf("level", "time")
private val WAVE_SHAPES = listOf("sin", "triangle", "square", "saw", "pulse")
private val WAVE_MODULATORS = listOf("level", "inverseLevel")

internal val COLOR_PROPS = listOf("fill", "stroke")
internal val STEPPED_PROPS = listOf("frame", "visible")
internal val ADDITIVE_PROPS = listOf("x", "y", "rotate")
internal val MULTIPLICATIVE_PROPS = listOf("scale", "scaleX", "scaleY", "opacity")
private val BINDABLE_PROPS = PROPS.filter { it !in COLOR_PROPS && it != "visible" }

private val TOP_KEYS = listOf("format", "version", "name", "author", "description", "license", "canvas", "palette", "assets", "layers", "states")
private val COMMON_LAYER_KEYS = listOf("id", "type", "x", "y", "rotate", "scale", "pivot", "opacity", "visible", "blend")
private val TYPE_KEYS = mapOf(
    "group" to listOf("children"),
    "rect" to listOf("w", "h", "r", "fill", "stroke", "strokeWidth"),
    "circle" to listOf("cx", "cy", "r", "fill", "stroke", "strokeWidth"),
    "ellipse" to listOf("cx", "cy", "rx", "ry", "fill", "stroke", "strokeWidth"),
    "path" to listOf("d", "fill", "stroke", "strokeWidth", "lineCap"),
    "polygon" to listOf("points", "fill", "stroke", "strokeWidth"),
    "text" to listOf("text", "size", "fill", "align", "weight"),
    "image" to listOf("asset", "w", "h", "frame", "pixelated", "tint"),
    "pixels" to listOf("grid", "frames", "colors", "pixel", "frame"),
)
private val STATE_KEYS = listOf("tracks", "waves", "bind", "set", "transition")

private val HEX_RE = Regex("#([0-9a-fA-F]{6})([0-9a-fA-F]{2})?")
private val SLOT_RE = Regex("[A-Za-z][A-Za-z0-9_-]{0,31}")
private val PNG_EXT = Regex(".*\\.[pP][nN][gG]")
private val SCHEME_RE = Regex("[a-zA-Z][a-zA-Z0-9+.-]*:.*", RegexOption.DOT_MATCHES_ALL)

typealias Obj = Map<String, Any?>

/** JavaScript's `undefined`: a key that is not there (as opposed to a JSON null). */
object Undef

/** A problem found in a character: [path] is a JSON pointer into character.json ("" = the whole file). */
class CharacterIssue(val path: String, val message: String) {
    override fun toString() = if (path.isEmpty()) message else "$path $message"
}

class CharacterCheck(val errors: List<CharacterIssue>, val warnings: List<CharacterIssue>) {
    val ok get() = errors.isEmpty()
}

/** A PNG inside a package: its size from the header and the size of the file. */
class PngInfo(val width: Int, val height: Int, val bytes: Int)

// ------------------------------------------------------------------ plain values

/** org.json values as plain Kotlin ones: every number a Double, null for JSON null. */
fun toPlain(v: Any?, depth: Int = 0): Any? {
    if (depth > 64) throw IllegalArgumentException("nested too deeply")
    return when (v) {
        null -> null
        JSONObject.NULL -> null
        is JSONObject -> {
            val m = LinkedHashMap<String, Any?>()
            val it = v.keys()
            while (it.hasNext()) {
                val k = it.next()
                m[k] = toPlain(v.get(k), depth + 1)
            }
            m
        }
        is JSONArray -> (0 until v.length()).map { toPlain(v.get(it), depth + 1) }
        is Number -> v.toDouble()
        is Boolean -> v
        is String -> v
        else -> v.toString()
    }
}

/** Parses JSON text strictly (nothing after the value, JSON null kept) into plain values. Throws IllegalArgumentException. */
fun parseCharacterJson(text: String): Any? {
    try {
        val tok = org.json.JSONTokener(text)
        val v = tok.nextValue()
        while (tok.more()) {
            if (!tok.next().isWhitespace()) throw IllegalArgumentException("unexpected text after the JSON value")
        }
        return toPlain(v)
    } catch (e: IllegalArgumentException) {
        throw e
    } catch (e: org.json.JSONException) {
        throw IllegalArgumentException(e.message ?: "invalid JSON")
    } catch (e: StackOverflowError) {
        throw IllegalArgumentException("nested too deeply")
    }
}

internal fun isNum(v: Any?) = v is Double && v.isFinite()

@Suppress("UNCHECKED_CAST")
internal fun asObj(v: Any?): Obj = v as Obj

internal fun Obj.at(k: String): Any? = if (containsKey(k)) this[k] else Undef

internal fun num(v: Any?): Double? = v as? Double

internal fun inList(list: List<String>, v: Any?) = v is String && v in list

private fun esc(key: String) = key.replace("~", "~0").replace("/", "~1")

internal fun numStr(d: Double): String = when {
    d.isNaN() -> "NaN"
    d == Double.POSITIVE_INFINITY -> "Infinity"
    d == Double.NEGATIVE_INFINITY -> "-Infinity"
    d == floor(d) && abs(d) < 1e15 -> d.toLong().toString()
    else -> d.toString()
}

/** How JavaScript would print [v] inside a template string. */
internal fun js(v: Any?): String = when (v) {
    Undef -> "undefined"
    null -> "null"
    is Double -> numStr(v)
    is String -> v
    is List<*> -> v.joinToString(",") { if (it == null) "" else js(it) }
    is Map<*, *> -> "[object Object]"
    else -> v.toString()
}

// ------------------------------------------------------------------ colors

class Rgba(val r: Double, val g: Double, val b: Double, val a: Double)

/** "#rrggbb", "#rrggbbaa" or "@slot" to a color (r,g,b 0-255, a 0-1), or null. A palette entry must itself be a literal. */
fun parseColor(value: Any?, palette: Map<String, String> = emptyMap()): Rgba? {
    if (value !is String) return null
    if (value.startsWith("@")) {
        val literal = palette[value.substring(1)]
        return if (literal != null && !literal.startsWith("@")) parseColor(literal) else null
    }
    val m = HEX_RE.matchEntire(value) ?: return null
    val rgb = m.groupValues[1]
    val alpha = m.groupValues[2]
    return Rgba(
        rgb.substring(0, 2).toInt(16).toDouble(), rgb.substring(2, 4).toInt(16).toDouble(), rgb.substring(4, 6).toInt(16).toDouble(),
        if (alpha.isNotEmpty()) alpha.toInt(16) / 255.0 else 1.0,
    )
}

private fun hex2(n: Double): String = floor(n.coerceIn(0.0, 255.0) + 0.5).toInt().toString(16).padStart(2, '0')

fun colorToHex(c: Rgba): String = "#" + hex2(c.r) + hex2(c.g) + hex2(c.b) + (if (c.a < 1) hex2(c.a * 255) else "")

fun lerpColor(a: Rgba, b: Rgba, k: Double) =
    Rgba(a.r + (b.r - a.r) * k, a.g + (b.g - a.g) * k, a.b + (b.b - a.b) * k, a.a + (b.a - a.a) * k)

// ------------------------------------------------------------------ validation

private class Ctx(val files: Map<String, PngInfo>?) {
    val errors = ArrayList<CharacterIssue>()
    val warnings = ArrayList<CharacterIssue>()
    val palette = LinkedHashMap<String, String>()
    val used = HashSet<String>()
    val layers = HashMap<String, Any?>()
    val assets = HashMap<String, Any?>()
    var layerCount = 0
    val touched = HashSet<String>()

    fun err(path: String, message: String) { errors.add(CharacterIssue(path, message)) }
    fun warn(path: String, message: String) { warnings.add(CharacterIssue(path, message)) }
}

/** Checks a parsed character.json (see [parseCharacterJson]); [files] (package path to PNG info) lets image assets be checked too. */
fun validateCharacter(obj: Any?, files: Map<String, PngInfo>? = null): CharacterCheck {
    val c = Ctx(files)
    if (obj !is Map<*, *>) {
        c.err("", "character.json must be a JSON object")
        return CharacterCheck(c.errors, c.warnings)
    }
    val o = asObj(obj)
    for (key in o.keys) if (key !in TOP_KEYS) c.warn("/${esc(key)}", "unknown property '$key' (ignored)")
    if (o.at("format") != "lightha-character") c.err("/format", "must be 'lightha-character'")
    if (o.at("version") != 1.0) c.err("/version", "must be 1")
    checkString(c, o, "name", "", required = true, max = 64)
    for (key in listOf("author", "description", "license")) checkString(c, o, key, "", max = 2000)

    checkCanvas(c, o.at("canvas"))
    checkPalette(c, o.at("palette"))
    checkAssets(c, o.at("assets"))

    val layers = o.at("layers")
    if (layers !is List<*>) {
        c.err("/layers", "must be an array of layers")
    } else {
        checkLayers(c, layers, "/layers", 1)
        if (c.layerCount > CharacterLimits.LAYERS) c.err("/layers", "too many layers: ${c.layerCount} (max ${CharacterLimits.LAYERS})")
        else if (c.layerCount > CharacterLimits.LAYERS_WARN) c.warn("/layers", "${c.layerCount} layers may be slow on older tablets")
    }

    checkStates(c, o.at("states"))

    for (slot in c.palette.keys) if (slot !in c.used) c.warn("/palette/${esc(slot)}", "palette slot '$slot' is never used")
    warnHiddenLayers(c, layers, "/layers")
    return CharacterCheck(c.errors, c.warnings)
}

private fun checkString(c: Ctx, o: Obj, key: String, path: String, required: Boolean = false, max: Int = Int.MAX_VALUE) {
    val v = o.at(key)
    if (v === Undef) {
        if (required) c.err("$path/$key", "is required")
        return
    }
    if (v !is String) c.err("$path/$key", "must be a string")
    else if (required && v.trim().isEmpty()) c.err("$path/$key", "must not be empty")
    else if (v.length > max) c.err("$path/$key", "too long (max $max characters)")
}

private fun checkNum(
    c: Ctx, o: Obj, key: String, path: String,
    min: Double = Double.NEGATIVE_INFINITY, max: Double = Double.POSITIVE_INFINITY,
    int: Boolean = false, required: Boolean = false, above: Double? = null,
) {
    val v = o.at(key)
    val p = "$path/$key"
    if (v === Undef) {
        if (required) c.err(p, "is required")
        return
    }
    if (!isNum(v)) { c.err(p, "must be a number"); return }
    val d = v as Double
    if (int && d != floor(d)) c.err(p, "must be a whole number")
    else if (d < min || d > max) c.err(p, "must be between ${numStr(min)} and ${numStr(max)}")
    else if (above != null && d <= above) c.err(p, "must be greater than ${numStr(above)}")
}

private fun checkBool(c: Ctx, o: Obj, key: String, path: String) {
    val v = o.at(key)
    if (v !== Undef && v !is Boolean) c.err("$path/$key", "must be true or false")
}

private fun checkEnum(c: Ctx, o: Obj, key: String, path: String, allowed: List<String>) {
    val v = o.at(key)
    if (v !== Undef && !inList(allowed, v)) c.err("$path/$key", "must be one of: ${allowed.joinToString(", ")}")
}

private fun checkPair(c: Ctx, v: Any?, path: String, what: String) {
    if (v !is List<*> || v.size != 2 || !v.all { isNum(it) }) c.err(path, "$what must be two numbers [a, b]")
}

private fun checkColor(c: Ctx, v: Any?, path: String) {
    if (v !is String) {
        c.err(path, "color must be a string like \"#rrggbb\", \"#rrggbbaa\" or \"@slot\"")
    } else if (v.startsWith("@")) {
        val slot = v.substring(1)
        if (c.palette.containsKey(slot)) c.used.add(slot) else c.err(path, "unknown palette slot '$slot'")
    } else if (!HEX_RE.matches(v)) {
        c.err(path, "invalid color '$v' (use \"#rrggbb\", \"#rrggbbaa\" or \"@slot\")")
    }
}

private fun checkPaint(c: Ctx, v: Any?, path: String) {
    if (v !is Map<*, *>) { checkColor(c, v, path); return }
    val m = asObj(v)
    val kinds = listOf("linear", "radial").filter { m.containsKey(it) }
    if (kinds.size != 1) { c.err(path, "gradient needs exactly one of \"linear\" or \"radial\""); return }
    val kind = kinds[0]
    val want = if (kind == "linear") 4 else 3
    val geometry = m[kind]
    if (geometry !is List<*> || geometry.size != want || !geometry.all { isNum(it) }) c.err("$path/$kind", "must be $want numbers")
    val stops = m.at("stops")
    if (stops !is List<*> || stops.size < 2) { c.err("$path/stops", "needs at least two stops [offset, color]"); return }
    stops.forEachIndexed { i, s ->
        val offset = (s as? List<*>)?.getOrNull(0) as? Double
        if (s !is List<*> || s.size != 2 || offset == null || !offset.isFinite() || offset < 0 || offset > 1) {
            c.err("$path/stops/$i", "must be [offset 0-1, color]")
        } else {
            checkColor(c, s[1], "$path/stops/$i/1")
        }
    }
}

private fun checkCanvas(c: Ctx, v: Any?) {
    if (v !is Map<*, *>) { c.err("/canvas", "must be an object with width and height"); return }
    for (k in listOf("width", "height")) {
        checkNum(c, asObj(v), k, "/canvas", min = CharacterLimits.CANVAS_MIN.toDouble(), max = CharacterLimits.CANVAS_MAX.toDouble(), required = true, int = true)
    }
}

private fun checkPalette(c: Ctx, p: Any?) {
    if (p === Undef) return
    if (p !is Map<*, *>) { c.err("/palette", "must be an object of slot name -> color"); return }
    for ((slotAny, value) in p) {
        val slot = slotAny as String
        val path = "/palette/${esc(slot)}"
        if (!SLOT_RE.matches(slot)) c.err(path, "slot names are letters, digits, - and _ (start with a letter, max 32)")
        if (value !is String || !HEX_RE.matches(value)) c.err(path, "must be a literal color \"#rrggbb\" or \"#rrggbbaa\"")
        else c.palette[slot] = value
    }
}

/** A src must stay inside the package: relative, no "..", no URL, and a .png. */
private fun checkSrc(c: Ctx, src: Any?, path: String) {
    if (src !is String || src.isEmpty()) { c.err(path, "must be a relative path string"); return }
    if (src.contains("://") || SCHEME_RE.matches(src)) { c.err(path, "URLs are not allowed; use a path inside the zip"); return }
    if (src.startsWith("/") || src.contains("\\")) { c.err(path, "must be a relative path with forward slashes"); return }
    if (src.split("/").any { it == ".." || it == "" || it == "." }) { c.err(path, "must not contain '..' or empty segments"); return }
    if (!PNG_EXT.matches(src)) c.err(path, "must be a .png file")
}

private fun checkAssets(c: Ctx, assets: Any?) {
    if (assets === Undef) return
    if (assets !is Map<*, *>) { c.err("/assets", "must be an object of name -> {src}"); return }
    val all = asObj(assets)
    val names = all.keys.toList()
    if (names.size > CharacterLimits.ASSETS) c.err("/assets", "too many assets: ${names.size} (max ${CharacterLimits.ASSETS})")
    for (name in names) {
        val a = all[name]
        val path = "/assets/${esc(name)}"
        if (a !is Map<*, *>) { c.err(path, "must be an object with a src"); continue }
        val ao = asObj(a)
        checkSrc(c, ao.at("src"), "$path/src")
        checkNum(c, ao, "frameWidth", path, min = 1.0, int = true)
        checkNum(c, ao, "frameHeight", path, min = 1.0, int = true)
        if ((ao.at("frameWidth") === Undef) != (ao.at("frameHeight") === Undef)) c.err(path, "frameWidth and frameHeight go together")
        for (key in ao.keys) {
            if (key !in listOf("src", "frameWidth", "frameHeight")) c.warn("$path/${esc(key)}", "unknown property '$key' (ignored)")
        }
        c.assets[name] = ao
        if (c.files != null && ao.at("src") is String) checkAssetFile(c, ao, path)
    }
}

private fun checkAssetFile(c: Ctx, a: Obj, path: String) {
    val src = a["src"] as String
    val f = c.files!![src]
    if (f == null) { c.err("$path/src", "file '$src' is not in the zip"); return }
    if (f.bytes > CharacterLimits.PNG_BYTES) c.err("$path/src", "PNG is larger than ${CharacterLimits.PNG_BYTES / 1024 / 1024} MB")
    if (f.width > CharacterLimits.PNG_SIDE || f.height > CharacterLimits.PNG_SIDE) {
        c.err("$path/src", "PNG is ${f.width}x${f.height}; the maximum is ${CharacterLimits.PNG_SIDE}x${CharacterLimits.PNG_SIDE}")
    }
    val fw = a["frameWidth"]
    if (isNum(fw) && ((fw as Double) > f.width || ((a["frameHeight"] as? Double) ?: 0.0) > f.height)) {
        c.err(path, "frame size is larger than the image")
    }
}

private fun checkLayers(c: Ctx, layers: List<*>, path: String, depth: Int) {
    layers.forEachIndexed { i, layer -> checkLayer(c, layer, "$path/$i", depth) }
}

private fun checkLayer(c: Ctx, layerAny: Any?, path: String, depth: Int) {
    c.layerCount++
    if (layerAny !is Map<*, *>) { c.err(path, "a layer must be an object"); return }
    val layer = asObj(layerAny)

    val id = layer.at("id")
    if (id !is String || id.isEmpty()) {
        c.err("$path/id", "is required (a unique name)")
    } else if (c.layers.containsKey(id)) {
        c.err("$path/id", "duplicate layer id '$id'")
    } else {
        c.layers[id] = layer.at("type")
    }

    val type = layer.at("type")
    if (!inList(CHARACTER_LAYER_TYPES, type)) {
        c.err("$path/type", "unknown layer type '${js(type)}' (use: ${CHARACTER_LAYER_TYPES.joinToString(", ")})")
        return
    }
    type as String
    val allowed = COMMON_LAYER_KEYS + TYPE_KEYS.getValue(type)
    for (key in layer.keys) if (key !in allowed) c.warn("$path/${esc(key)}", "unknown property '$key' for $type (ignored)")

    checkNum(c, layer, "x", path)
    checkNum(c, layer, "y", path)
    checkNum(c, layer, "rotate", path)
    checkNum(c, layer, "opacity", path, min = 0.0, max = 1.0)
    checkBool(c, layer, "visible", path)
    checkEnum(c, layer, "blend", path, BLENDS)
    val scale = layer.at("scale")
    if (scale !== Undef && !isNum(scale)) checkPair(c, scale, "$path/scale", "scale")
    val pivot = layer.at("pivot")
    if (pivot !== Undef) checkPair(c, pivot, "$path/pivot", "pivot")

    fun shape() {
        val fill = layer.at("fill")
        if (fill !== Undef) checkPaint(c, fill, "$path/fill")
        val stroke = layer.at("stroke")
        if (stroke !== Undef) checkPaint(c, stroke, "$path/stroke")
        checkNum(c, layer, "strokeWidth", path, min = 0.0)
    }

    when (type) {
        "group" -> {
            val children = layer.at("children")
            if (children !is List<*>) c.err("$path/children", "must be an array of layers")
            else if (depth >= CharacterLimits.GROUP_DEPTH) c.err("$path/children", "groups are nested too deep (max ${CharacterLimits.GROUP_DEPTH})")
            else checkLayers(c, children, "$path/children", depth + 1)
        }
        "rect" -> {
            checkNum(c, layer, "w", path, required = true, min = 0.0)
            checkNum(c, layer, "h", path, required = true, min = 0.0)
            checkNum(c, layer, "r", path, min = 0.0)
            shape()
        }
        "circle" -> {
            checkNum(c, layer, "cx", path, required = true)
            checkNum(c, layer, "cy", path, required = true)
            checkNum(c, layer, "r", path, required = true, min = 0.0)
            shape()
        }
        "ellipse" -> {
            for (k in listOf("cx", "cy")) checkNum(c, layer, k, path, required = true)
            for (k in listOf("rx", "ry")) checkNum(c, layer, k, path, required = true, min = 0.0)
            shape()
        }
        "path" -> {
            val d = layer.at("d")
            if (d !is String) c.err("$path/d", "is required (SVG path data)")
            else if (d.length > CharacterLimits.PATH_CHARS) c.err("$path/d", "path data is longer than ${CharacterLimits.PATH_CHARS} characters")
            else {
                val parsed = parsePathData(d)
                if (!parsed.ok) c.err("$path/d", parsed.error ?: "invalid path data")
            }
            checkEnum(c, layer, "lineCap", path, listOf("round", "butt", "square"))
            shape()
        }
        "polygon" -> {
            val points = layer.at("points")
            if (points !is List<*> || points.size < 3) c.err("$path/points", "needs at least 3 points [[x, y], ...]")
            else points.forEachIndexed { i, p -> checkPair(c, p, "$path/points/$i", "point") }
            shape()
        }
        "text" -> {
            checkString(c, layer, "text", path, required = true, max = 200)
            checkNum(c, layer, "size", path, required = true, above = 0.0)
            checkEnum(c, layer, "align", path, listOf("start", "middle", "end"))
            checkEnum(c, layer, "weight", path, listOf("normal", "bold"))
            val fill = layer.at("fill")
            if (fill !== Undef) checkPaint(c, fill, "$path/fill")
        }
        "image" -> {
            val asset = layer.at("asset")
            if (asset !is String) c.err("$path/asset", "is required (an asset name)")
            else if (!c.assets.containsKey(asset)) c.err("$path/asset", "unknown asset '$asset'")
            checkNum(c, layer, "w", path, required = true, above = 0.0)
            checkNum(c, layer, "h", path, required = true, above = 0.0)
            checkNum(c, layer, "frame", path, min = 0.0, int = true)
            checkBool(c, layer, "pixelated", path)
            val tint = layer.at("tint")
            if (tint !== Undef) checkColor(c, tint, "$path/tint")
        }
        "pixels" -> checkPixels(c, layer, path)
    }
}

private fun checkPixels(c: Ctx, layer: Obj, path: String) {
    checkNum(c, layer, "pixel", path, above = 0.0)
    checkNum(c, layer, "frame", path, min = 0.0, int = true)

    val colors = layer.at("colors")
    if (colors !is Map<*, *>) c.err("$path/colors", "is required (an object of character -> color)")
    else {
        for ((keyAny, value) in colors) {
            val key = keyAny as String
            if (key.codePointCount(0, key.length) != 1) c.err("$path/colors/${esc(key)}", "color keys must be a single character")
            else if (key == "." || key == " ") c.err("$path/colors/${esc(key)}", "'.' and ' ' are always transparent")
            checkColor(c, value, "$path/colors/${esc(key)}")
        }
    }

    val grid = layer.at("grid")
    val frames = layer.at("frames")
    if ((grid === Undef) == (frames === Undef)) { c.err(path, "use exactly one of \"grid\" or \"frames\""); return }
    val sets: List<Pair<Any?, String>>
    if (grid !== Undef) {
        sets = listOf(grid to "$path/grid")
    } else if (frames !is List<*> || frames.isEmpty()) {
        c.err("$path/frames", "must be a non-empty array of grids"); return
    } else if (frames.size > CharacterLimits.PIXEL_FRAMES) {
        c.err("$path/frames", "too many frames: ${frames.size} (max ${CharacterLimits.PIXEL_FRAMES})"); return
    } else {
        sets = frames.mapIndexed { i, rows -> rows to "$path/frames/$i" }
    }

    var width: Int? = null
    var height: Int? = null
    for ((rows, p) in sets) {
        if (rows !is List<*> || rows.isEmpty() || !rows.all { it is String }) {
            c.err(p, "must be a non-empty array of strings")
            continue
        }
        val strings = rows.map { it as String }
        fun len(s: String) = s.codePointCount(0, s.length)
        val w = len(strings[0])
        if (strings.size > CharacterLimits.PIXEL_SIDE || w > CharacterLimits.PIXEL_SIDE) {
            c.err(p, "grid is too big (max ${CharacterLimits.PIXEL_SIDE}x${CharacterLimits.PIXEL_SIDE})")
            continue
        }
        if (strings.any { len(it) != w }) c.err(p, "all rows must have the same length")
        if (width == null) {
            width = w
            height = strings.size
        } else if (w != width || strings.size != height) {
            c.err(p, "every frame must have the same size as the first")
        }
        if (colors is Map<*, *>) {
            val known = asObj(colors)
            val missing = LinkedHashSet<String>()
            for (row in strings) {
                var i = 0
                while (i < row.length) {
                    val cp = row.codePointAt(i)
                    val ch = String(Character.toChars(cp))
                    i += Character.charCount(cp)
                    if (ch != "." && ch != " " && !known.containsKey(ch)) missing.add(ch)
                }
            }
            if (missing.isNotEmpty()) c.err(p, "no color defined for: ${missing.joinToString(" ") { "'$it'" }}")
        }
    }
}

private fun checkValueForProp(c: Ctx, prop: String, value: Any?, path: String) {
    if (prop in COLOR_PROPS || prop == "tint") {
        if (prop == "fill") checkPaint(c, value, path) else checkColor(c, value, path)
        return
    }
    if (prop == "visible") {
        if (value !is Boolean) c.err(path, "must be true or false")
    } else if (!isNum(value)) {
        c.err(path, "must be a number")
    } else if (prop == "frame" && ((value as Double) < 0 || value != floor(value))) {
        c.err(path, "frame must be a whole number, 0 or more")
    }
}

private fun checkStates(c: Ctx, states: Any?) {
    if (states !is Map<*, *>) { c.err("/states", "must be an object with at least an 'idle' state"); return }
    if (!asObj(states).containsKey("idle")) c.err("/states/idle", "the 'idle' state is required")
    if (!asObj(states).containsKey("error")) c.warn("/states/error", "no 'error' state; the character will look idle on errors")

    for ((nameAny, stateAny) in states) {
        val name = nameAny as String
        val path = "/states/${esc(name)}"
        if (name !in CHARACTER_STATE_NAMES) c.warn(path, "unknown state '$name' (ignored)")
        if (stateAny !is Map<*, *>) { c.err(path, "a state must be an object"); continue }
        val state = asObj(stateAny)
        for (key in state.keys) if (key !in STATE_KEYS) c.warn("$path/${esc(key)}", "unknown property '$key' (ignored)")
        checkNum(c, state, "transition", path, min = 0.0, max = 10.0)
        if (state.containsKey("tracks")) checkTracks(c, state["tracks"], "$path/tracks")
        if (state.containsKey("waves")) checkWaves(c, state["waves"], "$path/waves")
        if (state.containsKey("bind")) checkBinds(c, state["bind"], "$path/bind")
        if (state.containsKey("set")) checkSet(c, state["set"], "$path/set")
    }
}

private fun checkLayerRef(c: Ctx, o: Obj, path: String): Boolean {
    val layer = o.at("layer")
    if (layer !is String || !c.layers.containsKey(layer)) {
        c.err("$path/layer", "unknown layer '${js(layer)}'")
        return false
    }
    return true
}

private fun checkTracks(c: Ctx, tracks: Any?, path: String) {
    if (tracks !is List<*>) { c.err(path, "must be an array"); return }
    if (tracks.size > CharacterLimits.TRACKS_PER_STATE) c.err(path, "too many tracks: ${tracks.size} (max ${CharacterLimits.TRACKS_PER_STATE})")
    tracks.forEachIndexed { i, tAny ->
        val p = "$path/$i"
        if (tAny !is Map<*, *>) { c.err(p, "a track must be an object"); return@forEachIndexed }
        val t = asObj(tAny)
        val layerOk = checkLayerRef(c, t, p)
        val prop = t.at("prop")
        val propOk = inList(PROPS, prop)
        if (!propOk) c.err("$p/prop", "unknown property '${js(prop)}' (use: ${PROPS.joinToString(", ")})")
        if (layerOk && propOk) c.touched.add("${t["layer"]}:$prop")
        checkBool(c, t, "loop", p)
        checkEnum(c, t, "ease", p, EASES)
        for (key in t.keys) if (key !in listOf("layer", "prop", "keys", "loop", "ease")) c.warn("$p/${esc(key)}", "unknown property '$key' (ignored)")
        val keys = t.at("keys")
        if (keys !is List<*> || keys.isEmpty()) { c.err("$p/keys", "needs at least one key [time, value]"); return@forEachIndexed }
        if (keys.size > CharacterLimits.KEYS_PER_TRACK) { c.err("$p/keys", "too many keys: ${keys.size} (max ${CharacterLimits.KEYS_PER_TRACK})"); return@forEachIndexed }
        var last = Double.NEGATIVE_INFINITY
        keys.forEachIndexed { j, k ->
            val kp = "$p/keys/$j"
            val time = (k as? List<*>)?.getOrNull(0) as? Double
            if (k !is List<*> || k.size != 2 || time == null || !time.isFinite() || time < 0) {
                c.err(kp, "must be [timeSeconds, value] with time 0 or more")
                return@forEachIndexed
            }
            if (time <= last) c.err(kp, "key times must be increasing")
            last = time
            if (propOk) {
                // Gradients cannot be interpolated, so tracks only take plain colors.
                if (prop in COLOR_PROPS) checkColor(c, k[1], "$kp/1") else checkValueForProp(c, prop as String, k[1], "$kp/1")
            }
        }
    }
}

private fun checkWaves(c: Ctx, waves: Any?, path: String) {
    if (waves !is List<*>) { c.err(path, "must be an array"); return }
    if (waves.size > CharacterLimits.TRACKS_PER_STATE) c.err(path, "too many waves: ${waves.size} (max ${CharacterLimits.TRACKS_PER_STATE})")
    waves.forEachIndexed { i, wAny ->
        val p = "$path/$i"
        if (wAny !is Map<*, *>) { c.err(p, "a wave must be an object"); return@forEachIndexed }
        val w = asObj(wAny)
        val layerOk = checkLayerRef(c, w, p)
        val prop = w.at("prop")
        val propOk = inList(BINDABLE_PROPS, prop)
        if (!propOk) c.err("$p/prop", "cannot wave '${js(prop)}' (use: ${BINDABLE_PROPS.joinToString(", ")})")
        if (layerOk && propOk) c.touched.add("${w["layer"]}:$prop")
        checkEnum(c, w, "shape", p, WAVE_SHAPES)
        checkNum(c, w, "period", p, required = true, above = 0.0, max = 600.0)
        checkNum(c, w, "amp", p, min = -10000.0, max = 10000.0)
        checkNum(c, w, "offset", p, min = -10000.0, max = 10000.0)
        checkNum(c, w, "phase", p, min = -1000.0, max = 1000.0)
        checkNum(c, w, "duty", p, min = 0.0, max = 1.0)
        checkEnum(c, w, "by", p, WAVE_MODULATORS)
        for (key in w.keys) {
            if (key !in listOf("layer", "prop", "shape", "period", "amp", "offset", "phase", "duty", "by")) c.warn("$p/${esc(key)}", "unknown property '$key' (ignored)")
        }
    }
}

private fun checkBinds(c: Ctx, binds: Any?, path: String) {
    if (binds !is List<*>) { c.err(path, "must be an array"); return }
    binds.forEachIndexed { i, bAny ->
        val p = "$path/$i"
        if (bAny !is Map<*, *>) { c.err(p, "a bind must be an object"); return@forEachIndexed }
        val b = asObj(bAny)
        val layerOk = checkLayerRef(c, b, p)
        val prop = b.at("prop")
        val propOk = inList(BINDABLE_PROPS, prop)
        if (!propOk) c.err("$p/prop", "cannot bind '${js(prop)}' (use: ${BINDABLE_PROPS.joinToString(", ")})")
        if (layerOk && propOk) c.touched.add("${b["layer"]}:$prop")
        val input = b.at("input")
        if (!inList(INPUTS, input)) c.err("$p/input", "unknown input '${js(input)}' (use: ${INPUTS.joinToString(", ")})")
        checkPair(c, b.at("from"), "$p/from", "from")
        checkPair(c, b.at("to"), "$p/to", "to")
        val from = b.at("from")
        if (from is List<*> && from.size >= 2 && from[0] == from[1]) c.err("$p/from", "the two values must differ")
        checkBool(c, b, "clamp", p)
        for (key in b.keys) if (key !in listOf("layer", "prop", "input", "from", "to", "clamp")) c.warn("$p/${esc(key)}", "unknown property '$key' (ignored)")
    }
}

private fun checkSet(c: Ctx, set: Any?, path: String) {
    if (set !is Map<*, *>) { c.err(path, "must be an object of layer id -> {prop: value}"); return }
    for ((idAny, props) in set) {
        val id = idAny as String
        val p = "$path/${esc(id)}"
        if (!c.layers.containsKey(id)) { c.err(p, "unknown layer '$id'"); continue }
        if (props !is Map<*, *>) { c.err(p, "must be an object of prop -> value"); continue }
        for ((propAny, value) in props) {
            val prop = propAny as String
            if (prop !in PROPS && prop != "tint") { c.err("$p/${esc(prop)}", "unknown property '$prop'"); continue }
            c.touched.add("$id:$prop")
            checkValueForProp(c, prop, value, "$p/${esc(prop)}")
        }
    }
}

private fun warnHiddenLayers(c: Ctx, layers: Any?, path: String) {
    if (layers !is List<*>) return
    layers.forEachIndexed { i, layerAny ->
        if (layerAny !is Map<*, *>) return@forEachIndexed
        val layer = asObj(layerAny)
        val p = "$path/$i"
        val id = js(layer.at("id"))
        val neverVisible = (layer["visible"] == false && !c.touched.contains("$id:visible")) ||
            (layer["opacity"] == 0.0 && !c.touched.contains("$id:opacity"))
        if (neverVisible) c.warn(p, "layer '$id' is never visible")
        val children = layer["children"]
        if (children is List<*>) warnHiddenLayers(c, children, "$p/children")
    }
}
