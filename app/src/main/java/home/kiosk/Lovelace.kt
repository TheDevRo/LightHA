package home.kiosk

import android.content.SharedPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

data class DashboardInfo(val urlPath: String, val title: String)

/**
 * The selected HA dashboard's config, kept as HA's raw JSON so a save from the tablet
 * round-trips every option this app doesn't understand.
 */
class Lovelace(
    private val ha: HaClient, private val scope: CoroutineScope, private val prefs: SharedPreferences,
    /** Debug builds only: the "gallery" dashboard is this local file, for checking every card type on a tablet. */
    private val gallery: java.io.File? = null,
) {
    private val _urlPath = MutableStateFlow(prefs.getString(PREF, DEFAULT)!!)
    val urlPath: StateFlow<String> = _urlPath
    private val _config = MutableStateFlow<JSONObject?>(null)
    val config: StateFlow<JSONObject?> = _config
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    val editable get() = urlPath.value.startsWith("wall-")

    init {
        scope.launch { ha.status.collect { if (it == Status.CONNECTED) load() } }
        scope.launch { ha.dashboardSaved.collect { if (it == urlPath.value) load() } }
    }

    fun select(path: String) {
        prefs.edit().putString(PREF, path).apply()
        _urlPath.value = path
        _config.value = null
        scope.launch { load() }
    }

    suspend fun load() {
        runCatching { fetch() }
            .onSuccess { _config.value = it; _error.value = null }
            .onFailure { _error.value = "Couldn't load dashboard “${urlPath.value}”: ${it.message}" }
    }

    private suspend fun fetch(): JSONObject {
        if (gallery != null && urlPath.value == "gallery") return JSONObject(gallery.readText())
        return ha.request("lovelace/config") { put("url_path", urlPath.value) } as JSONObject
    }

    /** Storage dashboards, minus admin-only ones for non-admins (as HA's sidebar does). */
    suspend fun dashboards(): List<DashboardInfo> {
        val arr = ha.request("lovelace/dashboards/list") as JSONArray
        val admin = ha.user.value?.isAdmin != false // unknown yet: don't hide anything from an admin
        return (0 until arr.length()).map { arr.getJSONObject(it) }
            .filter { it.optString("mode") == "storage" && (admin || !it.optBoolean("require_admin")) }
            .map { DashboardInfo(it.getString("url_path"), it.optString("title", it.getString("url_path"))) }
    }

    /** Saves [draft] unless the dashboard changed since [original] was loaded. False means conflict. */
    suspend fun save(draft: JSONObject, original: JSONObject): Boolean {
        if (fetch().toString() != original.toString()) return false
        ha.request("lovelace/config/save") { put("url_path", urlPath.value); put("config", draft) }
        _config.value = draft
        return true
    }

    /** Copies dashboard [from] into a new `wall-…` dashboard and switches to it. */
    suspend fun createWallCopy(from: DashboardInfo) {
        val path = "wall-" + from.urlPath.removePrefix("dashboard-")
        val source = ha.request("lovelace/config") { put("url_path", from.urlPath) } as JSONObject
        ha.request("lovelace/dashboards/create") {
            put("url_path", path); put("title", "Wall – ${from.title}"); put("icon", "mdi:tablet-dashboard")
            put("mode", "storage"); put("show_in_sidebar", true); put("require_admin", false)
        }
        ha.request("lovelace/config/save") { put("url_path", path); put("config", source) }
        select(path)
    }

    private companion object {
        const val PREF = "dashboard"
        const val DEFAULT = "wall-home"
    }
}

// ---- pure helpers over the raw config (unit-tested) ----

fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }

/** Like optString, but JSON null gives [default]: Android's optString returns the text "null", and HA sends nulls. */
fun JSONObject.text(key: String, default: String = ""): String = if (isNull(key)) default else optString(key, default)

fun viewsOf(config: JSONObject): List<JSONObject> = config.optJSONArray("views")?.objects().orEmpty()

/** Stable id for a view: its URL path, else its position. Used for show/hide and "last view". */
/** A view's `visible` setting: absent/true = everyone, false = no one, a list = only those {user: id} entries. */
fun viewVisible(view: JSONObject, userId: String?): Boolean = when (val v = view.opt("visible")) {
    is Boolean -> v
    is JSONArray -> userId != null && v.objects().any { it.optString("user") == userId }
    else -> true
}

