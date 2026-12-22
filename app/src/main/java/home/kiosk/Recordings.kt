package home.kiosk

import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** 60 s of 16 kHz mono 16-bit PCM: the most one recording holds. */
const val MAX_RECORDING_BYTES = 1_920_000

/** The 44-byte header of a 16 kHz mono 16-bit WAV file with [dataBytes] of audio after it. */
fun wavHeader(dataBytes: Int): ByteArray = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
    put("RIFF".toByteArray()); putInt(36 + dataBytes); put("WAVE".toByteArray())
    put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(1); putInt(16_000); putInt(32_000); putShort(2); putShort(16)
    put("data".toByteArray()); putInt(dataBytes)
}.array()

/** The recordings to delete: all but the newest [keep] of [stamps] (their start times). */
fun toDelete(stamps: List<Long>, keep: Int): List<Long> = stamps.sortedDescending().drop(keep)

/** The audio of a WAV from [Recordings.save] (header skipped). */
fun wavSamples(wav: ByteArray): ShortArray = ShortArray(maxOf(0, wav.size - 44) / 2).also {
    ByteBuffer.wrap(wav, 44, it.size * 2).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(it)
}

/** What one voice turn gathers for [Recordings.save]: the audio sent to HA and how the turn went. */
class Capture(val startMs: Long, val trigger: String, val word: String?, val score: Float?, val path: String, val startSeq: Long) {
    private val pcm = ByteArrayOutputStream()
    var stoppedBy = ""
    var errorCode = ""
    var errorMessage = ""
    /** The turn's latest state, since stop() clears the live one. */
    var last: VoiceState? = null
    var mode = 0
    var boost = 10
    var effects = "none"
    var endSeq = 0L

    /** Appends the first [n] bytes of what was sent to HA, up to [MAX_RECORDING_BYTES]. */
    fun add(b: ByteArray, n: Int = b.size) { val room = MAX_RECORDING_BYTES - pcm.size(); if (room > 0) pcm.write(b, 0, minOf(n, room)) }
    fun size() = pcm.size()
    fun writeTo(out: java.io.OutputStream) = pcm.writeTo(out)
}

/** The last few commands' audio and details in `recordings/`: `<startMs>.wav` and `<startMs>.json`, written when a turn ends. */
object Recordings {
    /** Counts saves and deletions, so the Developer page knows to reload. */
    val changed = MutableStateFlow(0)

    fun stamps(dir: File): List<Long> = dir.listFiles().orEmpty().filter { it.name.endsWith(".json") }.mapNotNull { it.name.removeSuffix(".json").toLongOrNull() }

    fun save(dir: File, c: Capture, keep: Int) {
        dir.mkdirs()
        val s = c.last
        val log = JSONArray()
        AppLog.lines().filter { it.seq > c.startSeq && it.seq <= c.endSeq }.takeLast(200).forEach { log.put(JSONObject().put("l", it.level.toString()).put("s", it.text())) }
        File(dir, "${c.startMs}.wav").outputStream().use { it.write(wavHeader(c.size())); c.writeTo(it) }
        // The json goes last: the page lists by it, so a recording only appears complete.
        File(dir, "${c.startMs}.json").writeText(JSONObject()
            .put("start", c.startMs).put("trigger", c.trigger).put("word", c.word.orEmpty()).put("score", (c.score ?: 0f).toDouble())
            .put("heard", s?.heard.orEmpty()).put("reply", s?.reply.orEmpty()).put("durationMs", c.size() / 32)
            .put("stoppedBy", c.stoppedBy).put("path", c.path).put("errorCode", c.errorCode)
            .put("errorMessage", c.errorMessage.ifEmpty { s?.takeIf { it.phase == VoicePhase.ERROR }?.reply.orEmpty() })
            .put("mic", JSONObject().put("mode", c.mode).put("boost", c.boost).put("effects", c.effects))
            .put("log", log).toString())
        prune(dir, keep)
        changed.value++
    }

    /** Deletes all but the newest [keep] recordings. */
    fun prune(dir: File, keep: Int) {
        toDelete(stamps(dir), keep).forEach { File(dir, "$it.wav").delete(); File(dir, "$it.json").delete() }
        changed.value++
    }

    /** Newest first. */
    fun load(dir: File): List<JSONObject> = stamps(dir).sortedDescending().mapNotNull { runCatching { JSONObject(File(dir, "$it.json").readText()) }.getOrNull() }
}
