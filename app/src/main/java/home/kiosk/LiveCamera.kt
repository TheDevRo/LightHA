package home.kiosk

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
