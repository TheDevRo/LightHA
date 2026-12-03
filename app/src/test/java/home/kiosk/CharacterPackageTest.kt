package home.kiosk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class CharacterPackageTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun json(name: String = "Pip", extra: String = "", layers: String = """{"id":"a","type":"rect","w":10,"h":10,"fill":"#ffffff"}""") =
        """{"format":"lightha-character","version":1,"name":"$name","canvas":{"width":100,"height":100},"layers":[$layers],"states":{"idle":{}}$extra}"""

    private fun png(w: Int, h: Int): ByteArray {
        val b = ByteBuffer.allocate(33)
        b.put(byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a))
        b.putInt(13).putInt(0x49484452).putInt(w).putInt(h)
        return b.array()
    }

    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            for ((name, data) in entries) {
                z.putNextEntry(ZipEntry(name))
                z.write(data)
                z.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun store() = CharacterStore(File(tmp.root, "characters"))

    private fun rejects(bytes: ByteArray, contains: String = ""): CharacterImportException {
        val s = store()
        try {
            s.install(bytes)
            fail("should have been rejected")
        } catch (e: CharacterImportException) {
            assertTrue("'${e.message}' should mention '$contains'", e.explain().contains(contains, ignoreCase = true))
            assertTrue("a failed import must leave nothing", s.list().isEmpty())
            val left = File(tmp.root, "characters").listFiles()?.toList() ?: emptyList()
            assertTrue("leftovers: $left", left.isEmpty())
            return e
        }
        throw AssertionError()
    }

    private val imageJson = json(layers = """{"id":"i","type":"image","asset":"a","w":10,"h":10}""", extra = ""","assets":{"a":{"src":"img/a.png"}}""")

    @Test fun aGoodZipInstalls() {
        val s = store()
        val c = s.install(zip("character.json" to imageJson.toByteArray(), "img/a.png" to png(32, 32), "readme.txt" to "hi".toByteArray(), "img/" to ByteArray(0)))
        assertEquals("Pip", c.name)
        assertTrue(CharacterStore.ID_RE.matches(c.id))
        assertTrue(c.id.startsWith("pip-"))
        assertTrue(File(c.dir, "character.json").isFile)
        assertTrue(File(c.dir, "img/a.png").isFile)
        assertFalse(File(c.dir, "readme.txt").exists())
        assertEquals(listOf(c.id), s.list().map { it.id })
        val loaded = s.load(c.id)!!
        assertEquals("Pip", loaded.def.name)
        assertEquals(File(c.dir, "img/a.png").canonicalPath, loaded.assetFile("a")!!.canonicalPath)
        assertNull(loaded.assetFile("nope"))
    }

    @Test fun aPlainJsonFileInstalls() {
        val c = store().install(json().toByteArray())
        assertEquals(listOf(c.id), store().list().map { it.id })
        assertNotNull(store().load(c.id))
    }

    @Test fun importingTheSameBytesAgainReplacesIt() {
        val s = store()
        val a = s.install(json().toByteArray())
        val b = s.install(json().toByteArray())
        assertEquals(a.id, b.id)
        assertEquals(1, s.list().size)
        val other = s.install(json(name = "Pip", extra = ",\"author\":\"me\"").toByteArray())
        assertTrue(other.id != a.id)
        assertEquals(2, s.list().size)
    }

    @Test fun removeDeletesTheFolder() {
        val s = store()
        val c = s.install(json().toByteArray())
        assertTrue(s.remove(c.id))
        assertTrue(s.list().isEmpty())
        assertFalse(s.remove(c.id))
        assertFalse(s.remove("../x"))
        assertNull(s.load("../x"))
    }

    @Test fun zipSlipNamesAreRejected() {
        for (name in listOf("../x", "a/../../x", "/etc/x", "C:/x", "a\\b", "https://x/y")) {
            rejects(zip("character.json" to json().toByteArray(), name to "x".toByteArray()), "unsafe file name")
        }
    }

    @Test fun aZipWithoutCharacterJsonIsRejected() {
        rejects(zip("other.json" to json().toByteArray()), "character.json")
        rejects(zip("sub/character.json" to json().toByteArray()), "character.json")
    }

    @Test fun tooManyEntriesAreRejected() {
        val entries = (0..64).map { "f$it.txt" to "x".toByteArray() }.toTypedArray()
        rejects(zip("character.json" to json().toByteArray(), *entries), "too many files")
        val ok = (0..61).map { "f$it.txt" to "x".toByteArray() }.toTypedArray()
        store().install(zip("character.json" to json().toByteArray(), *ok))
    }

    @Test fun inputOverEightMegabytesIsRejected() {
        rejects(ByteArray(8 * 1024 * 1024 + 1), "8 MB")
        try {
            CharacterPackage.readLimited(ByteArray(100).inputStream(), 50)
            fail("should stop")
        } catch (e: CharacterImportException) {
            assertTrue(e.message!!.contains("larger"))
        }
        assertEquals(50, CharacterPackage.readLimited(ByteArray(50).inputStream(), 50).size)
    }

    @Test fun aSmallZipThatInflatesPastEightMegabytesIsRejected() {
        val bomb = zip("character.json" to json().toByteArray(), "pad.bin" to ByteArray(9 * 1024 * 1024))
        assertTrue("the zip itself is small", bomb.size < 100_000)
        rejects(bomb, "8 MB")
    }

    @Test fun oversizedParts() {
        val bigJson = json(extra = ",\"description\":\"" + "x".repeat(1024 * 1024) + "\"")
        rejects(bigJson.toByteArray(), "1 MB")
        rejects(zip("character.json" to bigJson.toByteArray()), "1 MB")
        rejects(zip("character.json" to imageJson.toByteArray(), "img/a.png" to ByteArray(4 * 1024 * 1024 + 1)), "4 MB")
    }

    @Test fun pngsAreCheckedBeforeAnythingIsDecoded() {
        rejects(zip("character.json" to imageJson.toByteArray(), "img/a.png" to png(4096, 16)), "4096x16")
        rejects(zip("character.json" to imageJson.toByteArray(), "img/a.png" to "not a png".toByteArray()), "not a PNG")
        rejects(zip("character.json" to imageJson.toByteArray()), "not in the zip")
        assertEquals(3 to 5, readPngSize(png(3, 5)))
        assertNull(readPngSize(ByteArray(40)))
    }

    @Test fun duplicateNamesAreRejected() {
        val out = ByteArrayOutputStream()
        // ZipOutputStream itself refuses duplicates, so write the second entry's name differently and patch it back.
        val bytes = zip("character.json" to json().toByteArray(), "a.txt" to "1".toByteArray(), "b.txt" to "2".toByteArray())
        val text = String(bytes, Charsets.ISO_8859_1).replace("b.txt", "a.txt")
        out.write(text.toByteArray(Charsets.ISO_8859_1))
        rejects(out.toByteArray(), "twice")
    }

    @Test fun invalidCharactersAreNotInstalledAndReportTheirPaths() {
        val bad = json(layers = """{"id":"a","type":"star"}""")
        val e = rejects(bad.toByteArray(), "/layers/0/type")
        assertEquals(1, e.issues.size)
        assertTrue(e.explain().startsWith("This character has 1 problem"))
    }

    @Test fun onlyTheFirstFiveProblemsAreListed() {
        val layers = (0 until 8).joinToString(",") { """{"id":"a$it","type":"nope"}""" }
        val e = rejects(json(layers = layers).toByteArray(), "and 3 more")
        assertEquals(8, e.issues.size)
        assertEquals(5, e.explain().lines().count { it.startsWith("•") })
    }

    @Test fun notJsonAndNotZipIsRejected() {
        rejects("hello".toByteArray(), "JSON")
        rejects(byteArrayOf(0xff.toByte(), 0xfe.toByte(), 0x00), "UTF-8")
        rejects("PK\u0003\u0004 garbage".toByteArray())
    }

    @Test fun atMostTwentyCharactersFit() {
        val s = store()
        for (i in 0 until 20) s.install(json(name = "C$i").toByteArray())
        assertEquals(20, s.list().size)
        try {
            s.install(json(name = "One too many").toByteArray())
            fail("should be full")
        } catch (e: CharacterImportException) {
            assertTrue(e.message!!.contains("20"))
        }
        // Replacing one that is there is still fine.
        s.install(json(name = "C3").toByteArray())
        assertEquals(20, s.list().size)
    }

    @Test fun idsAreSlugsWithAHash() {
        assertEquals("my-cool-pip", CharacterStore.slug("  My Cool Pip!! "))
        assertEquals("character", CharacterStore.slug("!!!"))
        assertTrue(CharacterStore.slug("x".repeat(100)).length <= 32)
        val id = CharacterStore.idFor("Pip", "abc".toByteArray())
        assertEquals("pip-ba7816bf", id) // SHA-256("abc") starts ba7816bf
        assertTrue(CharacterStore.ID_RE.matches(id))
    }

    @Test fun theSdkExamplesInstall() {
        val dir = listOf(File("../sdk/examples"), File("sdk/examples")).first { it.isDirectory }
        val files = dir.listFiles { f -> f.name.endsWith(".json") || f.name.endsWith(".lhchar") }!!
        assertTrue("expected the SDK's examples, found ${files.size}", files.size >= 3)
        val s = store()
        for (f in files) {
            val c = try { s.install(f.readBytes()) } catch (e: CharacterImportException) { throw AssertionError("${f.name}: ${e.explain()}") }
            assertNotNull(f.name, s.load(c.id))
        }
        assertTrue(s.list().size >= 3)
    }

    @Test fun aDamagedInstallIsNotLoaded() {
        val s = store()
        val c = s.install(json().toByteArray())
        File(c.dir, "character.json").writeText("{ nope")
        assertNull(s.load(c.id))
        assertTrue(s.list().isEmpty())
    }

    @Test fun pickedColoursReplaceThePaletteButKeepTransparency() {
        val text = json(
            layers = """{"id":"a","type":"rect","w":10,"h":10,"fill":"@body","stroke":"@dim"}""",
            extra = ""","palette":{"body":"#112233","dim":"#00000080"}""",
        )
        val def = CharacterDef(asObj(parseCharacterJson(text)))
        val plain = customPalette(def) { -1 }
        assertEquals(mapOf("body" to "#112233", "dim" to "#00000080"), plain)
        val red = ASSISTANT_SWATCHES.indexOfFirst { it.name == "Red" }
        val picked = customPalette(def) { if (it == "dim") red else -1 }
        assertEquals("#112233", picked["body"])
        assertEquals("#ef5350" + "80", picked["dim"])
        assertEquals("assistant_custom_pip-12345678_body", customLookKey("pip-12345678", "body"))
    }
}
