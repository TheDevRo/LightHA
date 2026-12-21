package home.kiosk

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickWinsTest {
    private fun j(s: String) = JSONObject(s)
    private fun met(cond: String, env: RuleEnv?) = conditionsMet(JSONArray("[$cond]"), "", emptyMap(), env)
    private val env = RuleEnv(widthDp = 1280, userId = "u1", location = "home", secOfDay = 22 * 3600, weekday = 2)

    @Test fun assistAndUrlActs() {
        assertEquals(Act.Assist, parseAct(j("""{"action":"assist"}"""), null))
        assertEquals(Act.Url("https://x.io/a"), parseAct(j("""{"action":"url","url_path":" https://x.io/a "}"""), null))
        assertEquals(Act.None, parseAct(j("""{"action":"url"}"""), null))
    }

    @Test fun mediaQueries() {
        assertTrue(mediaQueryMatches("(min-width: 1024px)", 1280))
        assertFalse(mediaQueryMatches("(min-width: 1024px)", 800))
        assertTrue(mediaQueryMatches("(max-width:600px)", 600))
        assertTrue(mediaQueryMatches("(min-width: 600px) and (max-width: 1000px)", 800))
        assertFalse(mediaQueryMatches("(min-width: 600px) and (max-width: 1000px)", 1200))
        assertTrue(mediaQueryMatches("(max-width: 500px), (min-width: 1200px)", 1280))
        assertTrue(mediaQueryMatches("(prefers-color-scheme: dark)", 100)) // unknown feature: met
    }

    @Test fun screenUserConditions() {
        assertTrue(met("""{"condition":"screen","media_query":"(min-width: 1024px)"}""", env))
        assertFalse(met("""{"condition":"screen","media_query":"(max-width: 700px)"}""", env))
        assertTrue(met("""{"condition":"user","users":["u1","u2"]}""", env))
        assertFalse(met("""{"condition":"user","users":["u2"]}""", env))
        assertFalse(met("""{"condition":"user","users":["u1"]}""", env.copy(userId = null)))
    }

    @Test fun rulesOffCountAsMet() {
        assertTrue(met("""{"condition":"user","users":["nobody"]}""", null))
        assertTrue(met("""{"condition":"time","after":"23:00"}""", null))
    }

    @Test fun timeConditions() {
        assertTrue(met("""{"condition":"time","after":"21:00","before":"23:00"}""", env))
        assertFalse(met("""{"condition":"time","after":"06:00","before":"07:30:00"}""", env))
        assertTrue(met("""{"condition":"time","after":"21:00"}""", env))
        assertFalse(met("""{"condition":"time","before":"21:00"}""", env))
        // past midnight
        assertTrue(met("""{"condition":"time","after":"20:00","before":"06:00"}""", env))
        assertTrue(met("""{"condition":"time","after":"20:00","before":"06:00"}""", env.copy(secOfDay = 3600)))
        assertFalse(met("""{"condition":"time","after":"20:00","before":"06:00"}""", env.copy(secOfDay = 12 * 3600)))
        // weekdays: 2 = Wednesday
        assertTrue(met("""{"condition":"time","weekdays":["wed","sat"]}""", env))
        assertFalse(met("""{"condition":"time","weekdays":["mon","tue"]}""", env))
        assertEquals(22 * 3600, secondsOfDay("22:00"))
        assertNull(secondsOfDay("soon"))
    }

    @Test fun locationConditions() {
        assertTrue(met("""{"condition":"location","locations":["home"]}""", env))
        assertTrue(met("""{"condition":"location","locations":["zone.home"]}""", env))
        assertFalse(met("""{"condition":"location","locations":["not_home","work"]}""", env))
        assertTrue(met("""{"condition":"location","locations":["not_home"]}""", env.copy(location = "not_home")))
        assertFalse(met("""{"condition":"location","locations":["home"]}""", env.copy(location = null)))
        val states = mapOf("person.a" to Entity("person.a", "work", j("""{"user_id":"u1"}""")), "person.b" to Entity("person.b", "home", j("""{"user_id":"u2"}""")))
        assertEquals("work", userLocation("u1", states))
        assertNull(userLocation("u3", states))
    }

    @Test fun rulesNestInAndOrNot() {
        assertTrue(met("""{"condition":"or","conditions":[{"condition":"user","users":["x"]},{"condition":"screen","media_query":"(min-width: 1px)"}]}""", env))
        assertFalse(met("""{"condition":"not","conditions":[{"condition":"user","users":["u1"]}]}""", env))
    }

    @Test fun specialEntityRows() {
        val card = j(
            """{"type":"entities","entities":["light.a",{"type":"divider"},{"type":"section","label":"Hi"},{"type":"weblink","url":"/x"},
               {"type":"call-service","name":"Go","service":"light.turn_on"},{"entity":"sensor.b"},{"type":"mystery"}]}""",
        )
        assertEquals(listOf("light.a", "sensor.b"), entityRows(card).map { it.text("entity") })
        assertEquals(listOf("light.a", "divider", "section", "weblink", "call-service", "sensor.b"), entityRows(card, true).map { it.text("entity").ifEmpty { it.text("type") } })
    }

    @Test fun extraCardRenderers() {
        assertEquals(Renderer.VERTICAL, rendererOf(j("""{"type":"custom:stack-in-card","cards":[]}""")))
        assertEquals(Renderer.HORIZONTAL, rendererOf(j("""{"type":"custom:stack-in-card","mode":"horizontal"}""")))
        assertEquals(Renderer.VERTICAL, rendererOf(j("""{"type":"custom:vertical-stack-in-card"}""")))
        assertEquals(Renderer.HEADING, rendererOf(j("""{"type":"custom:mushroom-title-card","title":"x"}""")))
        assertEquals(Renderer.CHIPS, rendererOf(j("""{"type":"custom:mushroom-chips-card"}""")))
        assertEquals(Renderer.GRAPH, rendererOf(j("""{"type":"custom:apexcharts-card"}""")))
        assertEquals(Renderer.ENTITY, rendererOf(j("""{"type":"custom:bubble-card","card_type":"button","entity":"light.a"}""")))
        assertEquals(Renderer.BUTTON, rendererOf(j("""{"type":"custom:bubble-card","card_type":"button","tap_action":{"action":"assist"}}""")))
        assertEquals(Renderer.SEPARATOR, rendererOf(j("""{"type":"custom:bubble-card","card_type":"separator","name":"Lights"}""")))
    }

    @Test fun apexSeriesBecomeGraphLines() {
        val g = apexAsGraph(j("""{"type":"custom:apexcharts-card","graph_span":"7d","series":[{"entity":"sensor.a","name":"A"},{"name":"no entity"}]}"""))
        assertEquals(168.0, g.getDouble("hours_to_show"), 0.0)
        assertEquals(listOf("sensor.a"), graphLines(g).map { it.id })
        assertEquals(24.0, apexAsGraph(j("""{"series":[]}""")).getDouble("hours_to_show"), 0.0)
    }

    @Test fun cssColors() {
        assertEquals(0xFFFF9800.toInt(), parseCssColor("#ff9800"))
        assertEquals(0xFFAABBCC.toInt(), parseCssColor("#abc"))
        assertEquals(0x80112233.toInt(), parseCssColor("#11223380"))
        assertEquals(0xFF010203.toInt(), parseCssColor("rgb(1, 2, 3)"))
        assertEquals(0x80FF0000.toInt(), parseCssColor("rgba(255,0,0,0.5)"))
        assertNull(parseCssColor("var(--primary-color)"))
        assertNull(parseCssColor("red"))
        assertNull(parseCssColor("rgb(300,0,0)"))
        assertNull(parseCssColor(null))
    }

    @Test fun themeColours() {
        val dark = haColorsOf(j("""{"primary-color":"#03a9f4","primary-background-color":"#111111","card-background-color":"rgb(30,30,30)","secondary-text-color":"var(--x)"}"""))
        assertEquals(0xFF03A9F4.toInt(), dark.accent)
        assertEquals(0xFF111111.toInt(), dark.bg)
        assertEquals(0xFF1E1E1E.toInt(), dark.card)
        assertNull(dark.textDim)
        // accent-color is the fallback accent; modes.dark overrides the top level
        assertEquals(0xFF00FF00.toInt(), haColorsOf(j("""{"accent-color":"#00ff00"}""")).accent)
        assertEquals(0xFF222222.toInt(), haColorsOf(j("""{"primary-background-color":"#ffffff","modes":{"dark":{"primary-background-color":"#222222"}}}""")).bg)
        // a light theme keeps only the accent
        val light = haColorsOf(j("""{"primary-color":"#e91e63","primary-background-color":"#fafafa","card-background-color":"#ffffff","secondary-text-color":"#727272"}"""))
        assertEquals(0xFFE91E63.toInt(), light.accent)
        assertNull(light.bg); assertNull(light.card); assertNull(light.textDim)
    }
}
