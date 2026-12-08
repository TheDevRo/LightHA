package home.kiosk

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveCameraTest {
    private fun card(json: String) = JSONObject(json)
    private fun cam(attrs: String) = Entity("camera.e1", "idle", JSONObject(attrs))

    @Test fun wantsLiveByCardType() {
        assertTrue(wantsLive(card("""{"type":"picture-entity","entity":"camera.e1","camera_view":"live"}""")))
        assertTrue(wantsLive(card("""{"type":"picture-glance","camera_image":"camera.e1","camera_view":"live"}""")))
        assertFalse(wantsLive(card("""{"type":"picture-entity","entity":"camera.e1","camera_view":"auto"}""")))
        assertFalse(wantsLive(card("""{"type":"picture-entity","entity":"camera.e1"}""")))
        assertTrue(wantsLive(card("""{"type":"custom:advanced-camera-card","cameras":[{"camera_entity":"camera.e1"}]}""")))
        assertTrue(wantsLive(card("""{"type":"custom:frigate-card","cameras":[{"camera_entity":"camera.e1"}]}""")))
        assertFalse(wantsLive(card("""{"type":"tile","entity":"camera.e1"}""")))
    }

    @Test fun canStreamNeedsTheStreamBit() {
        assertFalse(canStream(cam("""{"supported_features":0}""")))
        assertTrue(canStream(cam("""{"supported_features":2}""")))
        assertTrue(canStream(cam("""{"supported_features":3}""")))
        assertFalse(canStream(cam("""{"supported_features":1}""")))
        assertFalse(canStream(cam("{}")))
        assertFalse(canStream(null))
    }

    @Test fun streamUrlResolvesAgainstTheBase() {
        assertEquals("http://ha:8123/api/hls/t/master_playlist.m3u8", streamUrl("http://ha:8123", "/api/hls/t/master_playlist.m3u8"))
        assertEquals("http://ha:8123/api/hls/t/master_playlist.m3u8", streamUrl("http://ha:8123/", "/api/hls/t/master_playlist.m3u8"))
        assertEquals("http://ha:8123/api/hls/t/master_playlist.m3u8", streamUrl("http://ha:8123//", "api/hls/t/master_playlist.m3u8"))
        assertEquals("https://other/x.m3u8", streamUrl("http://ha:8123", "https://other/x.m3u8"))
    }

    @Test fun slotsAreLimitedAndReleasable() {
        val slots = PlayerSlots(2)
        assertTrue(slots.acquire())
        assertTrue(slots.acquire())
        assertFalse(slots.acquire())
        slots.release()
        assertTrue(slots.acquire())
    }

    @Test fun prioritySlotAlwaysGranted() {
        val slots = PlayerSlots(1)
        assertTrue(slots.acquire())
        assertFalse(slots.acquire())
        assertTrue(slots.acquire(force = true))
        slots.release(); slots.release()
        assertTrue(slots.acquire())
    }

    @Test fun lowRamDevicesGetOnePlayer() {
        assertEquals(1, maxPlayers(lowRam = true, memoryClass = 256, sdk = 30))
        assertEquals(1, maxPlayers(lowRam = false, memoryClass = 128, sdk = 30))
        assertEquals(1, maxPlayers(lowRam = false, memoryClass = 256, sdk = 22))
        assertEquals(3, maxPlayers(lowRam = false, memoryClass = 256, sdk = 23))
    }

    @Test fun cropScalesTheNarrowerAxisUp() {
        assertEquals(1f to 1f, cropScale(16f / 9f, 16f / 9f))
        val (sx, sy) = cropScale(4f / 3f, 16f / 9f) // 4:3 video in a 16:9 box: fill the width, crop top and bottom
        assertEquals(1f, sx, 0.001f)
        assertEquals((16f / 9f) / (4f / 3f), sy, 0.001f)
        val (wx, wy) = cropScale(21f / 9f, 16f / 9f)
        assertEquals((21f / 9f) / (16f / 9f), wx, 0.001f)
        assertEquals(1f, wy, 0.001f)
    }
}
