package home.kiosk

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject

/** One press: the service (on the entity's own domain unless [domain] says otherwise) and its data. */
data class Opt(val label: String, val service: String, val data: JSONObject? = null, val active: Boolean = false, val domain: String = "")

/** What a card feature draws. Pure data, so the mapping from HA config + entity is unit-tested. */
sealed interface Feat {
    class Buttons(val opts: List<Opt>) : Feat
    /** A mode list drawn as a dropdown ([current] is the selected label). */
    class Dropdown(val opts: List<Opt>, val current: String) : Feat
    /** [key] is the service field; [scale] converts the slider value (e.g. 0..100) to it (e.g. 0..1). */
    class Slide(val value: Double, val min: Double, val max: Double, val step: Double, val domain: String, val service: String, val key: String, val scale: Double = 1.0, val asInt: Boolean = true) : Feat {
        fun data(v: Double): JSONObject = JSONObject().put(key, if (asInt) (v / scale).toInt() else v / scale)
    }
    class Step(val value: Double, val min: Double, val max: Double, val step: Double, val domain: String, val service: String, val key: String) : Feat
    class Switch(val on: Boolean) : Feat
    class Bar(val fraction: Float, val text: String) : Feat
}

private fun human(s: String) = s.replace('_', ' ').replaceFirstChar { it.uppercase() }

private fun JSONObject.strings(key: String): List<String>? = optJSONArray(key)?.let { a -> (0 until a.length()).map { a.optString(it) } }

private fun JSONObject.num(key: String): Double? = if (has(key) && !isNull(key)) optDouble(key).takeUnless { it.isNaN() } else null

/** The card's own `modes`/`presets`/`options` list (order and subset), else everything the entity offers. */
private fun pick(all: List<String>, custom: List<String>?) = if (custom == null) all else custom.filter { it in all }

