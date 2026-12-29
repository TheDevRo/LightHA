package home.kiosk

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val SECRET_KEYS = "access_token|refresh_token|token|password|webhook_id|secret"
private val JSON_SECRET = Regex("(\"(?:$SECRET_KEYS)\"\\s*:\\s*\")[^\"]*", RegexOption.IGNORE_CASE)
private val PLAIN_SECRET = Regex("((?:$SECRET_KEYS)\\s*[=:]\\s*)[^\\s\"&,}]+", RegexOption.IGNORE_CASE)
private val BEARER = Regex("(Bearer\\s+)[^\\s\"]+", RegexOption.IGNORE_CASE)

/** Masks the values of tokens, passwords, webhook ids and secrets (JSON, key=value and Bearer forms) with `***`. */
fun redact(msg: String): String = msg.replace(JSON_SECRET, "\$1***").replace(PLAIN_SECRET, "\$1***").replace(BEARER, "\$1***")

/** The Developer page's Log filter a log tag belongs to; "Other" shows only under All. */
fun areaOf(tag: String) = when (tag) {
    "Voice", "WakeWord", "Assistant" -> "Voice"
    "EspServer", "EspMdns", "SatelliteService", "EspApi" -> "Satellite"
    "HaClient", "MobileApp", "Timers", "Lovelace", "HaAuth", "LiveCamera" -> "Home Assistant"
    "Updater" -> "Updates"
    else -> "Other"
}

/** android.util.Log plus the last 500 lines in memory for the Developer page. Secrets are masked before either. */
object AppLog {
    data class Line(val seq: Long, val timeMs: Long, val level: Char, val tag: String, val msg: String) {
        fun text() = "${SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(timeMs))} ${tag.padEnd(7)} $msg"
    }

    private const val MAX = 500
    private val ring = ArrayDeque<Line>()
    private var seq = 0L
    private val _version = MutableStateFlow(0L)
    /** Changes whenever a line is added or the log is cleared. */
    val version: StateFlow<Long> = _version

    fun i(tag: String, msg: String) = add('I', tag, msg)
    fun w(tag: String, msg: String) = add('W', tag, msg)
    fun e(tag: String, msg: String) = add('E', tag, msg)

    @Synchronized private fun add(level: Char, tag: String, msg: String) {
        val m = redact(msg)
        // android.util.Log isn't available in JVM unit tests.
        runCatching { when (level) { 'I' -> Log.i(tag, m); 'W' -> Log.w(tag, m); else -> Log.e(tag, m) } }
        ring.addLast(Line(++seq, System.currentTimeMillis(), level, tag, m))
        if (ring.size > MAX) ring.removeFirst()
        _version.value++
    }

    @Synchronized fun lines(): List<Line> = ring.toList()
    /** Sequence number of the newest line (0 before any). */
    @Synchronized fun seq() = seq
    @Synchronized fun clear() { ring.clear(); _version.value++ }
}
