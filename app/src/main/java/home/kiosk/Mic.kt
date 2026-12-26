package home.kiosk

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AudioEffect
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Collections
import java.util.WeakHashMap
import kotlin.coroutines.coroutineContext

val MIC_MODES = listOf("Voice recognition", "Raw", "Voice call")

/** Set while the Developer page records its test: the wake word lets go of the mic (see [listenGate]). */
val micTest = MutableStateFlow(false)
/** A voice turn or call holds the mic, so the test can't start. */
val voiceBusy = MutableStateFlow(false)

/** The mic settings the wake word listener restarts on. */
data class MicPrefs(val mode: Int, val boost: Int, val echo: Boolean, val noise: Boolean, val auto: Boolean)

fun Settings.micPrefs() = MicPrefs(micMode, micBoost, micEcho, micNoise, micAutoVolume)

/** "1×", "1.5×": a [Settings.micBoost] value for people. */
fun micBoostLabel(tenths: Int) = "${tenths / 10}" + (if (tenths % 10 != 0) ".${tenths % 10}" else "") + "×"

/** Multiplies the first [n] samples by [tenths]/10 in place, clamped to the 16-bit range; no-op at 10. */
fun boost(pcm: ShortArray, n: Int, tenths: Int) {
    if (tenths == 10) return
    for (i in 0 until n) pcm[i] = (pcm[i] * tenths / 10).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
}

fun ShortArray.toLeBytes(n: Int): ByteArray = ByteBuffer.allocate(2 * n).order(ByteOrder.LITTLE_ENDIAN).apply { asShortBuffer().put(this@toLeBytes, 0, n) }.array()

private class Attached(val source: String, val effects: List<AudioEffect>)

/** The audio effects on each mic opened by [openVoiceMic], so [freeMic] releases them with it. */
private val attached = Collections.synchronizedMap(WeakHashMap<AudioRecord, Attached>())

private fun effect(on: Boolean, make: () -> AudioEffect?): AudioEffect? =
    if (on) runCatching { make()?.also { it.enabled = true } }.getOrNull() else null

/**
 * An initialised, not yet recording 16 kHz mono mic for the wake word and Assist, or null. The source and Android's
 * effects follow the Developer page settings; at their defaults it's a plain VOICE_RECOGNITION mic. An effect is
 * only attached when the tablet has it. Release with [freeMic].
 */
@SuppressLint("MissingPermission") // callers check RECORD_AUDIO
fun openVoiceMic(settings: Settings, audio: AudioManager?, bufferBytes: Int): AudioRecord? {
    val unprocessed = Build.VERSION.SDK_INT >= 24 && audio?.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
    val (source, name) = when (settings.micMode) {
        1 -> if (unprocessed) MediaRecorder.AudioSource.UNPROCESSED to "UNPROCESSED" else MediaRecorder.AudioSource.MIC to "MIC"
        2 -> MediaRecorder.AudioSource.VOICE_COMMUNICATION to "VOICE_COMMUNICATION"
        else -> MediaRecorder.AudioSource.VOICE_RECOGNITION to "VOICE_RECOGNITION"
    }
    val mic = runCatching { AudioRecord(source, 16_000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufferBytes) }.getOrNull() ?: return null
    if (mic.state != AudioRecord.STATE_INITIALIZED) { mic.release(); return null }
    val id = mic.audioSessionId
    attached[mic] = Attached(name, listOfNotNull(
        effect(settings.micEcho && AcousticEchoCanceler.isAvailable()) { AcousticEchoCanceler.create(id) },
        effect(settings.micNoise && NoiseSuppressor.isAvailable()) { NoiseSuppressor.create(id) },
        effect(settings.micAutoVolume && AutomaticGainControl.isAvailable()) { AutomaticGainControl.create(id) },
    ))
    return mic
}

/** Counts mic errors: [add] is true on the third within ten minutes, when it isn't a hiccup any more. */
class MicFaults {
    private val times = ArrayDeque<Long>()
    @Synchronized fun add(now: Long): Boolean {
        times.addLast(now)
        while (now - times.first() > 10 * 60_000L) times.removeFirst()
        return (times.size >= 3).also { if (it) times.clear() }
    }
}

private val micFaults = MicFaults()

/** A mic read failed. Switches the mic off ([Settings.micBroken]) if it keeps happening, or at once without [Settings.micRetry]. */
fun micFault(settings: Settings) {
    if (!settings.micRetry || micFaults.add(SystemClock.elapsedRealtime())) settings.micBroken = true
}

/** Releases a mic from [openVoiceMic] and its effects; harmless twice. */
fun AudioRecord.freeMic() {
    attached.remove(this)?.effects?.forEach { runCatching { it.release() } }
    release()
}

/** The effects actually switched on for this mic, for the log and recordings. */
fun AudioRecord.effectNames() = attached[this]?.effects.orEmpty()
    .joinToString { when (it) { is AcousticEchoCanceler -> "echo"; is NoiseSuppressor -> "noise"; else -> "auto volume" } }.ifEmpty { "none" }

fun AudioRecord.describe(settings: Settings) = "source ${attached[this]?.source}, boost ${micBoostLabel(settings.micBoost)}, effects ${effectNames()}"

/** Records 5 s the way a command is heard (same opener, same boost). [onLevel] gets each chunk's loudness. Null if the mic won't open. */
suspend fun recordMicTest(settings: Settings, audio: AudioManager?, onLevel: (Float) -> Unit): ShortArray? = withContext(Dispatchers.IO) {
    val size = maxOf(AudioRecord.getMinBufferSize(16_000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), 3200)
    val mic = openVoiceMic(settings, audio, size) ?: return@withContext null
    try {
        mic.startRecording()
        if (mic.recordingState != AudioRecord.RECORDSTATE_RECORDING) return@withContext null
        val out = ShortArray(5 * 16_000)
        val chunk = ShortArray(512)
        val tenths = settings.micBoost
        var got = 0
        while (got < out.size) {
            val n = mic.read(chunk, 0, minOf(chunk.size, out.size - got))
            if (n <= 0) return@withContext null
            boost(chunk, n, tenths)
            chunk.copyInto(out, got, 0, n)
            got += n
            onLevel(loudness(chunk.toLeBytes(n), 2 * n))
        }
        out
    } finally {
        runCatching { mic.stop() }
        mic.freeMic()
    }
}

/** Plays 16 kHz mono PCM and returns when it's over or the caller is cancelled; [onProgress] gets 0..1. */
suspend fun playPcm(pcm: ShortArray, onProgress: (Float) -> Unit = {}) = withContext(Dispatchers.IO) {
    val format = AudioFormat.Builder().setSampleRate(16_000).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build()
    val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    // Streamed, not MODE_STATIC: a 60 s recording is ~1.9 MB, more than old tablets give a static track.
    val size = maxOf(AudioTrack.getMinBufferSize(16_000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT), 3200)
    val track = AudioTrack(attrs, format, size, AudioTrack.MODE_STREAM, AudioManager.AUDIO_SESSION_ID_GENERATE)
    try {
        track.play()
        var at = 0
        while (coroutineContext.isActive && at < pcm.size) {
            val n = track.write(pcm, at, minOf(1600, pcm.size - at)) // 100 ms, blocking
            if (n <= 0) break
            at += n
            onProgress(at / pcm.size.toFloat())
        }
        val until = SystemClock.elapsedRealtime() + 1_000 // let the buffered tail play out
        while (coroutineContext.isActive && track.playbackHeadPosition < at && SystemClock.elapsedRealtime() < until) delay(50)
    } finally { runCatching { track.stop() }; track.release() }
}
