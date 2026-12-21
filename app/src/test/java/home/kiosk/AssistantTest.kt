package home.kiosk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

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
        assertEquals(
            listOf("assistant_spirit_head", "assistant_spirit_body", "assistant_spirit_spikes", "assistant_spirit_surface"),
            assistantOptions(ASSISTANT_SPIRIT).map { assistantKey(ASSISTANT_SPIRIT, it.id) },
        )
        assertEquals(AssistantLook(), lookFor(ASSISTANT_SPIRIT) { _, d -> d })
        val stored = mapOf("assistant_spirit_head" to 2, "assistant_spirit_body" to 4, "assistant_spirit_spikes" to 1, "assistant_spirit_surface" to 2)
        val l = lookFor(ASSISTANT_SPIRIT) { k, d -> stored[k] ?: d }
        assertEquals(listOf(2, 4, 1, 2), listOf(l.head, l.body, l.spikes, l.surface))
        // Junk stored values: head and surface fall back (Visitor, Smooth), and the tint is dropped (the feeling's own colours).
        val bad = lookFor(ASSISTANT_SPIRIT) { _, _ -> 99 }
        assertEquals(0, assistantPick(bad.head, 3))
        assertEquals(0, assistantPick(bad.surface, 3))
        fun tintOf(body: Int) = SpiritRig(spiritFig(0)).also { it.setTint(body) }.tint
        assertEquals(-1, tintOf(bad.body))
        assertEquals(-1, tintOf(0))
        assertEquals(-1, tintOf(-1))
        assertEquals(3, tintOf(3))
    }

    @Test fun surfaceDefaultsToSmoothAndPersists() {
        val o = assistantOptions(ASSISTANT_SPIRIT).first { it.id == "surface" }
        assertEquals("Surface", o.label)
        assertEquals(0, o.def)
        assertEquals(listOf(0 to "Smooth", 1 to "CRT lines", 2 to "Dots"), o.choices)
        assertEquals("assistant_spirit_surface", assistantKey(ASSISTANT_SPIRIT, "surface"))
        assertEquals(0, AssistantLook().surface)
        assertEquals(0, lookFor(ASSISTANT_SPIRIT) { _, d -> d }.surface)
        // A stored choice comes back, and only for the Spirit.
        for (v in 0..2) assertEquals(v, lookFor(ASSISTANT_SPIRIT) { k, d -> if (k == "assistant_spirit_surface") v else d }.surface)
        for (s in styles - ASSISTANT_SPIRIT) assertTrue(assistantOptions(s).none { it.id == "surface" })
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

    @Test fun moodAsksForItsAccent() {
        assertEquals("glance", mood(Triple(I, L, 1f)).takeAccent())
        assertEquals("up-nod", mood(Triple(T, S, 1f)).takeAccent())
        assertEquals("shake", mood(Triple(T, E, 1f)).takeAccent())
        assertEquals("tilt", mood(Triple(S, I, 1f)).takeAccent())
        assertEquals(null, mood(Triple(L, T, 1f)).takeAccent())
        assertEquals(null, mood(Triple(E, I, 1f)).takeAccent())
        val m = mood(Triple(I, L, 1f))
        m.takeAccent()
        assertEquals(null, m.takeAccent()) // asked for once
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

    // ---- the Spirit's motion (SpiritMotion.kt) ----

    private fun rig(kind: Int = 0, f: Feeling = Feeling.CALM, seed: Int = 1) = SpiritRig(spiritFig(kind), f, Random(seed))
    private fun SpiritRig.run(sec: Float, dt: Float = 1f / 60) { repeat((sec / dt).toInt()) { step(dt) } }
    private fun fin(a: FloatArray) = a.all { it.isFinite() }

    private fun SpiritRig.finite(): Boolean {
        val p = pose
        return fin(drawn) && fin(feel) && fin(rgb) && fin(A.value) && fin(sprouts.length) && fin(sprouts.place) && fin(sprouts.aim) && fin(sprouts.root) && fin(sprouts.speed) &&
            melt.waves.all { it.front.isFinite() && it.x.isFinite() && it.y.isFinite() && it.z.isFinite() } &&
            fin(floatArrayOf(p.bounce, p.tremble, p.dart, p.stretch, p.yaw, p.roll, p.bodyDX, p.zoom, p.cosY, p.featX, p.featY, p.cx, p.cy, p.breathe, p.sc, p.hsx, p.hsy, p.ey, p.exL, p.exR, p.clear, pop, clock, mind.open, mind.tilt)) &&
            rgb.all { it in 0f..255f }
    }

    @Test fun springsStayFiniteOverARandomSoakAndSettle() {
        val rnd = Random(42)
        for (kind in 0..2) {
            val r = SpiritRig(spiritFig(kind), Feeling.CALM, Random(kind))
            val dots = DotBuckets()
            repeat(20000) { i ->
                if (i % 37 == 0) when (rnd.nextInt(3)) {
                    0 -> r.setFeeling(Feeling.values()[rnd.nextInt(Feeling.values().size)])
                    1 -> r.setMode(AssistantMode.values()[rnd.nextInt(AssistantMode.values().size)])
                    else -> r.accent(rnd.nextInt(SPIRIT_ACCENTS.size))
                }
                r.step(if (rnd.nextInt(50) == 0) 0.1f else 0.004f + rnd.nextFloat() * 0.03f)
                assertTrue("step $i kind $kind", r.finite())
                if (i % 97 == 0) for (head in listOf(true, false)) {
                    r.collectDots(head, dots)
                    assertTrue(dots.xyr.all { fin(it) })
                    assertTrue(dots.total() <= MAX_DOTS)
                }
            }
            // Left alone, everything comes back to rest.
            r.autoAccents = false; r.setMode(AssistantMode.IDLE); r.setFeeling(Feeling.NEUTRAL)
            r.run(25f)
            assertTrue(r.finite())
            assertTrue(r.A.done())
            assertTrue(r.A.value.all { Math.abs(it) < 1e-3f })
            assertTrue(Math.abs(r.pop) < 0.01f)
            assertTrue(r.sprouts.length.all { it < 1f })
            val n = spiritFeel(Feeling.NEUTRAL).v
            for (k in listOf(K.eyeWide, K.eyeTall, K.eyeSize, K.headWide, K.headTall, K.shoulders)) assertEquals(n[k], r.drawn[k], 0.02f)
        }
    }

    @Test fun everyAccentEndsAtRest() {
        assertEquals(15, SPIRIT_ACCENTS.size)
        assertEquals(15, SPIRIT_ACCENTS.map { it.name }.toSet().size)
        for ((idx, a) in SPIRIT_ACCENTS.withIndex()) for (f in listOf(Feeling.CALM, Feeling.DELIGHTED, Feeling.DEFLATED, Feeling.ANGRY)) {
            val r = rig(idx % 3, f); r.autoAccents = false
            r.accent(idx)
            r.run(8f)
            assertTrue("${a.name} queue", r.A.done())
            assertFalse("${a.name} ripple", r.A.rippling)
            for (c in r.A.value.indices) assertTrue("${a.name} channel $c", Math.abs(r.A.value[c]) < 1e-3f)
            assertTrue(r.finite())
        }
    }

    @Test fun accentsMoveTheFigure() {
        val r = rig(); r.autoAccents = false
        r.run(3f)
        r.accent("tilt")
        r.run(0.4f)
        assertTrue(Math.abs(r.drawn[K.roll] - r.feel[K.roll]) > 0.005f)
        assertEquals(-1, spiritAccentIndex("nope"))
    }

    @Test fun autoAccentsFollowTheModeSchedule() {
        fun fires(m: AssistantMode, sec: Float): Int {
            val r = rig(); r.setMode(m)
            var n = 0; var prev = 0f
            repeat((sec * 60).toInt()) { r.step(1f / 60); if (r.A.since < prev) n++; prev = r.A.since }
            return n
        }
        assertEquals(0, fires(AssistantMode.IDLE, 20f))
        assertEquals(0, fires(AssistantMode.THINKING, 20f))
        assertTrue(fires(AssistantMode.SPEAKING, 30f) in 20..55) // every .55 to 1.3 s
        assertTrue(fires(AssistantMode.LISTENING, 30f) in 5..14) // every 2.2 to 4.8 s
    }

    @Test fun curiousEyesStayCloseToNeutralEvenWhileListening() {
        val n = rig(0, Feeling.NEUTRAL); n.autoAccents = false; n.run(8f)
        val c = rig(0, Feeling.NEUTRAL); c.autoAccents = false
        c.setFeeling(Feeling.CURIOUS); c.setMode(AssistantMode.LISTENING); c.run(8f)
        for (f in listOf(n.feel, c.feel, c.drawn)) assertTrue(f[K.eyeSize] > 0f)
        val wide = c.feel[K.eyeWide] * c.feel[K.eyeSize] / (n.feel[K.eyeWide] * n.feel[K.eyeSize])
        val tall = c.feel[K.eyeTall] * c.feel[K.eyeSize] / (n.feel[K.eyeTall] * n.feel[K.eyeSize])
        assertTrue("wide $wide", wide <= 1.25f)
        assertTrue("tall $tall", tall <= 1.25f)
        // The quizzical lid: only curious drops one top lid, and it eases in with the eye numbers.
        assertEquals(1.05f, spiritFeel(Feeling.CURIOUS).v[K.lidUneven], 0f)
        for (f in Feeling.values()) if (f != Feeling.CURIOUS) assertEquals(0f, spiritFeel(f).v[K.lidUneven], 0f)
        assertEquals(1.05f, c.feel[K.lidUneven], 0.01f)
    }

    @Test fun dotLatticeIsCappedAndLeavesTheEyesClear() {
        for (kind in 0..2) {
            val fig = spiritFig(kind); val lat = fig.lattice
            assertTrue("kind $kind", lat.head.n + lat.body.n <= MAX_DOTS)
            assertTrue(lat.head.n > 20 && lat.body.n > 20)
            for (i in 0 until lat.head.n) assertTrue(spiritInsideHead(kind, 60f + lat.head.x[i], 50f + lat.head.y[i]))
            for (i in 0 until lat.body.n) assertTrue(lat.body.y[i] > 74f)
            for (f in Feeling.values()) {
                val r = SpiritRig(fig, f, Random(3)); r.autoAccents = false; r.run(3f)
                val b = DotBuckets(); r.collectDots(true, b)
                assertTrue("$f has dots", b.total() > 0)
                val p = r.pose
                for (q in 0..5) for (j in 0 until b.n[q]) {
                    val x = b.xyr[q][3 * j]; val y = b.xyr[q][3 * j + 1]
                    assertTrue(Math.hypot((x - p.exL).toDouble(), (y - p.ey).toDouble()) >= p.clear)
                    assertTrue(Math.hypot((x - p.exR).toDouble(), (y - p.ey).toDouble()) >= p.clear)
                }
                r.collectDots(false, b)
                assertTrue(b.total() > 0)
            }
        }
    }

    @Test fun feelingTableIsComplete() {
        assertEquals(Feeling.values().size, 11)
        for (f in Feeling.values()) {
            val s = spiritFeel(f)
            assertEquals(K.N, s.v.size)
            assertEquals(27, s.col.size)
            assertTrue(s.col.all { it in 0f..1f })
        }
        assertEquals(K.N, SPIRIT_FIELDS.size)
        // The index constants line up with the names the table is written in.
        for ((name, i) in listOf("eyeWide" to K.eyeWide, "lidUneven" to K.lidUneven, "gazeY" to K.gazeY, "lean" to K.lean, "sproutJolt" to K.sproutJolt, "furOften" to K.furOften, "hue" to K.hue, "tremble" to K.tremble, "pop" to K.pop))
            assertEquals(name, SPIRIT_FIELDS[i])
        val c = spiritFeel(Feeling.CURIOUS).v
        assertEquals(1.02f, c[K.eyeWide], 0f); assertEquals(1f, c[K.eyeTall], 0f); assertEquals(-13f, c[K.eyeTilt], 0f); assertEquals(.95f, c[K.eyeSize], 0f)
        assertEquals(-.12f, c[K.uneven], 0f); assertEquals(.2f, c[K.gazeX], 0f); assertEquals(.35f, c[K.gazeY], 0f)
    }
}