fun viewKey(view: JSONObject, index: Int) = view.optString("path").ifEmpty { index.toString() }

/** A view's `background`: image URL (string or {media_content_id}) and opacity 0..1 (HA stores percent). */
fun viewBackground(view: JSONObject?): Pair<String, Float>? {
    val bg = view?.optJSONObject("background") ?: return null
    val url = bg.optJSONObject("image")?.optString("media_content_id") ?: bg.optString("image")
    if (url.isNullOrEmpty() || url == "null") return null
    return url to (bg.optDouble("opacity", 100.0) / 100.0).coerceIn(0.0, 1.0).toFloat()
}

fun viewTitle(view: JSONObject, index: Int) = view.optString("title").ifEmpty { view.optString("path").ifEmpty { "View ${index + 1}" } }

/** Which view a `navigate` path points at: "/wall-home/living-room", "living-room" or "1". */
fun viewIndexFor(config: JSONObject, path: String): Int? {
    val last = path.trimEnd('/').substringAfterLast('/')
    val views = viewsOf(config)
    return views.indices.firstOrNull { viewKey(views[it], it) == last }
}

/** A view's sections as card lists; a masonry view is one section. */
fun sectionsOf(config: JSONObject, viewIndex: Int = 0): List<List<JSONObject>> {
    val view = config.optJSONArray("views")?.optJSONObject(viewIndex) ?: return emptyList()
    view.optJSONArray("sections")?.let { s -> return s.objects().map { it.optJSONArray("cards")?.objects().orEmpty() } }
    return listOf(view.optJSONArray("cards")?.objects().orEmpty())
}

fun badgesOf(config: JSONObject, viewIndex: Int = 0): List<JSONObject> =
    config.optJSONArray("views")?.optJSONObject(viewIndex)?.optJSONArray("badges")?.objects().orEmpty()

/** Entities-card row types that have no entity of their own (or a different look); drawn when Settings → Draw special rows is on. */
val SPECIAL_ROWS = setOf("divider", "section", "weblink", "button", "buttons", "attribute", "call-service", "perform-action", "conditional", "simple-entity")

/**
 * A card's `entity` and `entities` (strings or {entity: ...} rows) as row configs, in order.
 * With [special], rows of the [SPECIAL_ROWS] types stay even without an `entity`.
 */
fun entityRows(card: JSONObject, special: Boolean = false): List<JSONObject> {
    val rows = mutableListOf<JSONObject>()
    card.text("entity").takeIf { it.isNotEmpty() }?.let { rows += JSONObject().put("entity", it) }
    card.optJSONArray("entities")?.let { arr ->
        (0 until arr.length()).forEach { i ->
            val row = arr.optJSONObject(i) ?: arr.optString(i).takeIf { it.isNotEmpty() && it != "null" }?.let { JSONObject().put("entity", it) }
            if (row != null && (row.text("entity").isNotEmpty() || (special && row.text("type") in SPECIAL_ROWS))) rows += row
        }
    }
    return rows
}

/** entity-filter: the rows whose entity passes the row's (or card's) `conditions` or legacy `state_filter`. */
fun entityFilter(card: JSONObject, states: Map<String, Entity>): List<JSONObject> = entityRows(card).filter { row ->
    val e = states[row.text("entity")] ?: return@filter false
    val filters = row.optJSONArray("state_filter") ?: card.optJSONArray("state_filter")
    val conds = row.optJSONArray("conditions") ?: card.optJSONArray("conditions")
    when {
        filters != null -> (0 until filters.length()).any { stateFilterMatch(e, filters.opt(it)) }
        conds != null -> conditionsMet(conds, e.id, states)
        else -> true
    }
}

