package home.kiosk

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class DeveloperTest {
    @Test fun redactMasksEveryKeyForm() {
        assertEquals("""{"access_token":"***","x":1}""", redact("""{"access_token":"abc.def","x":1}"""))
        assertEquals("""{"refresh_token": "***"}""", redact("""{"refresh_token": "a b c"}"""))
        assertEquals("""{"webhook_id":"***"}""", redact("""{"webhook_id":"7f3a"}"""))
        assertEquals("token=*** next", redact("token=abc123 next"))
        assertEquals("url?password=***&x=1", redact("url?password=hunter2&x=1"))
        assertEquals("secret: ***", redact("secret: s3cr3t"))
        assertEquals("Authorization: Bearer ***", redact("Authorization: Bearer eyJhbGciOi.payload.sig"))
        assertEquals("auth failed, bearer ***", redact("auth failed, bearer abc"))
    }

    @Test fun redactLeavesOrdinaryTextAlone() {
        for (s in listOf("socket failed: timeout", "token refresh failed: java.io.IOException", "heard hey_jarvis 0.93 ≥ 0.80", "stt-end \"turn off the lights\"")) {
            assertEquals(s, redact(s))
        }
    }

    @Test fun areaOfGroupsTags() {
        for (t in listOf("Voice", "WakeWord", "Assistant")) assertEquals("Voice", areaOf(t))
        for (t in listOf("EspServer", "EspMdns", "SatelliteService", "EspApi")) assertEquals("Satellite", areaOf(t))
        for (t in listOf("HaClient", "MobileApp", "Timers", "Lovelace", "HaAuth", "LiveCamera")) assertEquals("Home Assistant", areaOf(t))
        assertEquals("Updates", areaOf("Updater"))
        assertEquals("Other", areaOf("Intercom"))
    }

    @Test fun logKeepsTheNewest500AndMasksSecrets() {
        AppLog.clear()
        val first = AppLog.seq()
        for (i in 1..600) AppLog.i("T", "m$i")
        val lines = AppLog.lines()
        assertEquals(500, lines.size)
        assertEquals("m101", lines.first().msg)
        assertEquals("m600", lines.last().msg)
        assertEquals(first + 600, AppLog.seq())
        assertTrue(lines.zipWithNext().all { (a, b) -> b.seq == a.seq + 1 })
        AppLog.w("T", "password=hunter2")
        assertEquals("password=***", AppLog.lines().last().msg)
        assertEquals('W', AppLog.lines().last().level)
        AppLog.clear()
        assertTrue(AppLog.lines().isEmpty())
    }

    @Test fun wavHeaderDescribes16kMono16Bit() {
        val h = wavHeader(32_000)
        assertEquals(44, h.size)
        val b = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN)
        fun tag(at: Int) = String(h, at, 4)
        assertEquals("RIFF", tag(0)); assertEquals(36 + 32_000, b.getInt(4)); assertEquals("WAVE", tag(8))
        assertEquals("fmt ", tag(12)); assertEquals(16, b.getInt(16)); assertEquals(1, b.getShort(20).toInt()); assertEquals(1, b.getShort(22).toInt())
        assertEquals(16_000, b.getInt(24)); assertEquals(32_000, b.getInt(28)); assertEquals(2, b.getShort(32).toInt()); assertEquals(16, b.getShort(34).toInt())
        assertEquals("data", tag(36)); assertEquals(32_000, b.getInt(40))
    }

    @Test fun wavSamplesReadsBackWhatWasWritten() {
        val pcm = byteArrayOf(1, 0, -1, 127)
        assertArrayEquals(shortArrayOf(1, 32_767), wavSamples(wavHeader(4) + pcm))
        assertEquals(0, wavSamples(wavHeader(0)).size)
    }

    @Test fun toDeleteKeepsTheNewest() {
        assertEquals(listOf(100L, 200L), toDelete(listOf(300L, 100L, 500L, 200L, 400L), 3).sorted())
        assertEquals(emptyList<Long>(), toDelete(listOf(2L, 1L), 5))
        assertEquals(emptyList<Long>(), toDelete(emptyList(), 3))
    }

    @Test fun boostScalesAndClamps() {
        val same = shortArrayOf(100, -100, 20_000)
        boost(same, 3, 10)
        assertArrayEquals(shortArrayOf(100, -100, 20_000), same)
        val doubled = shortArrayOf(100, -100, 0)
        boost(doubled, 3, 20)
        assertArrayEquals(shortArrayOf(200, -200, 0), doubled)
        val loud = shortArrayOf(Short.MAX_VALUE, Short.MIN_VALUE, 20_000)
        boost(loud, 3, 40)
        assertArrayEquals(shortArrayOf(Short.MAX_VALUE, Short.MIN_VALUE, Short.MAX_VALUE), loud)
        val partial = shortArrayOf(10, 10)
        boost(partial, 1, 20) // only the first n
        assertArrayEquals(shortArrayOf(20, 10), partial)
    }

    @Test fun theMicIsOnlyGivenUpOnAfterThreeErrorsCloseTogether() {
        val f = MicFaults()
        val minute = 60_000L
        assertFalse(f.add(0)); assertFalse(f.add(minute))
        assertFalse(f.add(11 * minute + 1)) // the first two are too old to count
        assertFalse(f.add(12 * minute))
        assertEquals(true, f.add(13 * minute))
        assertFalse(f.add(14 * minute)) // counting starts over once the mic is switched back on
    }

    @Test fun boostLabelsReadNaturally() {
        assertEquals("1×", micBoostLabel(10)); assertEquals("1.5×", micBoostLabel(15)); assertEquals("4×", micBoostLabel(40))
        assertFalse(micBoostLabel(20).contains("."))
    }
}
