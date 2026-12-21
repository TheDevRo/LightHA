package home.kiosk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoBrightnessTest {
    @Test fun curveRunsFromMinToMaxOnALogScale() {
        assertEquals(0.1f, luxToBrightness(0f, 0.1f, 1f), 0.001f)
        assertEquals(0.1f, luxToBrightness(-5f, 0.1f, 1f), 0.001f)
        assertEquals(1f, luxToBrightness(10_000f, 0.1f, 1f), 0.001f)
        assertEquals(1f, luxToBrightness(80_000f, 0.1f, 1f), 0.001f)
        assertEquals(0.55f, luxToBrightness(99f, 0.1f, 1f), 0.001f) // log10(100)/4 = half way
    }

    @Test fun minAboveMaxDoesNotInvert() = assertEquals(0.5f, luxToBrightness(10_000f, 0.5f, 0.2f), 0.001f)

    @Test fun waitsForAStableReadingThenStepsSlowly() {
        val s = BrightnessSmoother()
        assertEquals(0.2f, s.next(0.2f, 0), 0f)
        assertEquals(0.2f, s.next(0.8f, 1000), 0f)
        assertEquals(0.2f, s.next(0.8f, 2000), 0f)
        assertEquals(0.2f, s.next(0.8f, 3999), 0f)
        val a = s.next(0.8f, 4000)
        assertTrue(a > 0.2f && a <= 0.2f + 0.04f + 0.001f)
        val b = s.next(0.8f, 5000)
        assertEquals(a + 0.04f, b, 0.001f)
    }

    @Test fun aFlickerRestartsTheWait() {
        val s = BrightnessSmoother()
        s.next(0.2f, 0)
        s.next(0.8f, 1000)
        s.next(0.2f, 3000) // back to where it was: pending resets
        assertEquals(0.2f, s.next(0.8f, 5000), 0f)
        assertEquals(0.2f, s.next(0.8f, 7999), 0f)
    }

    @Test fun smallJittersAreIgnored() {
        val s = BrightnessSmoother()
        s.next(0.5f, 0)
        listOf(0.51f, 0.49f, 0.52f).forEachIndexed { i, t -> assertEquals(0.5f, s.next(t, 4000L + i * 1000), 0.03f) }
    }
}