/** One legacy `state_filter` entry: a bare value (==) or {operator, value, attribute}. Ported from HA's evaluate-filter.ts. */
fun stateFilterMatch(e: Entity, filter: Any?): Boolean {
    val o = filter as? JSONObject
    val op = o?.optString("operator")?.ifEmpty { "==" } ?: "=="
    val value = if (o != null) o.opt("value") else filter
    val raw: Any? = o?.text("attribute")?.takeIf { it.isNotEmpty() }?.let { e.attributes.opt(it) } ?: e.state
    val s = raw?.toString()
    val sNum = s?.trim()?.toDoubleOrNull()
    val vNum = (value as? Number)?.toDouble() ?: (value as? String)?.trim()?.toDoubleOrNull()
    fun list() = (value as? JSONArray)?.let { a -> (0 until a.length()).map { a.opt(it).toString() } }
    fun cmp(test: (Int) -> Boolean) = if (sNum != null && vNum != null) test(sNum.compareTo(vNum)) else s != null && value != null && test(s.compareTo(value.toString()))
    return when (op) {
        "==" -> if (sNum != null && vNum != null) sNum == vNum else s == value?.toString()
        "!=" -> if (sNum != null && vNum != null) sNum != vNum else s != value?.toString()
        "<" -> cmp { it < 0 }; "<=" -> cmp { it <= 0 }; ">" -> cmp { it > 0 }; ">=" -> cmp { it >= 0 }
        "in" -> list()?.contains(s) ?: (value is String && s != null && s in value)
        "not in" -> list()?.let { s !in it } ?: (value is String && s != null && s !in value)
        "regex" -> value is String && s != null && runCatching { Regex(value).containsMatchIn(s) }.getOrDefault(false)
        else -> false
    }
}

fun isPopup(card: JSONObject) = card.optString("type") == "custom:bubble-card" && card.optString("card_type") == "pop-up"

/** Bubble-card pop-ups by hash ("#pop-up-calendar" → its cards), from every view. */
fun popupsOf(config: JSONObject): Map<String, List<JSONObject>> =
    viewsOf(config).indices.flatMap { sectionsOf(config, it).flatten() }.filter(::isPopup)
        .associate { it.optString("hash") to it.optJSONArray("cards")?.objects().orEmpty() }

fun popupTitle(card: JSONObject) = card.optString("name").ifEmpty {
    card.optString("hash").removePrefix("#").removePrefix("pop-up-").replace('-', ' ').replaceFirstChar { it.uppercase() }
}

/** HA card `visibility` conditions. Screen/user/time/location ones count as met unless [ruleEnv] is set (see Rules.kt). */
fun visible(card: JSONObject, states: Map<String, Entity>): Boolean =
    conditionsMet(card.optJSONArray("visibility"), card.optString("entity"), states)

/** A list of HA conditions (visibility, conditional card, entity-filter); null or empty = met. */
fun conditionsMet(conds: JSONArray?, defaultEntity: String, states: Map<String, Entity>, env: RuleEnv? = ruleEnv): Boolean =
    conds?.objects()?.all { met(it, defaultEntity, states, env) } ?: true

private fun met(c: JSONObject, defaultEntity: String, states: Map<String, Entity>, env: RuleEnv?): Boolean {
    val e = states[c.optString("entity").ifEmpty { c.optString("entity_id") }.ifEmpty { defaultEntity }]
    val attribute = c.optString("attribute")
    val state = if (attribute.isEmpty()) e?.state else e?.attributes?.opt(attribute)?.toString()
    // A limit is a number or an entity whose state is one. Like HA, one that's missing or not a number doesn't count.
    fun limit(key: String) = c.opt(key)?.toString()?.let { it.toDoubleOrNull() ?: states[it]?.state?.toDoubleOrNull() }
    fun matches(x: Any?) = if (x is JSONArray) (0 until x.length()).any { x.optString(it) == state } else x?.toString() == state
    val subs = c.optJSONArray("conditions")?.objects().orEmpty()
    // Older conditional cards wrote {entity, state} with no `condition` key.
    val kind = c.optString("condition").ifEmpty { if (c.has("state") || c.has("state_not")) "state" else "" }
    return when (kind) {
        "state" -> when {
            c.has("state") -> matches(c.get("state"))
            c.has("state_not") -> !matches(c.get("state_not"))
            else -> true
        }
        "numeric_state" -> {
            val v = state?.toDoubleOrNull() ?: return false
            (limit("above")?.let { v > it } ?: true) && (limit("below")?.let { v < it } ?: true)
        }
        "and" -> subs.all { met(it, defaultEntity, states, env) }
        "or" -> subs.any { met(it, defaultEntity, states, env) }
        "not" -> subs.none { met(it, defaultEntity, states, env) }
        "screen", "user", "time", "location" -> env == null || ruleMet(kind, c, env)
        else -> true
    }
}

