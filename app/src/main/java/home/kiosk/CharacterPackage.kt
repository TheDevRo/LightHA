package home.kiosk

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipException
import java.util.zip.ZipInputStream

/** Why a character could not be imported. [issues] are the validation errors, with their JSON paths, when that was the reason. */
class CharacterImportException(message: String, val issues: List<CharacterIssue> = emptyList()) : Exception(message) {
    /** Plain words for the person importing: the first five problems, then how many more there were. */
    fun explain(): String {
        if (issues.isEmpty()) return message ?: "Couldn't import this character."
        val shown = issues.take(5).joinToString("\n") { "• $it" }
        val more = issues.size - 5
        return "$message\n$shown" + if (more > 0) "\n…and $more more" else ""
    }
}

/** What was read out of a package, before it is validated. [pngs] are the PNG files by path inside the package. */
class CharacterPackageData(val jsonText: String, val json: Any?, val pngs: Map<String, ByteArray>) {
    val infos: Map<String, PngInfo> = pngs.mapValues { (name, data) ->
        val size = readPngSize(data) ?: throw CharacterImportException("'$name' is not a PNG file")
        PngInfo(size.first, size.second, data.size)
    }
}

/** Width and height from a PNG's IHDR chunk, or null if [bytes] is not a PNG. Doesn't decode anything. */
fun readPngSize(bytes: ByteArray): Pair<Int, Int>? {
    val sig = intArrayOf(0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)
    if (bytes.size < 24 || sig.indices.any { (bytes[it].toInt() and 0xFF) != sig[it] }) return null
    val buf = ByteBuffer.wrap(bytes)
    if (buf.getInt(12) != 0x49484452) return null
    val w = buf.getInt(16)
    val h = buf.getInt(20)
    if (w <= 0 || h <= 0) return null
    return w to h
}

/** Reads a character package: a single character.json, or a zip (.lhchar) holding character.json and PNGs. Nothing is written anywhere. */
object CharacterPackage {
    /** Reads at most [limit] bytes of [input]; throws when there is more, without reading the rest. */
    fun readLimited(input: InputStream, limit: Int = CharacterLimits.ZIP_BYTES): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > limit) throw CharacterImportException("The file is larger than ${limit / 1024 / 1024} MB.")
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    fun isZip(bytes: ByteArray) =
        bytes.size >= 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte() && bytes[2] < 8 && bytes[3] < 8

    fun read(bytes: ByteArray): CharacterPackageData {
        if (bytes.size > CharacterLimits.ZIP_BYTES) throw CharacterImportException("The file is larger than 8 MB.")
        return if (isZip(bytes)) readZip(bytes) else readJson(bytes)
    }

    private fun decode(bytes: ByteArray): String {
        val decoder = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        val text = try {
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (e: CharacterCodingException) {
            throw CharacterImportException("character.json is not valid UTF-8 text.")
        }
        return text.removePrefix("\uFEFF")
    }

    private fun parse(text: String): Any? = try {
        parseCharacterJson(text)
    } catch (e: IllegalArgumentException) {
        throw CharacterImportException("character.json is not valid JSON: ${e.message}")
    }

    private fun readJson(bytes: ByteArray): CharacterPackageData {
        if (bytes.size > CharacterLimits.JSON_BYTES) throw CharacterImportException("character.json is larger than 1 MB.")
        val text = decode(bytes)
        return CharacterPackageData(text, parse(text), emptyMap())
    }

    /** A zip entry's name must stay inside the package: no "..", no absolute path, no backslashes, no drive letter or URL. */
    fun checkName(name: String) {
        val unsafe = name.isEmpty() || name.startsWith("/") || name.contains("\\") || name.contains("://") ||
            Regex("^[a-zA-Z]:.*", RegexOption.DOT_MATCHES_ALL).matches(name) || name.contains('\u0000') || name.split("/").any { it == ".." }
        if (unsafe) throw CharacterImportException("The package has an unsafe file name: '${name.take(60)}'.")
    }

    private fun readZip(bytes: ByteArray): CharacterPackageData {
        var json: ByteArray? = null
        val pngs = LinkedHashMap<String, ByteArray>()
        val seen = HashSet<String>()
        var entries = 0
        var total = 0L
        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zin ->
                while (true) {
                    val entry = zin.nextEntry ?: break
                    entries++
                    if (entries > CharacterLimits.ZIP_ENTRIES) throw CharacterImportException("The package has too many files (max ${CharacterLimits.ZIP_ENTRIES}).")
                    val name = entry.name
                    checkName(name)
                    if (!seen.add(name)) throw CharacterImportException("The package lists '$name' twice.")
                    if (name.endsWith("/")) continue
                    val isJson = name == "character.json"
                    val isPng = name.lowercase().endsWith(".png")
                    val limit = if (isJson) CharacterLimits.JSON_BYTES else if (isPng) CharacterLimits.PNG_BYTES else CharacterLimits.ZIP_BYTES
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    var size = 0
                    while (true) {
                        val n = zin.read(buf)
                        if (n < 0) break
                        size += n
                        total += n
                        // Counted as it is read, so a small file that inflates hugely stops here.
                        if (total > CharacterLimits.ZIP_BYTES) throw CharacterImportException("The package's contents are larger than 8 MB.")
                        if (size > limit) {
                            throw CharacterImportException(
                                if (isJson) "character.json is larger than 1 MB." else "'$name' is larger than ${limit / 1024 / 1024} MB.",
                            )
                        }
                        if (isJson || isPng) out.write(buf, 0, n)
                    }
                    if (isJson) json = out.toByteArray()
                    else if (isPng) pngs[name] = out.toByteArray()
                }
            }
        } catch (e: CharacterImportException) {
            throw e
        } catch (e: ZipException) {
            throw CharacterImportException("This isn't a readable zip file (${e.message}).")
        } catch (e: IOException) {
            throw CharacterImportException("This isn't a readable zip file (${e.message}).")
        }
        val jsonBytes = json ?: throw CharacterImportException("character.json was not found at the top of the package.")
        for ((name, data) in pngs) {
            val size = readPngSize(data) ?: throw CharacterImportException("'$name' is not a PNG file.")
            if (size.first > CharacterLimits.PNG_SIDE || size.second > CharacterLimits.PNG_SIDE) {
                throw CharacterImportException("'$name' is ${size.first}x${size.second}; the maximum is ${CharacterLimits.PNG_SIDE}x${CharacterLimits.PNG_SIDE}.")
            }
        }
        val text = decode(jsonBytes)
        return CharacterPackageData(text, parse(text), pngs)
    }
}

