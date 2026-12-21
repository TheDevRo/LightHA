package home.kiosk

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.text.format.DateFormat
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.File
import java.util.Date
import kotlin.math.roundToInt

private val ErrRed = Color(0xFFE57373)
private val WarnAmber = Color(0xFFFFCC80)
private val SoftText = Color(0xFFCFD2D8)

/** Settings > Developer: recent commands with their audio, microphone controls and tests, and the app log. */
@Composable
fun DeveloperPage(settings: Settings) {
    var tab by rememberSaveable { mutableStateOf(0) }
    TabRow(selectedTabIndex = tab, containerColor = Color.Transparent, contentColor = Color.White) {
        listOf("Commands", "Microphone", "Log").forEachIndexed { i, name ->
            Tab(selected = tab == i, onClick = { tab = i }, text = { Text(name) }, selectedContentColor = Color.White, unselectedContentColor = TextDim)
        }
    }
    when (tab) {
        0 -> CommandsTab(settings)
        1 -> MicTab(settings)
        else -> LogTab()
    }
}

@Composable
private fun Hint(text: String, size: Int = 13) = Text(text, color = TextDim, fontSize = size.sp)

@Composable
private fun Pill(label: String, on: Boolean, pick: () -> Unit) {
    Text(
        label, color = if (on) CardBg else Color.White, fontSize = 14.sp,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(if (on) Amber else Chip).clickable(onClick = pick).padding(horizontal = 16.dp, vertical = 10.dp),
    )
}

@Composable
private fun Tag(text: String, error: Boolean = false) = Text(
    text, color = if (error) Color(0xFFFF9A98) else SoftText, fontSize = 12.sp,
    modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(if (error) Color(0xFF3A1E1E) else Chip).padding(horizontal = 8.dp, vertical = 2.dp),
)

/** Log lines as one coloured monospace block, scrolling inside its own box. */
@Composable
private fun LogBox(lines: List<Pair<Char, String>>, scroll: ScrollState = rememberScrollState()) {
    val text = buildAnnotatedString {
        lines.forEachIndexed { i, (level, line) ->
            if (i > 0) append('\n')
            withStyle(SpanStyle(color = when (level) { 'E' -> Color(0xFFFF8A80); 'W' -> WarnAmber; else -> Color(0xFFC8CBD1) })) { append(line) }
        }
    }
    Box(Modifier.fillMaxWidth().heightIn(max = 340.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF08090B)).verticalScroll(scroll).padding(10.dp)) {
        if (lines.isEmpty()) Hint("Nothing logged yet.", 12) else Text(text, fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 18.sp)
    }
}

// ---- Commands

