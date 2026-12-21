package home.kiosk

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FeaturesTest {
    private fun e(id: String, state: String, attrs: String = "{}") = Entity(id, state, JSONObject(attrs))
    private fun f(json: String) = JSONObject(json)
    private fun labels(l: List<Feat>) = (l.single() as Feat.Buttons).opts.map { it.label }

    @Test fun hvacModesRespectSubsetAndOrder() {
        val c = e("climate.a", "heat", """{"hvac_modes":["off","heat","cool","auto"]}""")
        assertEquals(listOf("Cool", "Heat"), labels(featureOf(f("""{"type":"climate-hvac-modes","hvac_modes":["cool","heat","dry"]}"""), c)))
        assertEquals(listOf("Off", "Heat", "Cool", "Auto"), labels(featureOf(f("""{"type":"climate-hvac-modes"}"""), c)))
        assertTrue(featureOf(f("""{"type":"climate-preset-modes","style":"dropdown"}"""), e("climate.a", "heat", """{"preset_modes":["eco"]}""")).single() is Feat.Dropdown)
    }

    @Test fun coverButtonsFollowSupportedFeatures() {
        assertEquals(listOf("Open", "Close"), labels(featureOf(f("""{"type":"cover-open-close"}"""), e("cover.c", "open", """{"supported_features":3}"""))))
        assertTrue(featureOf(f("""{"type":"cover-position"}"""), e("cover.c", "open", """{"supported_features":3}""")).isEmpty())
    }

    @Test fun sliderDataIsScaled() {
        val s = featureOf(f("""{"type":"media-player-volume-slider"}"""), e("media_player.m", "on", """{"supported_features":4,"volume_level":0.3}""")).single() as Feat.Slide
        assertEquals(30.0, s.value, 0.001)
        assertEquals(0.5, s.data(50.0).getDouble("volume_level"), 0.001)
        assertEquals(40, (featureOf(f("""{"type":"light-brightness"}"""), e("light.l", "on", """{"supported_color_modes":["brightness"],"brightness":102}""")).single() as Feat.Slide).value.toInt())
        assertTrue(featureOf(f("""{"type":"light-brightness"}"""), e("light.l", "on", """{"supported_color_modes":["onoff"]}""")).isEmpty())
    }

    @Test fun serviceMapping() {
        val o = (featureOf(f("""{"type":"fan-oscillate"}"""), e("fan.f", "on", """{"supported_features":2,"oscillating":true}""")).single() as Feat.Buttons).opts.single()
        assertEquals("oscillate", o.service)
        assertEquals(false, o.data!!.getBoolean("oscillating"))
        val v = (featureOf(f("""{"type":"vacuum-commands","commands":["start_pause","locate"]}"""), e("vacuum.v", "cleaning", """{"supported_features":12804}""")).single() as Feat.Buttons).opts
        assertEquals(listOf("pause", "locate"), v.map { it.service })
    }

    @Test fun alarmNeedingCodeAndUnknownTypesDrawNothing() {
        assertTrue(featureOf(f("""{"type":"alarm-modes"}"""), e("alarm_control_panel.a", "disarmed", """{"supported_features":3,"code_format":"number"}""")).isEmpty())
        assertTrue(featureOf(f("""{"type":"trend-graph"}"""), e("sensor.s", "1")).isEmpty())
        assertTrue(featuresOf(f("""{"features":[{"type":"toggle"}]}"""), e("light.l", "unavailable")).isEmpty())
        assertEquals(0.5f, (featureOf(f("""{"type":"bar-gauge","max":200}"""), e("sensor.s", "100")).single() as Feat.Bar).fraction, 0.001f)
    }

    @Test fun sliderSteps() {
        assertEquals(9, stepsOf(0.0, 100.0, 10.0))
        assertEquals(0, stepsOf(0.0, 100.0, 1.0))
    }
}
