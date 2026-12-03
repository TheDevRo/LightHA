package home.kiosk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

/**
 * The Kotlin evaluator must give the numbers sdk/lib/character.js gives. app/src/test/resources/character-golden.json is
 * written by sdk/tools/golden.mjs from the JavaScript library; every sample in it is checked here.
 */
class CharacterGoldenTest {
    private val skipped = setOf("type", "children", "d", "points", "grid", "frames", "text", "asset")

    private fun golden(): Map<*, *> {
        val text = javaClass.getResourceAsStream("/character-golden.json")!!.readBytes().toString(Charsets.UTF_8)
        return parseCharacterJson(text) as Map<*, *>
    }

    private fun source(rel: String): String {
        // Unit tests run in app/, the repository root is one up.
        val file = listOf(File("..", rel), File(rel)).first { it.isFile }
        return file.readText()
    }

    private fun same(path: String, want: Any?, got: Any?) {
        when (want) {
            is Double -> assertTrue("$path: expected $want but got $got", got is Double && abs(got - want) < 1e-3)
            is Map<*, *> -> {
                assertTrue("$path: expected an object but got $got", got is Map<*, *>)
                val g = got as Map<*, *>
                assertEquals("$path: keys", want.keys.map { it as String }.toSortedSet(), g.keys.map { it as String }.toSortedSet())
                for ((k, v) in want) same("$path/$k", v, g[k])
            }
            is List<*> -> {
                assertTrue("$path: expected a list but got $got", got is List<*>)
                val g = got as List<*>
                assertEquals("$path: length", want.size, g.size)
                want.forEachIndexed { i, v -> same("$path/$i", v, g[i]) }
            }
            else -> assertEquals(path, want, got)
        }
    }

    @Test fun everyGoldenSampleMatches() {
        val characters = golden()["characters"] as Map<*, *>
        assertTrue("the golden file lists no characters", characters.isNotEmpty())
        var samples = 0
        for ((name, entry) in characters) {
            val e = entry as Map<*, *>
            val json = parseCharacterJson(source(e["source"] as String))
            assertTrue("$name should validate", validateCharacter(json).ok)
            val def = CharacterDef(asObj(json))
            for (s in e["samples"] as List<*>) {
                val sample = s as Map<*, *>
                val state = sample["state"] as String
                val t = sample["t"] as Double
                val level = sample["level"] as Double
                val where = "$name $state t=$t level=$level"
                assertEquals("$where resolved", sample["resolved"], resolveState(def, state))
                val result = evaluateCharacter(def, state, t, level)
                val layers = sample["layers"] as Map<*, *>
                assertEquals("$where layers", layers.keys.map { it as String }.toSortedSet(), result.keys.toSortedSet())
                for ((id, props) in layers) {
                    val got = LinkedHashMap<String, Any?>()
                    for ((k, v) in result.getValue(id as String)) if (k !in skipped) got[k] = v
                    same("$where $id", props, got)
                }
                samples++
            }
        }
        assertTrue("only $samples samples were checked", samples > 100)
    }
}
