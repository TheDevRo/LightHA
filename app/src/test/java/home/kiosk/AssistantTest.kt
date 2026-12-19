package home.kiosk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantTest {
    @Test fun sizesMapToHeights() {
        assertEquals(88, assistantHeightDp(0))
        assertEquals(120, assistantHeightDp(1))
        assertEquals(152, assistantHeightDp(2))
        assertEquals(120, assistantHeightDp(9))
        assertEquals(102, assistantWidthDp(120)) // 120 * 6 / 7, rounded down
    }

    @Test fun bottomBubbleCharacterIsSmallerThanTheCornerOne() {
        assertEquals(56, assistantFootHeightDp(0))
        assertEquals(72, assistantFootHeightDp(1))
        assertEquals(96, assistantFootHeightDp(2))
        for (i in 0..2) assertTrue(assistantFootHeightDp(i) < assistantHeightDp(i))
    }

    @Test fun bubbleIsClampedToWhatTheScreenLeaves() {
        assertEquals(360, assistantBubbleMaxWidthDp(1280, 152))
        assertEquals(160, assistantBubbleMaxWidthDp(300, 152))
        assertEquals(800 * 2 / 5, assistantBubbleMaxHeightDp(800))
    }

    @Test fun modeFollowsTheVoicePhase() {
        assertEquals(AssistantMode.IDLE, assistantMode(null))
        assertEquals(AssistantMode.LISTENING, assistantMode(VoiceState(VoicePhase.LISTENING)))
        assertEquals(AssistantMode.THINKING, assistantMode(VoiceState(VoicePhase.THINKING)))
        assertEquals(AssistantMode.SPEAKING, assistantMode(VoiceState(VoicePhase.SPEAKING)))
        assertEquals(AssistantMode.ERROR, assistantMode(VoiceState(VoicePhase.ERROR)))
        assertEquals(AssistantMode.IDLE, assistantMode(VoiceState(VoicePhase.DONE)))
    }

    @Test fun blinksBrieflyEveryFewSeconds() {
        assertEquals(0.1f, assistantBlink(0.05f), 0f)
        assertEquals(1f, assistantBlink(1f), 0f)
        assertEquals(0.1f, assistantBlink(3.65f), 0f)
    }

    @Test fun levelStaysInRange() {
        assertEquals(0.7f, assistantLevel(AssistantMode.LISTENING, 0.7f, 1f), 0f)
        assertEquals(1f, assistantLevel(AssistantMode.LISTENING, 5f, 1f), 0f)
        assertEquals(0f, assistantLevel(AssistantMode.IDLE, 0.9f, 1f), 0f)
        for (i in 0..200) assertTrue(assistantLevel(AssistantMode.SPEAKING, 0f, i * 0.05f) in 0f..1f)
    }

    @Test fun orbOutlineHasAllPointsAroundTheCentre() {
        val p = orbPoints(1.3f, 34f, 0.1f, 3f, 60f, 80f)
        assertEquals(ORB_POINTS * 2, p.size)
        for (i in 0 until ORB_POINTS) {
            val d = Math.hypot((p[2 * i] - 60f).toDouble(), (p[2 * i + 1] - 80f).toDouble())
            assertTrue(d in 34.0 * 0.7..34.0 * 1.3)
        }
        // No wobble: the first point is straight to the right of the centre.
        val flat = orbPoints(0f, 30f, 0f, 1f, 10f, 20f, 8)
        assertEquals(40f, flat[0], 0.001f)
        assertEquals(20f, flat[1], 0.001f)
        assertEquals(16, flat.size)
    }

    private val styles = listOf(ASSISTANT_ROBOT, ASSISTANT_DRONE, ASSISTANT_ORB, ASSISTANT_SPIRIT)

    @Test fun spiritKeysDefaultsAndFallbacks() {
        assertEquals(listOf("assistant_spirit_head", "assistant_spirit_body", "assistant_spirit_spikes"), assistantOptions(ASSISTANT_SPIRIT).map { assistantKey(ASSISTANT_SPIRIT, it.id) })
        assertEquals(AssistantLook(), lookFor(ASSISTANT_SPIRIT) { _, d -> d })
        val stored = mapOf("assistant_spirit_head" to 2, "assistant_spirit_body" to 4, "assistant_spirit_spikes" to 1)
        val l = lookFor(ASSISTANT_SPIRIT) { k, d -> stored[k] ?: d }
        assertEquals(Triple(2, 4, 1), Triple(l.head, l.body, l.spikes))
        // Junk stored values: the tint and head fall back (Feelings colours, Visitor).
        val bad = lookFor(ASSISTANT_SPIRIT) { _, _ -> 99 }
        assertEquals(Feeling.CALM.p, spiritTint(Feeling.CALM.p, bad))
        assertEquals(0, assistantPick(bad.head, 3))
        assertEquals(Feeling.CALM.p, spiritTint(Feeling.CALM.p, AssistantLook(body = 0)))
        assertEquals(ASSISTANT_SWATCHES[3].light, spiritTint(Feeling.CALM.p, AssistantLook(body = 3)).c1)
    }

    private fun mood(vararg steps: Triple<AssistantMode, AssistantMode, Float>) = SpiritMood().also { m -> steps.forEach { m.onMode(it.first, it.second, it.third) } }
    private val I = AssistantMode.IDLE
    private val L = AssistantMode.LISTENING
    private val T = AssistantMode.THINKING
    private val S = AssistantMode.SPEAKING
    private val E = AssistantMode.ERROR

    @Test fun moodFollowsTheMode() {
        assertEquals(Feeling.CALM, SpiritMood().feeling(0f))
        assertEquals(Feeling.CURIOUS, mood(Triple(I, L, 1f)).feeling(1f))
        assertEquals(Feeling.NEUTRAL, mood(Triple(L, T, 1f)).feeling(1f))
        assertEquals(Feeling.WARM, mood(Triple(T, S, 1f)).feeling(1f))
    }

    @Test fun errorStartlesThenDeflates() {
        val m = mood(Triple(T, E, 5f))
        assertEquals(Feeling.STARTLED, m.feeling(5.3f))
        assertEquals(Feeling.DEFLATED, m.feeling(5.7f))
        assertEquals(Feeling.DEFLATED, m.feeling(60f)) // stays deflated while the error lasts
    }

    @Test fun finishingADelightedBeatThenRests() {
        for (from in listOf(L, T, S)) {
            val m = mood(Triple(from, I, 10f))
            assertEquals(Feeling.DELIGHTED, m.feeling(11f))
            assertTrue(m.busy(11.4f))
            assertEquals(Feeling.CALM, m.feeling(11.6f))
        }
    }

    @Test fun recoveringFromAnErrorHoldsDeflatedForThreeSeconds() {
        val m = mood(Triple(E, I, 10f))
        assertEquals(Feeling.DEFLATED, m.feeling(12.9f))
        assertEquals(Feeling.CALM, m.feeling(13.1f))
    }

    @Test fun moodIsBusyOnlyWhileEasingOrHolding() {
        val m = SpiritMood()
        assertFalse(m.busy(0f))
        m.onMode(S, I, 10f)
        assertTrue(m.busy(10.2f))
        assertTrue(m.busy(11f)) // holding
        assertTrue(m.busy(11.6f)) // easing back to calm
        assertFalse(m.busy(12.3f))
        m.onMode(I, L, 20f)
        assertTrue(m.busy(20.3f))
        assertFalse(m.busy(21f))
    }

    @Test fun moodEasesBetweenFeelings() {
        val m = mood(Triple(I, T, 0f))
        assertEquals(Feeling.CALM.p, m.params(0f))
        assertEquals(Feeling.NEUTRAL.p, m.params(0.6f))
        val mid = m.params(0.3f)
        assertTrue(mid.lid < Feeling.CALM.p.lid && mid.lid > Feeling.NEUTRAL.p.lid)
    }

    @Test fun blendEndpointsAndClamping() {
        val a = Feeling.CALM.p; val b = Feeling.ANGRY.p
        assertEquals(a, blendFeel(a, b, 0f))
        assertEquals(b, blendFeel(a, b, 1f))
        assertEquals(a, blendFeel(a, b, -3f))
        assertEquals(b, blendFeel(a, b, 7f))
        val h = blendFeel(a, b, 0.5f)
        assertEquals((a.lid + b.lid) / 2, h.lid, 1e-6f)
        assertEquals(0xFF, (h.c1 ushr 24) and 255)
    }

    @Test fun gesturesStartAndEndAtRest() {
        val len = mapOf(SPIRIT_NOD to 0.55f, SPIRIT_SHAKE to 0.8f, SPIRIT_TILT to 1.1f, SPIRIT_GLANCE to 0.8f)
        for ((k, d) in len) {
            assertTrue(spiritGesture(k, 0f).all { it == 0f })
            assertTrue(spiritGesture(k, d).all { Math.abs(it) < 1e-3f })
            assertTrue(spiritGesture(k, d + 1f).all { it == 0f })
            assertTrue(spiritGesture(k, -1f).all { it == 0f })
        }
        assertEquals(4.5f, spiritGesture(SPIRIT_NOD, 0.275f)[1], 1e-3f)
        assertEquals(-1.1f, spiritGesture(SPIRIT_GLANCE, 0.4f, -1f)[3], 1e-3f)
    }

    @Test fun nodsOnLoudSyllablesWithACooldown() {
        val m = SpiritMood()
        m.onMode(T, S, 0f)
        m.onLevel(S, 0.9f, 1f)
        assertTrue(m.offsets(1.2f)[1] > 0f)
        m.onLevel(S, 0.5f, 1.1f)
        m.onLevel(S, 0.9f, 1.3f) // rising again, but inside the cooldown
        assertEquals(m.offsets(1.3f)[1], spiritGesture(SPIRIT_NOD, 0.3f)[1], 1e-6f)
    }

    @Test fun defaultLookIsTodaysColours() {
        val robot = bodyColors(AssistantLook(), ASSISTANT_ROBOT)
        assertEquals(0xFF3A3E48.toInt(), robot.light)
        assertEquals(0xFF23262D.toInt(), robot.dark)
        val drone = bodyColors(AssistantLook(), ASSISTANT_DRONE)
        assertEquals(0xFFE9EBEF.toInt(), drone.light)
        assertEquals(0xFFAEB3BD.toInt(), drone.dark)
        assertEquals(null, accentSwatch(AssistantLook()))
        assertEquals(1f, glowScale(AssistantLook()), 0f)
        // Nothing stored: every character's look is the default one.
        for (s in styles) assertEquals(AssistantLook(), lookFor(s) { _, d -> d })
    }

    @Test fun everyPaletteIndexResolvesToALightAndDarkPair() {
        assertEquals(11, ASSISTANT_SWATCHES.size)
        assertEquals(ASSISTANT_SWATCHES.size, ASSISTANT_SWATCHES.map { it.name }.toSet().size)
        for (i in ASSISTANT_SWATCHES.indices) {
            val s = bodyColors(AssistantLook(body = i), ASSISTANT_ROBOT)
            assertEquals(ASSISTANT_SWATCHES[i].light, s.light)
            assertEquals(ASSISTANT_SWATCHES[i].dark, s.dark)
            assertTrue(s.light != s.dark)
            assertEquals(s.light, bodyColors(AssistantLook(body = i), ASSISTANT_DRONE).light)
        }
        assertEquals(ASSISTANT_SWATCHES[3].light, accentSwatch(AssistantLook(accent = 3))!!.light)
    }

    @Test fun outOfRangeValuesFallBackToTheDefault() {
        for (bad in listOf(-7, -1, 11, 99)) {
            assertEquals(0xFF3A3E48.toInt(), bodyColors(AssistantLook(body = bad), ASSISTANT_ROBOT).light)
            assertEquals(0xFFE9EBEF.toInt(), bodyColors(AssistantLook(body = bad), ASSISTANT_DRONE).light)
            assertEquals(null, accentSwatch(AssistantLook(accent = bad)))
        }
        assertEquals(null, accentSwatch(AssistantLook(accent = 0))) // Graphite can't light a face
        assertEquals(0, assistantPick(3, 3))
        assertEquals(0, assistantPick(-2, 3))
        assertEquals(2, assistantPick(2, 3))
        assertEquals(1f, glowScale(AssistantLook(glow = 42)), 0f)
        // Garbage in every pref still resolves to the default look's colours.
        for (s in styles) {
            val l = lookFor(s) { _, _ -> 99 }
            assertEquals(bodyColors(AssistantLook(), s).light, bodyColors(l, s).light)
            assertEquals(null, accentSwatch(l))
        }
    }

    @Test fun glowScalesTheHalo() {
        assertEquals(0.6f, glowScale(AssistantLook(glow = 0)), 0f)
        assertEquals(1f, glowScale(AssistantLook(glow = 1)), 0f)
        assertEquals(1.4f, glowScale(AssistantLook(glow = 2)), 0f)
    }

    @Test fun eachCharacterKeepsItsOwnPrefKeys() {
        val keys = styles.flatMap { s -> assistantOptions(s).map { assistantKey(s, it.id) } }
        assertEquals(keys.size, keys.toSet().size)
        assertTrue(keys.all { it.startsWith("assistant_") })
        assertTrue("assistant_robot_body" in keys && "assistant_drone_rotors" in keys && "assistant_orb_core" in keys)
        // Changing the robot's body doesn't touch the drone's.
        val stored = mapOf("assistant_robot_body" to 5)
        assertEquals(5, lookFor(ASSISTANT_ROBOT) { k, d -> stored[k] ?: d }.body)
        assertEquals(-1, lookFor(ASSISTANT_DRONE) { k, d -> stored[k] ?: d }.body)
    }

    @Test fun optionDefaultsAreAmongTheirChoices() {
        for (s in styles) for (o in assistantOptions(s)) {
            if (o.choices.isNotEmpty()) assertTrue("${o.id} default", o.choices.any { it.first == o.def })
            else assertEquals(-1, o.def)
        }
    }
}