sealed interface Act {
    data class Service(val domain: String, val service: String, val ids: List<String>, val data: JSONObject?) : Act
    data class Popup(val hash: String) : Act
    data class View(val path: String) : Act
    data object None : Act
    /** Opens LightHA's own Assist. */
    data object Assist : Act
    data class Url(val url: String) : Act
    data object MoreInfo : Act
    data class Confirm(val text: String, val then: Act) : Act
    /** No tap_action (or more-info): the kiosk's own default for the entity kind. */
    data object Default : Act
}

fun tapAct(card: JSONObject, entityId: String?): Act =
    card.optJSONObject("tap_action")?.let { parseAct(it, entityId) } ?: Act.Default

/** Press-and-hold: the card's hold_action, else more-info (HA's own default). */
fun holdAct(card: JSONObject, entityId: String?): Act =
    card.optJSONObject("hold_action")?.let { parseAct(it, entityId) }?.takeUnless { it == Act.Default } ?: Act.MoreInfo

fun doubleTapAct(card: JSONObject, entityId: String?): Act =
    card.optJSONObject("double_tap_action")?.let { parseAct(it, entityId) } ?: Act.None

/** Parses one HA action object (tap_action and friends). */
fun parseAct(t: JSONObject, entityId: String?): Act {
    val act = parseBareAct(t, entityId)
    // HA's `confirmation: true` or `confirmation: {text: ...}` asks before running.
    val confirm = t.opt("confirmation")
    if (act is Act.Service && (confirm == true || confirm is JSONObject)) {
        return Act.Confirm((confirm as? JSONObject)?.optString("text").orEmpty().ifEmpty { "Are you sure?" }, act)
    }
    return act
}

private fun parseBareAct(t: JSONObject, entityId: String?): Act {
    return when (t.optString("action")) {
        "toggle" -> entityId?.let { Act.Service("homeassistant", "toggle", listOf(it), null) } ?: Act.None
        "navigate" -> t.optString("navigation_path").let { p ->
            when {
                p.startsWith("#") -> Act.Popup(p)
                p.isNotEmpty() -> Act.View(p)
                else -> Act.None
            }
        }
        "perform-action", "call-service" -> {
            val svc = t.optString("perform_action").ifEmpty { t.optString("service") }
            if ('.' !in svc) return Act.None
            val data = JSONObject((t.optJSONObject("data") ?: t.optJSONObject("service_data") ?: JSONObject()).toString())
            t.optJSONObject("target")?.let { target -> target.keys().forEach { data.put(it, target.get(it)) } }
            Act.Service(svc.substringBefore('.'), svc.substringAfter('.'), emptyList(), data)
        }
        "none" -> Act.None
        "assist" -> Act.Assist
        "url" -> t.text("url_path").takeIf { it.isNotBlank() }?.let { Act.Url(it.trim()) } ?: Act.None
        "more-info" -> Act.MoreInfo
        else -> Act.Default
    }
}

/** Width in HA's 12-column section grid. */
fun widthOf(card: JSONObject): Int = when (val c = card.optJSONObject("grid_options")?.opt("columns")) {
    is Number -> c.toInt().coerceIn(1, 12)
    "full" -> 12
    else -> if (card.optString("type") in setOf("tile", "button", "entity")) 6 else 12
}

/** Greedy rows of cards whose widths add up to at most 12. */
fun packRows(cards: List<JSONObject>): List<List<JSONObject>> {
    val rows = mutableListOf<MutableList<JSONObject>>()
    var used = 12
    for (c in cards) {
        val w = widthOf(c)
        if (used + w > 12) { rows += mutableListOf<JSONObject>(); used = 0 }
        rows.last() += c
        used += w
    }
    return rows
}

// ---- HA view layouts (applied only when Settings.followHaLayout is on) ----