/** A character that has been installed: [id] names its folder. */
class InstalledCharacter(val id: String, val name: String, val dir: File)

/** An installed character parsed and checked, ready to draw. */
class LoadedCharacter(val id: String, val def: CharacterDef, val dir: File) {
    /** The PNG of image asset [name], or null if it isn't one of the character's. */
    fun assetFile(name: String): File? {
        val src = def.assets[name]?.get("src") as? String ?: return null
        val file = File(dir, src)
        return if (isInside(dir, file)) file else null
    }
}

internal fun isInside(dir: File, file: File): Boolean {
    val base = dir.canonicalPath + File.separator
    return file.canonicalPath.startsWith(base)
}

/** Characters installed under [root] (the app's `files/characters`), one folder each. */
class CharacterStore(private val root: File) {
    companion object {
        val ID_RE = Regex("[a-z0-9][a-z0-9-]{0,40}-[0-9a-f]{8}")

        /** A lowercase name for a folder: letters and digits, runs of anything else become one dash. */
        fun slug(name: String): String {
            val s = name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(32).trim('-')
            return s.ifEmpty { "character" }
        }

        fun sha8(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).take(4).joinToString("") { "%02x".format(it.toInt() and 0xFF) }

        fun idFor(name: String, bytes: ByteArray) = slug(name) + "-" + sha8(bytes)
    }

    private fun dirs(): List<File> {
        val all = root.listFiles() ?: return emptyList()
        for (f in all) if (f.name.startsWith(".tmp-")) f.deleteRecursively()
        return all.filter { it.isDirectory && ID_RE.matches(it.name) && File(it, "character.json").isFile }.sortedBy { it.name }
    }

