package home.kiosk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class CharacterFormatTest {
    private fun layer(i: Int) = """{"id":"l$i","type":"rect","w":10,"h":10,"fill":"#ffffff"}"""

    private fun char(layers: String = layer(0), states: String = """{"idle":{}}""", extra: String = "") =
        """{"format":"lightha-character","version":1,"name":"T","canvas":{"width":100,"height":100},"layers":[$layers],"states":$states$extra}"""

    private fun check(json: String) = validateCharacter(parseCharacterJson(json))

    private fun CharacterCheck.paths() = errors.map { it.path }

    @Test fun aSmallCharacterIsValid() {
        val c = check(char())
        assertTrue(c.errors.toString(), c.ok)
    }

    @Test fun notAnObjectIsRejected() {
        assertEquals(listOf(""), validateCharacter(parseCharacterJson("[1]")).paths())
    }

    @Test fun wrongFormatAndVersionAreReportedAtTheirPaths() {
        val c = check(char().replace("lightha-character", "other").replace("\"version\":1", "\"version\":2"))
        assertTrue(c.paths().containsAll(listOf("/format", "/version")))
    }

    @Test fun badImagePathsAreRejected() {
        val bad = mapOf(
            "up" to "../x.png", "url" to "http://example.com/x.png", "scheme" to "file:x.png", "abs" to "/x.png",
            "back" to "a\\\\b.png", "dots" to "a/../b.png", "ext" to "x.txt", "empty" to "a//b.png",
        )
        val assets = bad.entries.joinToString(",") { "\"${it.key}\":{\"src\":\"${it.value}\"}" }
        val c = check(char(extra = ""","assets":{$assets}"""))
        for (k in bad.keys) assertTrue("$k should be rejected: ${c.paths()}", "/assets/$k/src" in c.paths())
    }

    @Test fun aGoodAssetNeedsItsFile() {
        val json = char(layers = """{"id":"p","type":"image","asset":"a","w":10,"h":10}""", extra = ""","assets":{"a":{"src":"img/a.png"}}""")
        assertTrue(validateCharacter(parseCharacterJson(json), mapOf("img/a.png" to PngInfo(16, 16, 100))).ok)
        assertEquals(listOf("/assets/a/src"), validateCharacter(parseCharacterJson(json), emptyMap()).paths())
        val big = validateCharacter(parseCharacterJson(json), mapOf("img/a.png" to PngInfo(4096, 16, 100)))
        assertEquals(listOf("/assets/a/src"), big.paths())
    }

    @Test fun tooManyLayersAreRejected() {
        val c = check(char(layers = (0..300).joinToString(",") { layer(it) }))
        assertEquals(listOf("/layers"), c.paths())
        assertTrue(c.errors[0].message.startsWith("too many layers"))
        assertTrue(check(char(layers = (0 until 300).joinToString(",") { layer(it) })).ok)
    }

    @Test fun nestingDeeperThanEightGroupsIsRejected() {
        var inner = layer(99)
        for (i in 0 until 9) inner = """{"id":"g$i","type":"group","children":[$inner]}"""
        val c = check(char(layers = inner))
        assertTrue(c.errors.toString(), c.paths().any { it.endsWith("/children") && it.count { ch -> ch == '/' } >= 15 })
    }

    @Test fun unknownTypeNamesTheLayer() {
        val c = check(char(layers = """{"id":"a","type":"star"}"""))
        assertEquals(listOf("/layers/0/type"), c.paths())
    }

    @Test fun duplicateIdsAreRejected() {
        val c = check(char(layers = layer(0) + "," + layer(0)))
        assertEquals(listOf("/layers/1/id"), c.paths())
    }

    @Test fun badColorsAreRejected() {
        val c = check(char(layers = """{"id":"a","type":"rect","w":1,"h":1,"fill":"red","stroke":"@nope"}"""))
        assertEquals(listOf("/layers/0/fill", "/layers/0/stroke"), c.paths())
        assertTrue(check(char(layers = """{"id":"a","type":"rect","w":1,"h":1,"fill":"#12345678"}""")).ok)
        assertFalse(check(char(layers = """{"id":"a","type":"rect","w":1,"h":1,"fill":"#1234567"}""")).ok)
    }

    @Test fun badWavesAreRejected() {
        val waves = """[{"layer":"l0","prop":"x","shape":"zigzag","period":0},{"layer":"nope","prop":"fill","period":1},{"layer":"l0","prop":"x","period":1,"amp":99999}]"""
        val c = check(char(states = """{"idle":{"waves":$waves}}"""))
        assertEquals(
            setOf("/states/idle/waves/0/shape", "/states/idle/waves/0/period", "/states/idle/waves/1/layer", "/states/idle/waves/1/prop", "/states/idle/waves/2/amp"),
            c.paths().toSet(),
        )
    }

    @Test fun idleStateIsRequired() {
        assertEquals(listOf("/states/idle"), check(char(states = """{"error":{}}""")).paths())
    }

    @Test fun tracksNeedIncreasingKeyTimes() {
        val t = """[{"layer":"l0","prop":"x","keys":[[0,1],[0,2]]}]"""
        assertEquals(listOf("/states/idle/tracks/0/keys/1"), check(char(states = """{"idle":{"tracks":$t}}""")).paths())
    }

    @Test fun pixelGridsNeedAColorForEveryCharacter() {
        val l = """{"id":"p","type":"pixels","colors":{"X":"#ffffff"},"grid":["XY","X."]}"""
        val c = check(char(layers = l))
        assertEquals(listOf("/layers/0/grid"), c.paths())
        assertTrue(c.errors[0].message.contains("'Y'"))
    }

    @Test fun unknownPropertiesAreOnlyWarnings() {
        val c = check(char(extra = ""","mood":1""").replace("\"w\":10", "\"w\":10,\"glow\":2"))
        assertTrue(c.ok)
        assertTrue(c.warnings.map { it.path }.containsAll(listOf("/mood", "/layers/0/glow")))
    }

    @Test fun pathsAreEscapedLikeJsonPointers() {
        val c = check(char(states = """{"idle":{"set":{"l0":{"a/b":1}}}}"""))
        assertEquals(listOf("/states/idle/set/l0/a~1b"), c.paths())
    }

    @Test fun trailingTextAfterTheJsonIsRejected() {
        try { parseCharacterJson("{} x"); fail("should not parse") } catch (e: IllegalArgumentException) { }
        try { parseCharacterJson("{\"a\":"); fail("should not parse") } catch (e: IllegalArgumentException) { }
        assertNotNull(parseCharacterJson("  {}  \n"))
    }

    // ----------------------------------------------------------------- path data

    @Test fun everyPathCommandParses() {
        val p = parsePathData("M0 0 L10 0 H20 V30 C1 2 3 4 5 6 Q1 2 3 4 A5 5 0 0 1 10 10 Z")
        assertTrue(p.error, p.ok)
        assertEquals("MLHVCQAZ", p.commands.map { it.cmd }.joinToString(""))
        assertEquals(6, p.commands[4].args.size)
    }

    @Test fun relativeCommandsResolveFromTheCurrentPoint() {
        val ops = pathOps("M10 10 l5 5 h5 v5 c1 1 2 2 3 3 q1 1 2 2 z")
        assertEquals("MLLLCQZ", ops.map { it.kind }.joinToString(""))
        assertEquals(listOf(15.0, 15.0), ops[1].v.toList())
        assertEquals(listOf(20.0, 15.0), ops[2].v.toList())
        assertEquals(listOf(20.0, 20.0), ops[3].v.toList())
        assertEquals(listOf(21.0, 21.0, 22.0, 22.0, 23.0, 23.0), ops[4].v.toList())
        assertEquals(listOf(24.0, 24.0, 25.0, 25.0), ops[5].v.toList())
    }

    @Test fun extraNumbersRepeatTheCommand() {
        assertEquals("MLL", parsePathData("M0 0 10 10 20 20").commands.map { it.cmd }.joinToString(""))
        assertEquals("mll", parsePathData("m0 0 1 1 2 2").commands.map { it.cmd }.joinToString(""))
        assertEquals("MLL", parsePathData("M0,0 L1,1 2-3").commands.map { it.cmd }.joinToString(""))
    }

    @Test fun anArcBecomesCubicCurvesThroughTheRightPoints() {
        val ops = pathOps("M0 0 A10 10 0 0 1 20 0")
        assertEquals("MCC", ops.map { it.kind }.joinToString(""))
        // Half a circle, clockwise on screen: up to the top, then down to the end point.
        assertEquals(10.0, ops[1].v[4], 1e-9)
        assertEquals(-10.0, ops[1].v[5], 1e-9)
        assertEquals(20.0, ops[2].v[4], 1e-9)
        assertEquals(0.0, ops[2].v[5], 1e-9)
    }

    @Test fun anArcWithNoRadiusIsAStraightLine() {
        val ops = pathOps("M0 0 A0 5 0 0 1 20 0")
        assertEquals("ML", ops.map { it.kind }.joinToString(""))
    }

    @Test fun badPathDataIsRejectedWithAReason() {
        assertFalse(parsePathData("").ok)
        assertEquals("path data must start with 'M'", parsePathData("L0 0").error)
        assertEquals("unsupported path command 'S'", parsePathData("M0 0 S1 2 3 4").error)
        assertFalse(parsePathData("M0 0 L1").ok)
        assertEquals("arc flags must be 0 or 1", parsePathData("M0 0 A1 1 0 2 0 1 1").error)
        assertFalse(parsePathData("M0 0 L1 1 #").ok)
        assertTrue(pathOps("L0 0").isEmpty())
    }

    @Test fun pathBoundsCoverEndAndControlPoints() {
        val b = pathBounds("M0 0 L10 20 L-5 5")!!
        assertEquals(-5.0, b.minX, 0.0); assertEquals(10.0, b.maxX, 0.0)
        assertEquals(0.0, b.minY, 0.0); assertEquals(20.0, b.maxY, 0.0)
        assertNull(pathBounds("nope"))
    }
}
