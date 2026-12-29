package home.kiosk

import org.json.JSONArray
import org.json.JSONObject
import kotlin.reflect.KMutableProperty1

/**
 * One setting Home Assistant may read and change while [Settings.haManaged] is on. The tablet describes them itself
 * ([managedReport]), so the integration in HA needs no list of its own. [set] is false for a value that doesn't fit.
 */
class Managed(
    val key: String, val name: String, val page: String, val type: String,
    val options: (Settings) -> List<String> = { emptyList() }, val range: IntRange? = null,
    val get: (Settings) -> Any, val set: (Settings, Any?) -> Boolean,
)

/** true/false, on/off or 1/0, as automations and templates send them. */
fun managedFlag(v: Any?): Boolean? = when (v?.toString()?.lowercase()) { "true", "on", "1" -> true; "false", "off", "0" -> false; else -> null }

/** A whole number within [range]; HA's number entities send 5.0. */
fun managedNumber(v: Any?, range: IntRange): Int? = v?.toString()?.toDoubleOrNull()?.takeIf { it == Math.rint(it) }?.toInt()?.takeIf { it in range }

/** The value behind an option's name. */
fun managedPick(options: List<Pair<Int, String>>, v: Any?): Int? = options.firstOrNull { it.second.equals(v?.toString(), ignoreCase = true) }?.first

private fun flag(name: String, page: String, p: KMutableProperty1<Settings, Boolean>) =
    Managed(p.name, name, page, "switch", get = { p.get(it) }, set = { s, v -> managedFlag(v)?.let { p.set(s, it) } != null })

private fun number(name: String, page: String, range: IntRange, p: KMutableProperty1<Settings, Int>) =
    Managed(p.name, name, page, "number", range = range, get = { p.get(it) }, set = { s, v -> managedNumber(v, range)?.let { p.set(s, it) } != null })

private fun choice(name: String, page: String, options: List<Pair<Int, String>>, p: KMutableProperty1<Settings, Int>) =
    Managed(p.name, name, page, "select", options = { options.map { it.second } }, get = { s -> options.firstOrNull { it.first == p.get(s) }?.second.orEmpty() },
        set = { s, v -> managedPick(options, v)?.let { p.set(s, it) } != null })

private const val OFF = "Off"

/** The bundled wake words, plus a downloaded one while it's chosen (HA can't have the tablet download another). */
private fun wakeOptions(s: Settings) = listOf("" to OFF) + WAKE_WORDS.map { it.first to it.second } +
    listOfNotNull((s.wakeWord to s.wakeWordLabel).takeIf { s.wakeWord.startsWith(WakeCatalog.PREFIX) && s.wakeWordLabel.isNotEmpty() })

private val SIZES = listOf(0 to "Small", 1 to "Medium", 2 to "Large")

/**
 * What HA may manage. Left out on purpose: the HA address and login, the PIN and what guards it, encryption, this
 * switch itself, and anything that needs a permission granted on the tablet.
 */
