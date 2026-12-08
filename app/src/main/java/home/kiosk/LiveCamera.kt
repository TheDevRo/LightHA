@file:OptIn(UnstableApi::class)

package home.kiosk

import android.app.ActivityManager
import android.content.Context
import android.graphics.Matrix
import android.os.Build
import android.util.Log
import android.view.TextureView
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.isActive
import kotlinx.coroutines.currentCoroutineContext
import androidx.compose.runtime.LaunchedEffect
import org.json.JSONObject

/** Whether a card asks for live video: picture cards with `camera_view: live`, and the advanced/frigate camera cards (live is their default view). */
fun wantsLive(card: JSONObject) = when (card.optString("type")) {
    "picture-entity", "picture-glance" -> card.optString("camera_view") == "live"
    "custom:advanced-camera-card", "custom:frigate-card" -> true
    else -> false
}

/** The camera integration's STREAM feature bit (homeassistant/components/camera/const.py); without it HA can't produce HLS. */
fun canStream(camera: Entity?) = camera != null && (camera.attributes.optInt("supported_features") and 2) != 0

/** HA returns the stream path relative (`/api/hls/<token>/master_playlist.m3u8`); the token in it is the auth. */
fun streamUrl(base: String, url: String) =
    if (url.startsWith("http://") || url.startsWith("https://")) url else base.trimEnd('/') + "/" + url.trimStart('/')

/** Live players allowed at once: a decoder and its buffers cost a lot on a 1 GB tablet. */
fun maxPlayers(lowRam: Boolean, memoryClass: Int, sdk: Int) = if (lowRam || memoryClass <= 128 || sdk < 23) 1 else 3

/** Counts running players so extra live cards stay on snapshots. A [force]d acquire (the full-screen view) always succeeds. */
class PlayerSlots(private val max: Int) {
    private var used = 0

    @Synchronized fun acquire(force: Boolean = false): Boolean {
        if (!force && used >= max) return false
        used++
        return true
    }

    @Synchronized fun release() { if (used > 0) used-- }
}

/**
 * The scale that turns a video stretched over its view back into [videoAspect] and crops the overflow
 * (the equivalent of ContentScale.Crop for a TextureView, which always stretches).
 */
fun cropScale(videoAspect: Float, viewAspect: Float): Pair<Float, Float> =
    if (videoAspect > viewAspect) videoAspect / viewAspect to 1f else 1f to viewAspect / videoAspect

private const val TAG = "LiveCamera"

/** Switches read by every [LiveVideo]: the in-app screensaver pauses all video, and an open full-screen view has priority over the cards. */
object LiveVideoGate {
    var paused by mutableStateOf(false)
    var sheets by mutableIntStateOf(0)
}

private var slots: PlayerSlots? = null

private fun slotsFor(ctx: Context) = slots ?: run {
    val am = ctx.applicationContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    PlayerSlots(maxPlayers(am.isLowRamDevice, am.memoryClass, Build.VERSION.SDK_INT)).also { slots = it }
}

/**
 * [fallback] (the snapshot) is always drawn; HA's HLS stream plays over it once a first frame renders and is dropped
 * on any failure, so the card is never blank. The player is released, not paused, whenever the view isn't started,
 * the screensaver is up, a slot isn't free, or the card leaves composition. Callers check the setting and [canStream].
 */
@Composable
fun LiveVideo(
    entityId: String, fallback: @Composable () -> Unit, modifier: Modifier = Modifier,
    priority: Boolean = false, onPlaying: (Boolean) -> Unit = {},
) {
    val ctx = LocalContext.current
    val started = LocalLifecycleOwner.current.lifecycle.currentStateAsState().value.isAtLeast(Lifecycle.State.STARTED)
    var failed by remember(entityId) { mutableStateOf(false) }
    val wants = started && !LiveVideoGate.paused && (priority || LiveVideoGate.sheets == 0) && !failed
    var granted by remember { mutableStateOf(false) }
    DisposableEffect(wants) {
        val slots = slotsFor(ctx)
        val got = wants && slots.acquire(force = priority)
        granted = got
        onDispose { if (got) slots.release(); granted = false }
    }
    Box(modifier) {
        fallback()
        if (granted) key(entityId) {
            LivePlayer(entityId, onPlaying) {
                if (!failed) Log.w(TAG, "$entityId: live video unavailable, showing snapshots")
                failed = true
            }
        }
    }
}