/** The controls for one `features` entry; empty when the type is unknown or the entity can't do it. */
fun featureOf(f: JSONObject, e: Entity): List<Feat> {
    val a = e.attributes
    val sf = a.optLong("supported_features")
    fun has(bit: Long) = sf and bit != 0L
    fun o(label: String, service: String, data: JSONObject? = null, active: Boolean = false, domain: String = e.domain) = Opt(label, service, data, active, domain)
    fun modes(attr: String, svc: String, field: String, cur: String, custom: String, defaultIcons: Boolean = false): List<Feat> {
        val all = pick(a.strings(attr).orEmpty(), f.strings(custom))
        if (all.isEmpty()) return emptyList()
        val opts = all.map { o(human(it), svc, JSONObject().put(field, it), it == cur) }
        val icons = if (f.has("style")) f.optString("style") == "icons" else defaultIcons
        return listOf(if (icons) Feat.Buttons(opts) else Feat.Dropdown(opts, opts.firstOrNull { it.active }?.label ?: ""))
    }
    fun list(vararg l: Opt) = if (l.isEmpty()) emptyList() else listOf<Feat>(Feat.Buttons(l.toList()))
    val type = f.optString("type")
    return when (type) {
        "toggle" -> listOf(Feat.Switch(e.state == "on"))
        "light-brightness" -> {
            val m = a.strings("supported_color_modes").orEmpty()
            if (m.all { it == "onoff" || it == "unknown" }) emptyList()
            else listOf(Feat.Slide(if (e.state == "on") a.optDouble("brightness", 0.0) / 255 * 100 else 0.0, 1.0, 100.0, 1.0, "light", "turn_on", "brightness_pct"))
        }
        "light-color-temp" -> {
            if ("color_temp" !in a.strings("supported_color_modes").orEmpty()) emptyList()
            else {
                val min = a.num("min_color_temp_kelvin") ?: 2000.0
                listOf(Feat.Slide(a.num("color_temp_kelvin") ?: min, min, a.num("max_color_temp_kelvin") ?: 6500.0, 1.0, "light", "turn_on", "color_temp_kelvin"))
            }
        }
        "light-effect" -> modes("effect_list", "turn_on", "effect", a.optString("effect"), "effects")
        "cover-open-close" -> list(*listOfNotNull(
            o("Open", "open_cover").takeIf { has(1) }, o("Stop", "stop_cover").takeIf { has(8) }, o("Close", "close_cover").takeIf { has(2) },
        ).toTypedArray())
        "cover-position" -> if (has(4)) listOf(Feat.Slide(a.num("current_position") ?: 0.0, 0.0, 100.0, 1.0, "cover", "set_cover_position", "position")) else emptyList()
        "cover-tilt" -> list(*listOfNotNull(
            o("Open tilt", "open_cover_tilt").takeIf { has(16) }, o("Stop", "stop_cover_tilt").takeIf { has(64) }, o("Close tilt", "close_cover_tilt").takeIf { has(32) },
        ).toTypedArray())
        "cover-tilt-position" -> if (has(128)) listOf(Feat.Slide(a.num("current_tilt_position") ?: 0.0, 0.0, 100.0, 1.0, "cover", "set_cover_tilt_position", "tilt_position")) else emptyList()
        "climate-hvac-modes" -> modes("hvac_modes", "set_hvac_mode", "hvac_mode", e.state, "hvac_modes", defaultIcons = true)
        "climate-preset-modes" -> modes("preset_modes", "set_preset_mode", "preset_mode", a.optString("preset_mode"), "preset_modes")
        "climate-fan-modes" -> modes("fan_modes", "set_fan_mode", "fan_mode", a.optString("fan_mode"), "fan_modes")
        "climate-swing-modes" -> modes("swing_modes", "set_swing_mode", "swing_mode", a.optString("swing_mode"), "swing_modes")
        // shortcut: single target only; heat_cool (low/high) climates draw nothing, add a second stepper when asked.
        "target-temperature" -> a.num("temperature")?.let {
            listOf(Feat.Step(it, a.num("min_temp") ?: 7.0, a.num("max_temp") ?: 35.0, a.num("target_temp_step") ?: if (a.optString("temperature_unit") == "°F") 1.0 else 0.5, e.domain, "set_temperature", "temperature"))
        } ?: emptyList()
        "fan-speed" -> if (has(1)) listOf(Feat.Slide(a.num("percentage") ?: 0.0, 0.0, 100.0, a.num("percentage_step") ?: 1.0, "fan", "set_percentage", "percentage")) else emptyList()
        "fan-oscillate" -> if (has(2)) list(o(if (a.optBoolean("oscillating")) "Oscillating" else "Oscillate", "oscillate", JSONObject().put("oscillating", !a.optBoolean("oscillating")), a.optBoolean("oscillating"))) else emptyList()
        "fan-direction" -> if (has(4)) list(*listOf("forward", "reverse").map { o(human(it), "set_direction", JSONObject().put("direction", it), a.optString("direction") == it) }.toTypedArray()) else emptyList()
        "fan-preset-modes" -> if (has(8)) modes("preset_modes", "set_preset_mode", "preset_mode", a.optString("preset_mode"), "preset_modes") else emptyList()
        "media-player-volume-slider" -> if (has(4)) listOf(Feat.Slide((a.num("volume_level") ?: 0.0) * 100, 0.0, 100.0, 1.0, "media_player", "volume_set", "volume_level", scale = 100.0, asInt = false)) else emptyList()
        "media-player-volume-buttons" -> list(*listOfNotNull(
            o("Mute", "volume_mute", JSONObject().put("is_volume_muted", !a.optBoolean("is_volume_muted")), a.optBoolean("is_volume_muted")).takeIf { has(8) },
            o("Vol −", "volume_down").takeIf { has(1024) }, o("Vol +", "volume_up").takeIf { has(1024) },
        ).toTypedArray())
        "media-player-playback" -> list(*listOfNotNull(
            o("Prev", "media_previous_track").takeIf { has(16) },
            o(if (e.state == "playing") "Pause" else "Play", "media_play_pause").takeIf { has(1) || has(16384) },
            o("Stop", "media_stop").takeIf { has(4096) }, o("Next", "media_next_track").takeIf { has(32) },
        ).toTypedArray())
        "media-player-source" -> modes("source_list", "select_source", "source", a.optString("source"), "sources")
        "media-player-sound-mode" -> modes("sound_mode_list", "select_sound_mode", "sound_mode", a.optString("sound_mode"), "sound_modes")
        "select-options" -> modes("options", "select_option", "option", e.state, "options")
        "lock-commands" -> list(*listOfNotNull(o("Lock", "lock"), o("Unlock", "unlock"), o("Open", "open").takeIf { has(1) }).toTypedArray())
        // shortcut: panels that need a code are skipped (no keypad here); the alarm-panel card has its own.
        "alarm-modes" -> if (a.optString("code_format").isNotEmpty() && a.optString("code_format") != "null") emptyList() else {
            val bits = mapOf("armed_home" to 1L, "armed_away" to 2L, "armed_night" to 4L, "armed_custom_bypass" to 16L, "armed_vacation" to 32L)
            val all = bits.filter { has(it.value) }.keys.toList() + "disarmed"
            list(*pick(all, f.strings("modes") ?: f.strings("states")).map { s ->
                o(human(s.removePrefix("armed_")).let { if (s == "disarmed") "Disarm" else it }, if (s == "disarmed") "alarm_disarm" else "alarm_arm_" + s.removePrefix("armed_"), null, e.state == s, "alarm_control_panel")
            }.toTypedArray())
        }
        "vacuum-commands" -> {
            val bit = mapOf("start_pause" to (4L or 8192L), "stop" to 8L, "clean_spot" to 1024L, "locate" to 512L, "return_home" to 16L)
            list(*pick(bit.keys.toList(), f.strings("commands") ?: listOf("start_pause", "stop", "return_home")).filter { has(bit.getValue(it)) }.map {
                if (it == "start_pause") o(if (e.state == "cleaning") "Pause" else "Start", if (e.state == "cleaning") "pause" else "start") else o(human(it), it)
            }.toTypedArray())
        }
        "lawn-mower-commands" -> {
            val bit = mapOf("start_pause" to 3L, "dock" to 4L)
            list(*pick(bit.keys.toList(), f.strings("commands") ?: bit.keys.toList()).filter { has(bit.getValue(it)) }.map {
                if (it == "dock") o("Dock", "dock") else o(if (e.state == "mowing") "Pause" else "Start", if (e.state == "mowing") "pause" else "start_mowing")
            }.toTypedArray())
        }
        // shortcut: the feature's tap_action is ignored; it presses the entity.
        "button" -> list(o(f.text("action_name").ifEmpty { "Press" }, "press"))
        "numeric-input" -> a.num("min").let { min ->
            val v = e.state.toDoubleOrNull()
            val max = a.num("max") ?: 100.0
            val step = a.num("step") ?: 1.0
            if (v == null) emptyList()
            else if (f.optString("style") == "buttons") listOf(Feat.Step(v, min ?: 0.0, max, step, e.domain, "set_value", "value"))
            else listOf(Feat.Slide(v, min ?: 0.0, max, step, e.domain, "set_value", "value", asInt = false))
        }
        "counter-actions" -> list(*pick(listOf("increment", "decrement", "reset"), f.strings("actions")).map { o(human(it), it) }.toTypedArray())
        "timer-actions" -> list(*pick(listOf("start", "pause", "cancel", "finish"), f.strings("actions")).map { o(human(it), it) }.toTypedArray())
        "update-actions" -> list(*listOfNotNull(
            o("Install", "install").takeIf { e.state == "on" && has(1) && !a.optBoolean("in_progress") },
            o("Skip", "skip").takeIf { e.state == "on" },
        ).toTypedArray())
        "valve-open-close" -> list(*listOfNotNull(
            o("Open", "open_valve").takeIf { has(1) }, o("Stop", "stop_valve").takeIf { has(8) }, o("Close", "close_valve").takeIf { has(2) },
        ).toTypedArray())
        "valve-position" -> if (has(4)) listOf(Feat.Slide(a.num("current_position") ?: 0.0, 0.0, 100.0, 1.0, "valve", "set_valve_position", "position")) else emptyList()
        "humidifier-modes" -> modes("available_modes", "set_mode", "mode", a.optString("mode"), "modes")
        "humidifier-toggle" -> list(o("On", "turn_on", null, e.state == "on"), o("Off", "turn_off", null, e.state == "off"))
        "target-humidity" -> listOf(Feat.Slide(a.num("humidity") ?: 0.0, a.num("min_humidity") ?: 0.0, a.num("max_humidity") ?: 100.0, 1.0, "humidifier", "set_humidity", "humidity"))
        "water-heater-operation-modes" -> modes("operation_list", "set_operation_mode", "operation_mode", e.state, "operation_modes")
        "bar-gauge" -> e.state.toDoubleOrNull()?.let { v ->
            val min = f.optDouble("min", 0.0)
            val max = f.optDouble("max", 100.0)
            listOf(Feat.Bar(if (max > min) ((v - min) / (max - min)).toFloat().coerceIn(0f, 1f) else 0f, stateText(e)))
        } ?: emptyList()
        else -> emptyList() // shortcut: area-controls, trend-graph and the *-favorite features aren't drawn.
    }
}