val MANAGED: List<Managed> = listOf(
    flag("Keep screen on", "Screen", Settings::keepScreenOn),
    flag("Fullscreen", "Screen", Settings::fullscreen),
    number("Screensaver after (minutes, 0 = never)", "Screen", 0..240, Settings::screensaverMinutes),
    choice("Screensaver", "Screen", listOf(0 to "Clock", 1 to "Clock and weather", 2 to "Web page"), Settings::screensaverStyle),
    flag("Active hours", "Screen", Settings::activeHours),
    flag("Wake when someone is close", "Screen", Settings::proximityWake),
    flag("Automatic brightness", "Screen", Settings::autoBrightness),
    number("Return to first view after (minutes, 0 = never)", "Dashboard", 0..240, Settings::returnHomeMinutes),
    choice("Dashboard columns", "Appearance", listOf(0 to "Auto", 1 to "1", 2 to "2", 3 to "3", 4 to "4"), Settings::dashColumns),
    flag("Compact spacing", "Appearance", Settings::dashCompact),
    flag("Follow HA layout", "Appearance", Settings::followHaLayout),
    flag("Live camera video", "Appearance", Settings::liveCamera),
    choice("Background", "Appearance", PALETTES.mapIndexed { i, p -> i to p.name }, Settings::themePalette),
    choice("Accent", "Appearance", ACCENTS.mapIndexed { i, a -> i to a.first }, Settings::themeAccent),
    choice("Remote buttons", "Appearance", listOf(REMOTE_FILL to "Fill the row", REMOTE_CIRCLES to "Circles", REMOTE_KEYPAD to "Keypad"), Settings::remoteStyle),
    choice("Remote button size", "Appearance", SIZES, Settings::remoteSize),
    Managed("wakeWord", "Wake word", "Voice", "select", options = { s -> wakeOptions(s).map { it.second } },
        get = { s -> wakeOptions(s).firstOrNull { it.first == s.wakeWord }?.second.orEmpty() },
        set = { s, v ->
            val pick = wakeOptions(s).firstOrNull { it.second.equals(v?.toString(), ignoreCase = true) }
            if (pick != null && pick.first != s.wakeWord) { s.wakeWordLabel = ""; s.wakeWord = pick.first }
            pick != null
        }),
    choice("Wake word sensitivity", "Voice", listOf(1 to "Low", 0 to "Medium", -1 to "High"), Settings::wakeSensitivity),
    flag("Change when listening stops", "Voice", Settings::finishedSpeakingOn),
    choice("Listening stops", "Voice", listOf(1 to "Relaxed", 0 to "Regular", -1 to "Aggressive"), Settings::finishedSpeaking),
    flag("Ignore distant voices", "Voice", Settings::ignoreDistantVoices),
    choice("Noise suppression", "Voice", listOf(0 to OFF, 1 to "Low", 2 to "Medium", 3 to "High", 4 to "Max"), Settings::noiseSuppression),
    flag("Quiet other audio while talking", "Voice", Settings::duckOtherAudio),
    flag("Show replies as they're written", "Voice", Settings::liveReplyText),
    flag("Speak long answers sooner", "Voice", Settings::speakEarly),
    flag("Listen for follow-up answers", "Voice", Settings::followUps),
    flag("Only one tablet answers", "Voice", Settings::oneTabletAnswers),
    flag("Say stop to cut off a reply", "Voice", Settings::stopWord),
    flag("Interrupt replies with the wake word", "Voice", Settings::wakeInterrupts),
    flag("Talk right after the wake word", "Voice", Settings::quickStart),
    flag("Wake the screen for spoken messages", "Voice", Settings::announceWakesScreen),
    flag("Show running timers", "Voice", Settings::showTimers),
    flag("Show an assistant character", "Voice", Settings::assistantCharacter),
    choice("Assistant character", "Voice", listOf(ASSISTANT_ROBOT to "Robot", ASSISTANT_DRONE to "Drone", ASSISTANT_ORB to "Orb", ASSISTANT_SPIRIT to "Spirit"), Settings::assistantStyle),
    choice("Assistant character size", "Voice", SIZES, Settings::assistantSize),
    flag("Make calls", "Intercom", Settings::intercomCall),
    flag("Receive calls", "Intercom", Settings::intercomReceive),
    flag("Hear announcements", "Intercom", Settings::intercomAnnouncements),
    choice("Do not disturb", "Intercom", listOf(0 to OFF, 1 to "On", 2 to "Scheduled"), Settings::intercomDnd),
    number("Do not disturb from (hour)", "Intercom", 0..23, Settings::intercomDndFrom),
    number("Do not disturb until (hour)", "Intercom", 0..23, Settings::intercomDndTo),
    flag("Update LightHA by itself", "This tablet", Settings::selfUpdate),
    flag("Get updates from Home Assistant", "This tablet", Settings::updateFromHa),
)

/** Every managed setting with its current value, for the `lightha_settings` event. */
fun managedReport(s: Settings) = JSONArray(MANAGED.map { m ->
    JSONObject().put("key", m.key).put("name", m.name).put("page", m.page).put("type", m.type).put("value", m.get(s)).apply {
        if (m.type == "select") put("options", JSONArray(m.options(s)))
        m.range?.let { put("min", it.first).put("max", it.last) }
    }
})

/** What HA needs to pair this tablet's intercom ([pairsFromHa]); null while it may not. [Settings.intercomKey]'s public half only. */
fun intercomReport(s: Settings): JSONObject? {
    if (!s.haPairing || s.intercomKey.isEmpty() || s.intercomId.isEmpty()) return null
    return JSONObject().put("id", s.intercomId).put("key", s.intercomKey.substringBefore(":")).put("paired", JSONArray(parsePairs(s.intercomPairs).keys.sorted()))
}

/** Applies HA's `{key: value}` changes and returns the keys it couldn't: unknown, or a value that doesn't fit. */
fun applyManaged(s: Settings, changes: JSONObject): List<String> =
    changes.keys().asSequence().toList().filterNot { k -> MANAGED.firstOrNull { it.key == k }?.set?.invoke(s, changes.opt(k)) ?: false }