enum class ViewKind { MASONRY, SECTIONS, PANEL, SIDEBAR }

fun viewKind(view: JSONObject?) = when (view?.optString("type")) {
    "panel" -> ViewKind.PANEL
    "sidebar" -> ViewKind.SIDEBAR
    "sections" -> ViewKind.SECTIONS
    else -> if (view?.has("sections") == true) ViewKind.SECTIONS else ViewKind.MASONRY
}

/** Sidebar view: cards with `view_layout.position: sidebar` vs the rest (main), order kept. */
fun sidebarSplit(cards: List<JSONObject>): Pair<List<JSONObject>, List<JSONObject>> =
    cards.partition { it.optJSONObject("view_layout")?.optString("position") != "sidebar" }

/** Narrow screens stack main then sidebar. */
fun sidebarStacked(widthDp: Int) = widthDp < 600

/** Sections-grid columns: the user's 1..4 (else as many 300dp as fit), capped by the view's `max_columns` (<=0 = no cap). */
fun gridColumns(widthDp: Int, userColumns: Int, maxColumns: Int): Int {
    val n = if (userColumns in 1..4) userColumns else (widthDp / 300).coerceAtLeast(1)
    return if (maxColumns > 0) minOf(n, maxColumns) else n
}

/** A section's `column_span`, at least 1. */
fun columnSpan(section: JSONObject) = section.optInt("column_span", 1).coerceAtLeast(1)

/** `grid_options.rows` as a minimum height in dp (HA: 56dp rows, 8dp gaps); null for "auto"/absent. */
fun minHeightDp(card: JSONObject): Int? =
    (card.optJSONObject("grid_options")?.opt("rows") as? Number)?.toInt()?.takeIf { it > 0 }?.let { it * 56 + (it - 1) * 8 }

/** Sections of a view with their `column_span`s, parallel to [sectionsOf]. */
fun sectionSpans(config: JSONObject, viewIndex: Int = 0): List<Int> =
    config.optJSONArray("views")?.optJSONObject(viewIndex)?.optJSONArray("sections")?.objects()?.map(::columnSpan).orEmpty()

/** Entity-badge `state_content` (string or list) as keys; default is just "state". */
fun stateContentKeys(badge: JSONObject): List<String> = when (val c = badge.opt("state_content")) {
    is String -> listOf(c)
    is JSONArray -> (0 until c.length()).map { c.optString(it) }
    else -> listOf("state")
}

/** Tablet-editor operations. Each returns an edited copy; the input is never mutated. */
object Edits {
    private fun cardsArray(config: JSONObject, view: Int, section: Int): JSONArray {
        val view = config.getJSONArray("views").getJSONObject(view)
        return view.optJSONArray("sections")?.getJSONObject(section)?.getJSONArray("cards") ?: view.getJSONArray("cards")
    }

    private fun edit(config: JSONObject, view: Int, section: Int, change: (MutableList<JSONObject>) -> Unit): JSONObject {
        val copy = JSONObject(config.toString())
        val arr = cardsArray(copy, view, section)
        val list = arr.objects().toMutableList()
        change(list)
        while (arr.length() > 0) arr.remove(0)
        list.forEach { arr.put(it) }
        return copy
    }

    fun move(config: JSONObject, view: Int, section: Int, index: Int, delta: Int) = edit(config, view, section) {
        val to = (index + delta).coerceIn(0, it.lastIndex)
        it.add(to, it.removeAt(index))
    }

    fun remove(config: JSONObject, view: Int, section: Int, index: Int) = edit(config, view, section) { it.removeAt(index) }

    fun add(config: JSONObject, view: Int, section: Int, card: JSONObject) = edit(config, view, section) { it += card }

    fun rename(config: JSONObject, view: Int, section: Int, index: Int, name: String) = edit(config, view, section) {
        val card = it[index]
        val key = if (card.optString("type") == "custom:mushroom-template-card") "primary" else "name"
        if (name.isBlank()) card.remove(key) else card.put(key, name)
    }

    /** A built-in HA card for a newly added entity, so it also looks right in HA's own dashboard. */
    fun cardFor(entityId: String) = JSONObject().put("type", "tile").put("entity", entityId)
}
