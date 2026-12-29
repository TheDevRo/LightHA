package home.kiosk

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import kotlin.math.roundToInt
import org.json.JSONObject

/** One set of background shades. Text stays white on all of them; [textDim] is the secondary text. */
data class ThemePalette(val name: String, val bg: Color, val card: Color, val chip: Color, val textDim: Color)

/** Settings → Appearance → Background. The first is the original look. */
val PALETTES = listOf(
    ThemePalette("Graphite", Color(0xFF0E0F12), Color(0xFF17191E), Color(0xFF262930), Color(0xFF8A8F98)),
    ThemePalette("Black", Color(0xFF000000), Color(0xFF101113), Color(0xFF1F2125), Color(0xFF8A8F98)),
    ThemePalette("Slate", Color(0xFF0F141B), Color(0xFF18202A), Color(0xFF25303D), Color(0xFF8C99AA)),
    ThemePalette("Warm", Color(0xFF13110F), Color(0xFF1D1A17), Color(0xFF2D2824), Color(0xFF9C948B)),
)

/** Settings → Appearance → Accent: active tiles, selected chips, switches, primary buttons. The first is the original. */
val ACCENTS = listOf(
    "Amber" to Color(0xFFFFB74D),
    "Blue" to Color(0xFF64B5F6),
    "Teal" to Color(0xFF4DD0C4),
    "Green" to Color(0xFF81C784),
    "Purple" to Color(0xFFB39DDB),
    "Pink" to Color(0xFFF48FB1),
)

fun paletteAt(i: Int) = PALETTES.getOrElse(i) { PALETTES[0] }
fun accentAt(i: Int) = ACCENTS.getOrElse(i) { ACCENTS[0] }.second

/**
 * The tablet's settings, for the colour getters in Tiles.kt. Set once in MainActivity.onCreate; null (unit tests)
 * means the default colours. The getters read Compose state, so changing a colour in Settings redraws everything.
 */
var themeSettings: Settings? = null

// ---- Home Assistant themes (Settings → Appearance → Use Home Assistant theme) ----

/** Theme colours as ARGB ints; null = the theme doesn't set it (or only in a form we can't read), keep the palette's. */
data class HaColors(val accent: Int?, val bg: Int?, val card: Int?, val textDim: Int?)

/** The themes HA sent (name → css variables) and its default; empty until loaded. */
var haThemes by mutableStateOf<Map<String, JSONObject>>(emptyMap())
var haDefaultTheme by mutableStateOf("")
/** The colours of the theme in use, or null when the setting is off. Recomputed by [refreshHaColors], not per frame. */
var haColors by mutableStateOf<HaColors?>(null)

fun refreshHaColors(s: Settings) {
    haColors = if (s.useHaTheme) haThemes[s.haThemeName.ifEmpty { haDefaultTheme }]?.let(::haColorsOf) else null
}

/** `frontend/get_themes` reply → [haThemes] and [haDefaultTheme]. */
fun loadHaThemes(reply: JSONObject) {
    val t = reply.optJSONObject("themes") ?: JSONObject()
    haThemes = t.keys().asSequence().mapNotNull { k -> t.optJSONObject(k)?.let { k to it } }.toMap()
    haDefaultTheme = reply.text("default_theme")
}

/** A CSS colour: #rgb, #rrggbb, #rrggbbaa, rgb() or rgba() as ARGB; null for var(), names and anything else. */
fun parseCssColor(s: String?): Int? {
    val v = s?.trim()?.lowercase() ?: return null
    Regex("#([0-9a-f]{3}|[0-9a-f]{6}|[0-9a-f]{8})").matchEntire(v)?.let { m ->
        val h = m.groupValues[1].let { if (it.length == 3) it.map { c -> "$c$c" }.joinToString("") else it }
        val rgb = h.substring(0, 6).toInt(16)
        val a = if (h.length == 8) h.substring(6).toInt(16) else 255
        return (a shl 24) or rgb
    }
    val m = Regex("rgba?\\(\\s*(\\d{1,3})[,\\s]+(\\d{1,3})[,\\s]+(\\d{1,3})(?:[,\\s/]+([\\d.]+%?))?\\s*\\)").matchEntire(v) ?: return null
    val (r, g, b) = m.groupValues.drop(1).take(3).map { it.toInt() }
    if (maxOf(r, g, b) > 255) return null
    val a = m.groupValues[4].let { if (it.endsWith("%")) it.dropLast(1).toDoubleOrNull()?.div(100) else it.toDoubleOrNull() ?: 1.0 } ?: return null
    return ((a.coerceIn(0.0, 1.0) * 255).roundToInt() shl 24) or (r shl 16) or (g shl 8) or b
}

/**
 * The colours we can use from one theme. A theme's `modes.dark` block wins over its top level. A light theme
 * keeps only the accent: the app has no light mode (white text on a light card would vanish).
 */
fun haColorsOf(theme: JSONObject): HaColors {
    val dark = theme.optJSONObject("modes")?.optJSONObject("dark")
    fun get(vararg keys: String) = keys.firstNotNullOfOrNull { k -> parseCssColor(dark?.text(k)) ?: parseCssColor(theme.text(k)) }
    val bg = get("primary-background-color")
    val card = get("card-background-color", "ha-card-background")
    val ref = bg ?: card
    val light = ref != null && (0.299 * (ref shr 16 and 255) + 0.587 * (ref shr 8 and 255) + 0.114 * (ref and 255)) > 128
    return HaColors(
        accent = get("primary-color", "accent-color"),
        bg = bg.takeUnless { light }, card = card.takeUnless { light },
        textDim = get("secondary-text-color").takeUnless { light },
    )
}
