package home.kiosk

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject

/** What the screen/user/time/location visibility conditions are checked against. [weekday]: 0 = Monday. */
data class RuleEnv(val widthDp: Int, val userId: String?, val location: String?, val secOfDay: Int, val weekday: Int)

/** The live environment, set by MainActivity; null while Settings → Use screen, user, time and location rules is off (rules count as met). */
var ruleEnv by mutableStateOf<RuleEnv?>(null)

/** The `person` entity of [userId] (its `user_id` attribute): its state is the current location. */
fun userLocation(userId: String?, states: Map<String, Entity>): String? =
    userId?.let { id -> states.values.firstOrNull { it.domain == "person" && it.attributes.text("user_id") == id }?.state }

/** HA's `screen` condition `media_query`: min-width/max-width in px, joined by `and` or `,` (or). Other features count as true. */
fun mediaQueryMatches(query: String, widthDp: Int): Boolean = query.lowercase().split(',').any { q ->
    q.split(Regex("\\band\\b")).all { part ->
        val m = Regex("\\(\\s*(min|max)-width\\s*:\\s*(\\d+(?:\\.\\d+)?)px\\s*\\)").find(part) ?: return@all true
        val px = m.groupValues[2].toDouble()
        if (m.groupValues[1] == "min") widthDp >= px else widthDp <= px
    }
}

/** "HH:MM" or "HH:MM:SS" → seconds after midnight. */
fun secondsOfDay(t: String): Int? {
    val p = t.trim().split(':').map { it.toIntOrNull() ?: return null }
    if (p.size !in 2..3) return null
    return p[0] * 3600 + p[1] * 60 + p.getOrElse(2) { 0 }
}

/** Seconds, weekday (0 = Monday) of [millis] in the tablet's time zone, with the rest of the rules' environment. */
fun ruleEnvAt(millis: Long, widthDp: Int, userId: String?, location: String?): RuleEnv {
    val c = java.util.Calendar.getInstance().apply { timeInMillis = millis }
    val sec = c.get(java.util.Calendar.HOUR_OF_DAY) * 3600 + c.get(java.util.Calendar.MINUTE) * 60 + c.get(java.util.Calendar.SECOND)
    return RuleEnv(widthDp, userId, location, sec, (c.get(java.util.Calendar.DAY_OF_WEEK) + 5) % 7)
}

private val DAYS = listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun")

private fun JSONArray?.strings() = this?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()

/** The HA condition kinds that depend on the tablet itself; [kind] must be screen, user, time or location. */
fun ruleMet(kind: String, c: JSONObject, env: RuleEnv): Boolean = when (kind) {
    "screen" -> c.text("media_query").let { it.isEmpty() || mediaQueryMatches(it, env.widthDp) }
    "user" -> env.userId != null && env.userId in c.optJSONArray("users").strings()
    "time" -> {
        val days = c.optJSONArray("weekdays").strings()
        val after = secondsOfDay(c.text("after")); val before = secondsOfDay(c.text("before"))
        val now = env.secOfDay
        (days.isEmpty() || DAYS.getOrNull(env.weekday) in days.map { it.lowercase() }) && when {
            after != null && before != null -> if (after <= before) now in after until before else now >= after || now < before
            after != null -> now >= after
            before != null -> now < before
            else -> true
        }
    }
    "location" -> {
        fun norm(s: String) = s.lowercase().removePrefix("zone.").replace('_', ' ')
        env.location != null && c.optJSONArray("locations").strings().any { norm(it) == norm(env.location) }
    }
    else -> true
}