    /** Everything installed, by id. A folder whose character.json can't be read is left out. */
    fun list(): List<InstalledCharacter> = dirs().mapNotNull { d ->
        try {
            val json = parseCharacterJson(String(File(d, "character.json").readBytes(), Charsets.UTF_8))
            val name = (json as? Map<*, *>)?.get("name") as? String ?: return@mapNotNull null
            InstalledCharacter(d.name, name, d)
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Reads, checks and installs [bytes] (a .json or a zip). Written to a temporary folder first and renamed, so a failed
     * import leaves nothing behind. Importing the same bytes again replaces the earlier copy.
     */
    fun install(bytes: ByteArray): InstalledCharacter {
        val pkg = CharacterPackage.read(bytes)
        val check = validateCharacter(pkg.json, pkg.infos)
        if (!check.ok) throw CharacterImportException("This character has ${check.errors.size} problem${if (check.errors.size == 1) "" else "s"} and wasn't installed:", check.errors)
        val name = (pkg.json as Map<*, *>)["name"] as String
        val id = idFor(name, bytes)

        root.mkdirs()
        val existing = dirs().map { it.name }
        if (id !in existing && existing.size >= CharacterLimits.INSTALLED) {
            throw CharacterImportException("There are already ${CharacterLimits.INSTALLED} custom characters. Remove one first.")
        }

        val tmp = File(root, ".tmp-" + UUID.randomUUID())
        try {
            if (!tmp.mkdirs()) throw IOException("can't create a folder")
            File(tmp, "character.json").writeBytes(pkg.jsonText.toByteArray(Charsets.UTF_8))
            for ((path, data) in pkg.pngs) {
                val target = File(tmp, path)
                if (!isInside(tmp, target)) throw CharacterImportException("The package has an unsafe file name: '$path'.")
                target.parentFile?.mkdirs()
                target.writeBytes(data)
            }
            val dest = File(root, id)
            if (dest.exists() && !dest.deleteRecursively()) throw IOException("can't replace the old copy")
            if (!tmp.renameTo(dest)) throw IOException("can't move the new files into place")
        } catch (e: IOException) {
            tmp.deleteRecursively()
            throw CharacterImportException("Couldn't save the character: ${e.message}")
        } catch (e: Exception) {
            tmp.deleteRecursively()
            throw e
        }
        return InstalledCharacter(id, name, File(root, id))
    }

    fun remove(id: String): Boolean {
        if (!ID_RE.matches(id)) return false
        val d = File(root, id)
        return d.isDirectory && d.deleteRecursively()
    }

    /** The installed character [id], checked again against the files on disk; null if it is missing or no longer valid. */
    fun load(id: String): LoadedCharacter? {
        if (!ID_RE.matches(id)) return null
        val dir = File(root, id)
        val jsonFile = File(dir, "character.json")
        if (!jsonFile.isFile || jsonFile.length() > CharacterLimits.JSON_BYTES) return null
        return try {
            val json = parseCharacterJson(String(jsonFile.readBytes(), Charsets.UTF_8))
            val infos = HashMap<String, PngInfo>()
            val assets = (json as? Map<*, *>)?.get("assets") as? Map<*, *>
            for (a in assets?.values ?: emptyList<Any?>()) {
                val src = (a as? Map<*, *>)?.get("src") as? String ?: continue
                val f = File(dir, src)
                if (!isInside(dir, f) || !f.isFile) continue
                val head = f.inputStream().use { it.readNBytesCompat(24) }
                val size = readPngSize(head) ?: continue
                infos[src] = PngInfo(size.first, size.second, f.length().toInt())
            }
            if (!validateCharacter(json, infos).ok) null else LoadedCharacter(id, CharacterDef(asObj(json)), dir)
        } catch (e: Exception) {
            null
        }
    }
}

private fun InputStream.readNBytesCompat(n: Int): ByteArray {
    val buf = ByteArray(n)
    var got = 0
    while (got < n) {
        val r = read(buf, got, n - got)
        if (r < 0) break
        got += r
    }
    return buf.copyOf(got)
}

/** The character's palette with the person's colour picks applied: [pick] gives a swatch index for a slot, or -1 for the file's own colour. A slot keeps its own transparency. */
fun customPalette(def: CharacterDef, pick: (String) -> Int): Map<String, String> {
    val out = LinkedHashMap<String, String>()
    for ((slot, literal) in def.palette) {
        val i = pick(slot)
        if (i in ASSISTANT_SWATCHES.indices) {
            val rgb = ASSISTANT_SWATCHES[i].light and 0xFFFFFF
            val alpha = if (literal.length == 9) literal.substring(7) else ""
            out[slot] = "#%06x".format(rgb) + alpha
        } else out[slot] = literal
    }
    return out
}

/** The preference key that remembers the colour picked for [slot] of installed character [id]. */
fun customLookKey(id: String, slot: String) = "assistant_custom_${id}_$slot"