@Composable
private fun CommandsTab(settings: Settings) {
    val context = LocalContext.current
    val dir = remember { File(context.filesDir, "recordings") }
    val scope = rememberCoroutineScope()
    Group("") {
        Toggle("Keep recordings", settings.keepRecordings) { on ->
            settings.keepRecordings = on
            if (!on) scope.launch(Dispatchers.IO) { dir.deleteRecursively(); Recordings.changed.value++ }
        }
        Hint("Saves the audio this tablet sent to Home Assistant for your last commands, so you can hear what HA heard. Stays on this tablet. Turning it off deletes them.")
        Hint("Default: off", 12)
        Text("How many to keep", color = Color.White, fontSize = 15.sp)
        Choices(listOf(3 to "3", 5 to "5", 10 to "10"), settings.recordingsKept) {
            settings.recordingsKept = it
            scope.launch(Dispatchers.IO) { Recordings.prune(dir, it) }
        }
        Hint("Older ones are deleted as new ones come in.")
    }
    if (!settings.keepRecordings) {
        Spacer(Modifier.height(8.dp))
        Hint("Recordings are off.")
        return
    }
    val changed by Recordings.changed.collectAsStateWithLifecycle()
    var items by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    LaunchedEffect(changed) { items = withContext(Dispatchers.IO) { Recordings.load(dir) } }
    // One clip plays at a time; leaving the page cancels it with the scope.
    var playing by remember { mutableStateOf<Long?>(null) }
    var progress by remember { mutableStateOf(0f) }
    var job by remember { mutableStateOf<Job?>(null) }
    fun toggle(id: Long) {
        val wasPlaying = playing == id
        job?.cancel()
        if (wasPlaying) return
        job = scope.launch {
            playing = id; progress = 0f
            try {
                playPcm(withContext(Dispatchers.IO) { wavSamples(File(dir, "$id.wav").readBytes()) }) { progress = it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w("Voice", "recording playback: $e")
            } finally { if (playing == id) playing = null }
        }
    }
    Spacer(Modifier.height(8.dp))
    if (items.isEmpty()) Hint("No recordings yet. Turn on Keep recordings, then say a command.")
    items.forEach { j ->
        val id = j.optLong("start")
        RecordingCard(j, playing == id, progress) { toggle(id) }
        Spacer(Modifier.height(8.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecordingCard(j: JSONObject, playing: Boolean, progress: Float, onPlay: () -> Unit) {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    val trigger = j.optString("trigger")
    val what = if (trigger == "Wake word") "wake word \"${j.optString("word")}\" (score ${"%.2f".format(j.optDouble("score"))})" else trigger
    val heard = j.optString("heard")
    val reply = j.optString("reply")
    val mic = j.optJSONObject("mic") ?: JSONObject()
    val error = j.optString("errorMessage").ifEmpty { j.optString("errorCode") }
    val log = j.optJSONArray("log")?.let { a -> (0 until a.length()).map { a.getJSONObject(it).let { l -> (l.optString("l").firstOrNull() ?: 'I') to l.optString("s") } } }.orEmpty()
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(CardBg).padding(12.dp)) {
        Row {
            Text("${DateFormat.getTimeFormat(context).format(Date(j.optLong("start")))} · $what", color = TextDim, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Text("%.1f s".format(j.optLong("durationMs") / 1000.0), color = TextDim, fontSize = 12.sp)
        }
        if (heard.isEmpty()) Text("(nothing heard)", color = TextDim, fontSize = 16.sp, modifier = Modifier.padding(top = 4.dp))
        else Text("\"$heard\"", color = Color.White, fontSize = 16.sp, modifier = Modifier.padding(top = 4.dp))
        if (reply.isNotEmpty()) Text("↳ $reply", color = SoftText, fontSize = 14.sp)
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(34.dp).clip(CircleShape).background(Amber).clickable(onClick = onPlay), contentAlignment = Alignment.Center) {
                Text(if (playing) "■" else "▶", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            }
            Box(Modifier.padding(start = 10.dp).weight(1f).height(6.dp).clip(RoundedCornerShape(3.dp)).background(Chip)) {
                Box(Modifier.fillMaxWidth(if (playing) progress.coerceIn(0f, 1f) else 0f).fillMaxHeight().background(Amber))
            }
        }
        FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (error.isNotEmpty()) Tag(error, error = true)
            j.optString("stoppedBy").takeIf { it.isNotEmpty() }?.let { Tag("Stopped by: $it") }
            Tag("Mic boost ${micBoostLabel(mic.optInt("boost", 10))}")
            Tag("Mode: ${MIC_MODES.getOrElse(mic.optInt("mode")) { MIC_MODES[0] }}")
        }
        Text(
            "Show log for this command (${log.size} lines) ${if (open) "▴" else "▾"}", color = Amber, fontSize = 13.sp,
            modifier = Modifier.padding(top = 8.dp).clickable { open = !open },
        )
        if (open) Box(Modifier.padding(top = 6.dp)) { LogBox(log) }
    }
}

// ---- Microphone

@Composable
private fun Meter(value: Float, mark: Float? = null, plain: Boolean = false) {
    Box(Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(7.dp)).background(Chip)) {
        val fill = if (plain) SolidColor(Amber) else Brush.horizontalGradient(0f to Color(0xFF81C784), 0.75f to Amber, 1f to ErrRed)
        Box(Modifier.fillMaxWidth(value.coerceIn(0f, 1f)).fillMaxHeight().background(fill))
        if (mark != null) Box(Modifier.fillMaxWidth(mark.coerceIn(0f, 1f)).fillMaxHeight(), contentAlignment = Alignment.CenterEnd) {
            Box(Modifier.width(2.dp).fillMaxHeight().background(Color.White))
        }
    }
}

@Composable
private fun FxRow(label: String, desc: String, on: Boolean, available: Boolean, set: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().alpha(if (available) 1f else 0.45f).clickable(enabled = available) { set(!on) }.padding(vertical = 4.dp)) {
        Column(Modifier.weight(1f)) {
            Text(label, color = Color.White, fontSize = 15.sp)
            Hint(desc)
            Hint(if (available) "Default: off" else "Not available on this tablet.", 12)
        }
        Switch(on && available, set, enabled = available, colors = SwitchDefaults.colors(checkedTrackColor = Amber, checkedThumbColor = CardBg, uncheckedTrackColor = Chip, uncheckedBorderColor = Chip))
    }
}

@Composable
private fun MicTab(settings: Settings) {
    val context = LocalContext.current
    val audio = remember { context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager }
    val scope = rememberCoroutineScope()
    // The wake word only publishes its meters while this tab is on screen.
    DisposableEffect(Unit) { metering = true; onDispose { metering = false } }
    val listening by wakeListening.collectAsStateWithLifecycle()
    val busy by voiceBusy.collectAsStateWithLifecycle()
    var recording by remember { mutableStateOf(false) }
    var testLevel by remember { mutableStateOf(0f) }
    var clip by remember { mutableStateOf<ShortArray?>(null) }
    var playingClip by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }

    Group("") {
        Text("What the tablet hears right now", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        Hint("Talk and watch the bars. Loudness should reach the middle when you speak from where you usually stand. Red means too loud (voices distort).", 12)
        when {
            recording -> {
                Hint("Recording… speak now.")
                Hint("Loudness", 12)
                Meter(testLevel)
            }
            settings.micBroken -> Text(Voice.MIC_BROKEN, color = ErrRed, fontSize = 13.sp)
            !listening -> Hint("Live meters need a wake word turned on (Voice page).")
            else -> {
                val level by micLevel.collectAsStateWithLifecycle()
                val score by wakeScore.collectAsStateWithLifecycle()
                val cutoff by wakeThreshold.collectAsStateWithLifecycle()
                Hint("Loudness", 12)
                Meter(level)
                if (level > 0.9f) Text("Too loud: voices distort.", color = ErrRed, fontSize = 12.sp)
                Hint("Wake word score: the tablet wakes when this bar passes the white line (your wake word sensitivity)", 12)
                Meter(score, cutoff, plain = true)
            }
        }
        if (failed) Text("Couldn't open the microphone.", color = ErrRed, fontSize = 13.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = !settings.micBroken && !busy && !recording, onClick = {
                scope.launch {
                    recording = true; failed = false; clip = null; micTest.value = true
                    try {
                        withTimeoutOrNull(2_000) { wakeListening.first { !it } } // the wake word lets go of the mic first
                        clip = recordMicTest(settings, audio) { testLevel = it }
                        failed = clip == null
                    } finally { micTest.value = false; recording = false; testLevel = 0f }
                }
            }) { Text("● Record 5-second test") }
            OutlinedButton(enabled = clip != null && !recording && !playingClip, onClick = {
                clip?.let { c -> scope.launch { playingClip = true; try { playPcm(c) } finally { playingClip = false } } }
            }) { Text("▶ Play it back") }
        }
        Hint("The test uses the settings below, so change one and record again to hear the difference.", 12)
    }

    Group("") {
        Row {
            Text("Mic boost", color = Color.White, fontSize = 15.sp, modifier = Modifier.weight(1f))
            Text(micBoostLabel(settings.micBoost), color = Color.White, fontSize = 15.sp)
        }
        Hint("Makes the mic louder before anything listens. Helps a quiet tablet across the room. Too much and voices distort (the loudness bar turns red).")
        Slider(
            settings.micBoost / 10f, { settings.micBoost = (it * 10).roundToInt() }, valueRange = 1f..4f, steps = 5,
            colors = SliderDefaults.colors(thumbColor = Amber, activeTrackColor = Amber, inactiveTrackColor = Chip),
        )
        Hint("1× (off) · up to 4× · Default: 1×", 12)
    }

    Group("") {
        Text("Mic mode", color = Color.White, fontSize = 15.sp)
        Hint("How Android prepares the mic sound before LightHA gets it. Pick one, record a test, and listen.")
        listOf(
            Triple("Voice recognition (default)", "Android's tuning for speech-to-text. What LightHA has always used.", "Keep this unless you have a problem."),
            Triple("Raw", "The mic exactly as it hears, no cleanup at all.", "Try it if voices sound muffled or cut off, or the wake word misses you."),
            Triple("Voice call", "Phone-call tuning: removes the tablet's own speaker sound and some background noise.", "Try it if the tablet hears its own replies or music and wakes or keeps listening."),
        ).forEachIndexed { i, (name, what, tip) ->
            val shape = RoundedCornerShape(10.dp)
            Column(
                Modifier.fillMaxWidth().clip(shape).background(Bg).border(2.dp, if (settings.micMode == i) Amber else Color.Transparent, shape)
                    .clickable { settings.micMode = i }.padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                Text(name, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Hint(what)
                Text(tip, color = SoftText, fontSize = 12.sp)
            }
        }
    }

    Group("Android's extra cleanup") {
        Hint("These run on the tablet, on top of the mode above. Not every tablet has them; missing ones are greyed out.")
        FxRow("Remove echo", "Stops the tablet hearing its own speaker.", settings.micEcho, remember { AcousticEchoCanceler.isAvailable() }) { settings.micEcho = it }
        FxRow(
            "Reduce background noise",
            "Filters steady noise like fans or the TV, on the tablet. Different from \"Noise suppression\" on the Voice page, which HA does after the audio arrives. Using both can make voices sound thin.",
            settings.micNoise, remember { NoiseSuppressor.isAvailable() },
        ) { settings.micNoise = it }
        FxRow("Auto volume", "Evens out loud and quiet voices.", settings.micAutoVolume, remember { AutomaticGainControl.isAvailable() }) { settings.micAutoVolume = it }
    }
    Spacer(Modifier.height(8.dp))
    Hint("Wake word sensitivity, HA noise suppression and when listening stops stay on the Voice page.", 12)
}

// ---- Log

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LogTab() {
    val context = LocalContext.current
    val version by AppLog.version.collectAsStateWithLifecycle()
    var area by remember { mutableStateOf("All") }
    var errors by remember { mutableStateOf(false) }
    val lines = remember(version, area, errors) {
        AppLog.lines().filter { (area == "All" || areaOf(it.tag) == area) && (!errors || it.level != 'I') }
    }
    val scroll = rememberScrollState()
    LaunchedEffect(version, area, errors) { withFrameNanos { }; scroll.scrollTo(scroll.maxValue) } // newest at the bottom
    FlowRow(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("All", "Voice", "Satellite", "Home Assistant", "Updates").forEach { Pill(it, area == it) { area = it } }
        Pill("Errors only", errors) { errors = !errors }
    }
    LogBox(lines.map { it.level to it.text() }, scroll)
    val text = lines.joinToString("\n") { it.text() }
    Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { (context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)?.setPrimaryClip(ClipData.newPlainText("LightHA log", text)) }) { Text("Copy") }
        OutlinedButton(onClick = {
            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
        }) { Text("Share") }
        OutlinedButton(onClick = { AppLog.clear() }) { Text("Clear") }
    }
    Hint("Last 500 lines, kept in memory only. Restarting LightHA clears it. Tokens and passwords are never written to it.", 12)
}