/** All features of a card for its entity; nothing when the entity is missing or unavailable. */
fun featuresOf(card: JSONObject, e: Entity?): List<Feat> =
    if (e == null || e.unavailable) emptyList() else card.optJSONArray("features")?.objects().orEmpty().flatMap { featureOf(it, e) }

/** The card's quick controls under its row (Settings → Dashboard → Card quick controls). */
// shortcut: features_position: inline is drawn at the bottom like HA's default.
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CardFeatures(card: JSONObject, ctx: CardContext) {
    if (themeSettings?.cardFeatures == false) return
    val e = ctx.states[card.text("entity")] ?: return
    val feats = featuresOf(card, e)
    if (feats.isEmpty()) return
    fun press(o: Opt) {
        // Locks go through the app's lock confirmation, like a tap does.
        if (o.domain == "lock") ctx.onLock(e, o.service) else ctx.call(o.domain, o.service, listOf(e.id), o.data)
    }
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        feats.forEach { f ->
            when (f) {
                is Feat.Buttons -> FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    f.opts.forEach { o -> FeatureChip(o.label, o.active) { press(o) } }
                }
                is Feat.Dropdown -> {
                    var open by remember { mutableStateOf(false) }
                    Box {
                        FeatureChip(f.current.ifEmpty { "Choose" } + " ▾", true) { open = true }
                        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                            f.opts.forEach { o -> DropdownMenuItem(text = { Text(o.label) }, onClick = { open = false; press(o) }) }
                        }
                    }
                }
                // Sends on release only; ValueSlider is the one More-info uses.
                is Feat.Slide -> ValueSlider(f.value.toFloat(), f.min.toFloat()..f.max.toFloat(), stepsOf(f.min, f.max, f.step)) { ctx.call(f.domain, f.service, listOf(e.id), f.data(it.toDouble())) }
                is Feat.Step -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    RoundButton(Icons.Rounded.Remove) { stepTo(f, f.value - f.step, ctx, e) }
                    Text(num(f.value), color = Color.White, fontSize = 16.sp)
                    RoundButton(Icons.Rounded.Add) { stepTo(f, f.value + f.step, ctx, e) }
                }
                is Feat.Switch -> Switch(
                    checked = f.on, onCheckedChange = { ctx.call("homeassistant", "toggle", listOf(e.id), null) },
                    colors = SwitchDefaults.colors(checkedTrackColor = Amber, checkedThumbColor = CardBg, uncheckedTrackColor = Chip, uncheckedBorderColor = Chip, uncheckedThumbColor = TextDim),
                )
                is Feat.Bar -> Box(Modifier.fillMaxWidth().height(24.dp).clip(RoundedCornerShape(12.dp)).background(Chip)) {
                    Box(Modifier.fillMaxWidth(f.fraction).height(24.dp).background(Amber))
                    Text(f.text, color = Color.White, fontSize = 12.sp, modifier = Modifier.padding(start = 10.dp).align(Alignment.CenterStart))
                }
            }
        }
    }
}

private fun stepTo(f: Feat.Step, v: Double, ctx: CardContext, e: Entity) =
    ctx.call(f.domain, f.service, listOf(e.id), JSONObject().put(f.key, v.coerceIn(f.min, f.max)))

/** Slider detents for a step; 0 (smooth) when there'd be too many to be worth drawing. */
fun stepsOf(min: Double, max: Double, step: Double): Int {
    val n = if (step > 0) Math.round((max - min) / step).toInt() - 1 else 0
    return if (n in 1..50) n else 0
}

@Composable
private fun FeatureChip(label: String, active: Boolean, onClick: () -> Unit) {
    Text(
        label, color = if (active) CardBg else Color.White, fontSize = 13.sp,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(if (active) Amber else Chip).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
    )
}