@Composable
private fun LivePlayer(entityId: String, onPlaying: (Boolean) -> Unit, onFailed: () -> Unit) {
    val ctx = LocalContext.current
    val ha = LocalHa.current
    val base = LocalSettings.current.haUrl
    val playing by rememberUpdatedState(onPlaying)
    val failed by rememberUpdatedState(onFailed)
    var round by remember { mutableIntStateOf(0) }
    var retried by remember { mutableStateOf(false) }
    var url by remember { mutableStateOf<String?>(null) }
    val view = remember { TextureView(ctx) }

    // HA expires an idle stream token, so an error asks for a fresh URL once before giving up.
    LaunchedEffect(round) {
        url = null
        val path = requestStreamPath(ha, entityId)
        if (path == null) failed() else url = streamUrl(base, path)
    }
    val u = url
    if (u != null) DisposableEffect(u) {
        val player = newPlayer(ctx)
        var aspect = 0f
        val onLayout = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> applyCrop(view, aspect) }
        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(size: VideoSize) {
                if (size.height > 0) { aspect = size.width * size.pixelWidthHeightRatio / size.height; applyCrop(view, aspect) }
            }
            override fun onRenderedFirstFrame() { retried = false; playing(true) }
            override fun onPlayerError(error: PlaybackException) {
                Log.w(TAG, "$entityId: ${error.errorCodeName}")
                if (isDecoderError(error.errorCode) || retried) failed() else { retried = true; round++ }
            }
        }
        view.addOnLayoutChangeListener(onLayout)
        player.addListener(listener)
        player.setVideoTextureView(view)
        player.setMediaItem(MediaItem.fromUri(u))
        player.prepare()
        player.playWhenReady = true
        onDispose {
            view.removeOnLayoutChangeListener(onLayout)
            player.removeListener(listener)
            player.release()
            playing(false)
        }
    }
    AndroidView({ view }, Modifier.fillMaxSize())
}

/** Small buffers keep the picture close to real time; muted, with the audio track off so no audio decoder is built either. */
private fun newPlayer(ctx: Context): ExoPlayer =
    ExoPlayer.Builder(ctx.applicationContext)
        .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(1_000, 4_000, 500, 1_000).build())
        .build().apply {
            volume = 0f
            trackSelectionParameters = trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()
        }

/** The relative HLS path from HA, or null when the camera can't stream (`start_stream_failed`) or HA doesn't answer. */
private suspend fun requestStreamPath(ha: HaClient, entityId: String): String? = try {
    (ha.request("camera/stream") { put("entity_id", entityId); put("format", "hls") } as? JSONObject)
        ?.optString("url")?.takeIf { it.isNotEmpty() }
} catch (e: CancellationException) {
    if (!currentCoroutineContext().isActive) throw e // a request timeout is a failure, leaving the card is not
    null
} catch (e: Exception) {
    null
}

/** A stream this tablet's decoder can't handle (e.g. 1080p on an old Fire): retrying won't help. */
private fun isDecoderError(code: Int) = code in setOf(
    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED, PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
    PlaybackException.ERROR_CODE_DECODING_FAILED, PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
)

/** TextureView stretches the video to its size; this restores the aspect ratio and crops, like the snapshot's ContentScale.Crop. */
private fun applyCrop(view: TextureView, aspect: Float) {
    if (aspect <= 0f || view.width == 0 || view.height == 0) return
    val (sx, sy) = cropScale(aspect, view.width.toFloat() / view.height)
    view.setTransform(Matrix().apply { setScale(sx, sy, view.width / 2f, view.height / 2f) })
}
