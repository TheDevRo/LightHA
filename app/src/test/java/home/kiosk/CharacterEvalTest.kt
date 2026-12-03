package home.kiosk

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CharacterEvalTest {
    private fun def(layers: String, states: String, palette: String = "{}") = CharacterDef(
        asObj(
            parseCharacterJson(
                """{"format":"lightha-character","version":1,"name":"T","canvas":{"width":100,"height":50},"palette":$palette,"layers":[$layers],"states":$states}""",
            ),
        ),
    )

    private val box = """{"id":"b","type":"rect","w":10,"h":20,"x":5,"fill":"#000000"}"""

    @Test fun aValidatedCharacterHasItsCanvasAndName() {
        val d = def(box, """{"idle":{}}""")
        assertEquals(100.0, d.width, 0.0)
        assertEquals(50.0, d.height, 0.0)
        assertEquals("T", d.name)
    }

    @Test fun waveShapesAreWhatTheSdkSays() {
        assertEquals(0.0, waveShape("sin", 0.0), 1e-9)
        assertEquals(1.0, waveShape("sin", 0.25), 1e-9)
        assertEquals(1.0, waveShape("triangle", 0.5), 1e-9)
        assertEquals(-1.0, waveShape("triangle", 0.0), 1e-9)
        assertEquals(1.0, waveShape("square", 0.1), 0.0)
        assertEquals(-1.0, waveShape("square", 0.6), 0.0)
        assertEquals(0.0, waveShape("saw", 0.5), 1e-9)
        assertEquals(1.0, waveShape("pulse", 0.05, 0.1), 1e-9)
        assertEquals(0.0, waveShape("pulse", 0.5, 0.1), 0.0)
        assertEquals(waveShape("sin", 0.3), waveShape("sin", 1.3), 1e-9)
    }

    @Test fun easesRunFromZeroToOne() {
        for (name in listOf("linear", "in", "out", "inOut", "step")) {
            assertEquals(name, 0.0, ease(name, 0.0), 0.0)
            assertEquals(name, 1.0, ease(name, 1.0), 1e-12)
            assertEquals(name, 0.0, ease(name, -5.0), 0.0)
        }
        assertEquals(0.125, ease("in", 0.5), 1e-12)
        assertEquals(0.875, ease("out", 0.5), 1e-12)
        assertEquals(0.5, ease("inOut", 0.5), 1e-12)
        assertEquals(0.0, ease("step", 0.99), 0.0)
    }

    @Test fun colorsParseAndSlotsCannotChain() {
        val c = parseColor("#ff000080")!!
        assertEquals(255.0, c.r, 0.0)
        assertEquals(128 / 255.0, c.a, 1e-9)
        assertEquals("#ff000080", colorToHex(c))
        assertEquals("#00ff00", colorToHex(parseColor("@g", mapOf("g" to "#00ff00"))!!))
        assertEquals(null, parseColor("@a", mapOf("a" to "@b", "b" to "#000000")))
        assertEquals(null, parseColor("red"))
        assertEquals(null, parseColor("#12345"))
        assertEquals("#808080", colorToHex(lerpColor(parseColor("#000000")!!, parseColor("#ffffff")!!, 0.5)))
    }

    @Test fun missingStatesFallBackLikeTheSdk() {
        val d = def(box, """{"idle":{},"listening":{}}""")
        assertEquals("idle", resolveState(d, "idle"))
        assertEquals("listening", resolveState(d, "listening"))
        assertEquals("idle", resolveState(d, "thinking"))
        assertEquals("listening", resolveState(d, "speaking"))
        assertEquals("idle", resolveState(d, "error"))
        assertEquals("idle", resolveState(d, "whatever"))
    }

    @Test fun setThenTracksThenWavesThenBinds() {
        val states = """{"idle":{
            "set":{"b":{"x":100,"opacity":0.5}},
            "tracks":[{"layer":"b","prop":"x","keys":[[0,10],[2,30]],"ease":"linear"}],
            "waves":[{"layer":"b","prop":"x","shape":"square","period":1,"amp":5},{"layer":"b","prop":"opacity","shape":"square","period":1,"amp":0}],
            "bind":[{"layer":"b","prop":"y","input":"level","from":[0,1],"to":[0,10]}]
        }}"""
        val d = def(box, states)
        val p = evaluateCharacter(d, "idle", 1.0, 0.5).getValue("b")
        // track gave 20 (replacing the set value), the square wave at t=1 is +1*5 on top, the bind adds 5 to y
        assertEquals(25.0, p["x"] as Double, 1e-9)
        assertEquals(5.0, p["y"] as Double, 1e-9)
        // opacity: set 0.5, then multiplied by (1 + 0 * wave) = 1
        assertEquals(0.5, p["opacity"] as Double, 1e-9)
        assertEquals(listOf(5.0, 10.0), p["pivot"])
    }

    @Test fun tracksLoopUnlessToldNotToAndStepPropsDontBlend() {
        val states = """{"idle":{"tracks":[
            {"layer":"b","prop":"x","keys":[[0,0],[1,10]],"ease":"linear"},
            {"layer":"b","prop":"visible","keys":[[0,true],[1,false],[2,true]]},
            {"layer":"b","prop":"r","keys":[[0,0],[1,10]],"ease":"linear","loop":false}
        ]}}"""
        val d = def(box, states)
        assertEquals(2.5, evaluateCharacter(d, "idle", 3.25).getValue("b")["x"] as Double, 1e-9)
        assertEquals(true, evaluateCharacter(d, "idle", 0.9).getValue("b")["visible"])
        assertEquals(false, evaluateCharacter(d, "idle", 1.5).getValue("b")["visible"])
        assertEquals(10.0, evaluateCharacter(d, "idle", 99.0).getValue("b")["r"] as Double, 0.0)
    }

    @Test fun colorTracksBlendThroughThePalette() {
        val states = """{"idle":{"tracks":[{"layer":"b","prop":"fill","keys":[[0,"@a"],[2,"#ffffff"]],"ease":"linear","loop":false}]}}"""
        val d = def(box, states, palette = """{"a":"#000000"}""")
        assertEquals("#808080", evaluateCharacter(d, "idle", 1.0).getValue("b")["fill"])
        assertEquals("#000000", evaluateCharacter(d, "idle", 0.0).getValue("b")["fill"])
        val swapped = evaluateCharacter(d, "idle", 0.0, 0.0, mapOf("a" to "#336699"))
        assertEquals("#336699", swapped.getValue("b")["fill"])
    }

    @Test fun mixingBlendsNumbersAndColorsAndSwitchesTheRestHalfway() {
        val a = Props().apply { put("x", 0.0); put("fill", "#000000"); put("visible", true); put("frame", 0.0) }
        val b = Props().apply { put("x", 10.0); put("fill", "#ffffff"); put("visible", false); put("frame", 4.0) }
        val mid = mixResolved(mapOf("l" to a), mapOf("l" to b), 0.25).getValue("l")
        assertEquals(2.5, mid["x"] as Double, 1e-9)
        assertEquals("#404040", mid["fill"])
        assertEquals(true, mid["visible"])
        assertEquals(0.0, mid["frame"] as Double, 0.0)
        val late = mixResolved(mapOf("l" to a), mapOf("l" to b), 0.75).getValue("l")
        assertEquals(false, late["visible"])
        assertEquals(4.0, late["frame"] as Double, 0.0)
        assertTrue(mixResolved(mapOf("l" to a), mapOf("l" to b), 1.0).getValue("l") === b)
        assertTrue(mixResolved(mapOf("l" to a), mapOf("l" to b), 0.0).getValue("l") === a)
    }

    @Test fun thePlayerCrossFadesForTheNewStatesTransition() {
        val states = """{"idle":{"set":{"b":{"x":0}}},"thinking":{"transition":1,"set":{"b":{"x":100}}},"error":{"transition":0,"set":{"b":{"x":50}}}}"""
        val player = CharacterPlayer(def(box, states))
        fun x(state: String, now: Double) = player.frame(state, now, 0.0).getValue("b")["x"] as Double
        assertEquals(0.0, x("idle", 10.0), 1e-9)
        assertEquals(0.0, x("thinking", 10.0), 1e-9) // just changed: still all of the old state
        assertEquals(50.0, x("thinking", 10.5), 1e-9)
        assertEquals(100.0, x("thinking", 11.5), 1e-9)
        assertEquals(50.0, x("error", 12.0), 1e-9) // transition 0 cuts
    }

    @Test fun anUnchangedStateDoesNotRestartItsClock() {
        val states = """{"idle":{"tracks":[{"layer":"b","prop":"x","keys":[[0,0],[10,100]],"ease":"linear"}]}}"""
        val player = CharacterPlayer(def(box, states))
        player.frame("idle", 100.0, 0.0)
        assertEquals(30.0, player.frame("idle", 103.0, 0.0).getValue("b")["x"] as Double, 1e-9)
    }

    @Test fun pivotsDefaultToTheShapesCentre() {
        val layers = """
            {"id":"r","type":"rect","w":10,"h":20,"fill":"#000000"},
            {"id":"c","type":"circle","cx":3,"cy":4,"r":1,"fill":"#000000"},
            {"id":"p","type":"path","d":"M0 0 L10 20","fill":"#000000"},
            {"id":"g","type":"polygon","points":[[0,0],[10,0],[10,10]],"fill":"#000000"},
            {"id":"x","type":"pixels","pixel":2,"colors":{"X":"#000000"},"grid":["XXX","XXX"]},
            {"id":"e","type":"rect","w":10,"h":20,"pivot":[1,2],"fill":"#000000"}"""
        val out = evaluateCharacter(def(layers, """{"idle":{}}"""), "idle", 0.0)
        assertEquals(listOf(5.0, 10.0), out.getValue("r")["pivot"])
        assertEquals(listOf(3.0, 4.0), out.getValue("c")["pivot"])
        assertEquals(listOf(5.0, 10.0), out.getValue("p")["pivot"])
        assertEquals(listOf(5.0, 5.0), out.getValue("g")["pivot"])
        assertEquals(listOf(3.0, 2.0), out.getValue("x")["pivot"])
        assertEquals(listOf(1.0, 2.0), out.getValue("e")["pivot"])
    }

    @Test fun pixelFramesWrapAround() {
        val raw = asObj(parseCharacterJson("""{"frames":[["A"],["B"],["C"]]}"""))
        assertEquals(listOf("A"), pixelRows(raw, 0))
        assertEquals(listOf("B"), pixelRows(raw, 4))
        assertEquals(listOf("C"), pixelRows(raw, -1))
    }

    // ---------------------------------------------------------- command_character

    private fun cmd(json: String, ha: String = "http://homeassistant.local:8123") = parseCharacterCommand(JSONObject(json), ha)

    @Test fun aRelativeUrlIsResolvedAgainstHomeAssistantAndGetsItsToken() {
        val c = cmd("""{"url":"/local/lightha/pip.lhchar"}""") as CharacterCommand.Install
        assertEquals("http://homeassistant.local:8123/local/lightha/pip.lhchar", c.url)
        assertTrue(c.sendToken)
        assertTrue(c.select)
        assertEquals(false, c.enable)
        val slash = cmd("""{"url":"/local/pip.lhchar"}""", "https://ha.example.com/") as CharacterCommand.Install
        assertEquals("https://ha.example.com/local/pip.lhchar", slash.url)
    }

    @Test fun anAbsoluteUrlOnHomeAssistantGetsTheTokenAnyOtherDoesNot() {
        val same = cmd("""{"url":"http://homeassistant.local:8123/local/p.lhchar"}""") as CharacterCommand.Install
        assertTrue(same.sendToken)
        val otherHost = cmd("""{"url":"http://example.com:8123/p.lhchar"}""") as CharacterCommand.Install
        assertEquals(false, otherHost.sendToken)
        val otherPort = cmd("""{"url":"http://homeassistant.local:9000/p.lhchar"}""") as CharacterCommand.Install
        assertEquals(false, otherPort.sendToken)
        val lookalike = cmd("""{"url":"http://homeassistant.local.evil.com:8123/p"}""") as CharacterCommand.Install
        assertEquals(false, lookalike.sendToken)
        val https = cmd("""{"url":"https://ha.example.com/local/p"}""", "https://ha.example.com") as CharacterCommand.Install
        assertTrue(https.sendToken)
        val defaultPort = cmd("""{"url":"https://ha.example.com:443/p"}""", "https://ha.example.com") as CharacterCommand.Install
        assertTrue(defaultPort.sendToken)
    }

    @Test fun onlyHttpLinksWithoutCredentialsAreAccepted() {
        for (url in listOf("ftp://x/y", "file:///etc/passwd", "javascript:alert(1)", "//evil.com/x", "not a url", "http://user:pw@host/x", "http://user@homeassistant.local:8123/x")) {
            assertTrue(url, cmd("""{"url":${JSONObject.quote(url)}}""") is CharacterCommand.Invalid)
        }
        assertTrue(cmd("""{"url":"/local/x"}""", "") is CharacterCommand.Invalid)
    }

    @Test fun selectAndEnableAreRead() {
        val c = cmd("""{"url":"/local/x","select":false,"enable":true}""") as CharacterCommand.Install
        assertEquals(false, c.select)
        assertTrue(c.enable)
    }

    @Test fun styleSwitchesAndRemoveDeletes() {
        assertEquals("orb", (cmd("""{"style":"orb"}""") as CharacterCommand.Switch).style)
        assertEquals("pip-0123abcd", (cmd("""{"style":"pip-0123abcd"}""") as CharacterCommand.Switch).style)
        assertTrue(cmd("""{"style":"../x"}""") is CharacterCommand.Invalid)
        assertEquals("pip-0123abcd", (cmd("""{"remove":"pip-0123abcd"}""") as CharacterCommand.Remove).id)
        assertTrue(cmd("""{"remove":"../../x"}""") is CharacterCommand.Invalid)
        assertTrue(cmd("{}") is CharacterCommand.Invalid)
    }

    @Test fun aUrlWinsOverAStyle() {
        assertTrue(cmd("""{"url":"/local/x","style":"orb"}""") is CharacterCommand.Install)
    }
}
