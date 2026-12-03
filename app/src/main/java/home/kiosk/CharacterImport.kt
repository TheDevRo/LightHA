package home.kiosk

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** What a `command_character` push from Home Assistant asks for. */
sealed class CharacterCommand {
    /** Download [url], install it, and optionally make it the active character ([select]) and turn the assistant character on ([enable]). [sendToken]: the link is on Home Assistant itself. */
    class Install(val url: String, val select: Boolean, val enable: Boolean, val sendToken: Boolean) : CharacterCommand()
    /** Switch to `robot`, `drone`, `orb` or an installed character's id. */
    class Switch(val style: String) : CharacterCommand()
    class Remove(val id: String) : CharacterCommand()
    class Invalid(val reason: String) : CharacterCommand()
}

/**
 * Reads the `data` of a `command_character` notification. `url` is an http(s) link, or a path starting with `/` that is
 * resolved against [haUrl] (so `/local/lightha/pip.lhchar` works from `/config/www/lightha/`). Only a link on Home
 * Assistant's own host and port gets Home Assistant's token. Otherwise `style` switches character and `remove` deletes one.
 */
fun parseCharacterCommand(data: JSONObject, haUrl: String): CharacterCommand {
    val remove = data.optString("remove").trim()
    if (remove.isNotEmpty()) {
        return if (CharacterStore.ID_RE.matches(remove)) CharacterCommand.Remove(remove) else CharacterCommand.Invalid("'$remove' is not an installed character id.")
    }
    val url = data.optString("url").trim()
    if (url.isNotEmpty()) {
        val ha = haUrl.trim().toHttpUrlOrNull()
        val resolved = if (url.startsWith("/") && !url.startsWith("//")) {
            if (ha == null) return CharacterCommand.Invalid("A path like '$url' needs the Home Assistant address set up first.")
            haUrl.trim().trimEnd('/') + url
        } else url
        val parsed = resolved.toHttpUrlOrNull() ?: return CharacterCommand.Invalid("'$url' is not an http or https link.")
        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return CharacterCommand.Invalid("Links with a user name or password aren't accepted.")
        val onHa = ha != null && parsed.host == ha.host && parsed.port == ha.port
        return CharacterCommand.Install(parsed.toString(), data.optBoolean("select", true), data.optBoolean("enable", false), onHa)
    }
    val style = data.optString("style").trim()
    if (style.isNotEmpty()) {
        return if (style in listOf("robot", "drone", "orb") || CharacterStore.ID_RE.matches(style)) CharacterCommand.Switch(style)
        else CharacterCommand.Invalid("'$style' is not robot, drone, orb or an installed character id.")
    }
    return CharacterCommand.Invalid("command_character needs a url, a style or a remove.")
}

/** Downloads a character package: 20 seconds in all, 8 MB at most, redirects only when no token is being sent. */
object CharacterDownload {
    suspend fun fetch(url: String, bearer: String? = null): ByteArray = withContext(Dispatchers.IO) {
        val client = OkHttpClient.Builder()
            .callTimeout(20, TimeUnit.SECONDS)
            .followRedirects(bearer == null).followSslRedirects(bearer == null)
            .build()
        val request = Request.Builder().url(url).apply { if (bearer != null) header("Authorization", "Bearer $bearer") }.build()
        try {
            client.newCall(request).execute().use { r ->
                if (!r.isSuccessful) throw CharacterImportException("The link answered HTTP ${r.code}.")
                val body = r.body ?: throw CharacterImportException("The link sent nothing.")
                if (body.contentLength() > CharacterLimits.ZIP_BYTES) throw CharacterImportException("The file is larger than 8 MB.")
                CharacterPackage.readLimited(body.byteStream())
            }
        } catch (e: IOException) {
            throw CharacterImportException("Couldn't download the character: ${e.message}")
        }
    }
}

/** The app-side glue: where characters live and the three ways in. */
object Characters {
    fun store(context: Context) = CharacterStore(File(context.filesDir, "characters"))

    suspend fun importFromFile(context: Context, uri: Uri): InstalledCharacter = withContext(Dispatchers.IO) {
        val bytes = try {
            context.contentResolver.openInputStream(uri)?.use { CharacterPackage.readLimited(it) }
        } catch (e: IOException) {
            throw CharacterImportException("Couldn't read the file: ${e.message}")
        } ?: throw CharacterImportException("Couldn't open the file.")
        store(context).install(bytes)
    }

    suspend fun importFromLink(context: Context, link: String): InstalledCharacter {
        val parsed = link.trim().toHttpUrlOrNull() ?: throw CharacterImportException("That isn't an http or https link.")
        val bytes = CharacterDownload.fetch(parsed.toString())
        return withContext(Dispatchers.IO) { store(context).install(bytes) }
    }

    /** Carries out a `command_character` and says what happened; throws [CharacterImportException] when it can't. */
    suspend fun apply(context: Context, settings: Settings, ha: HaClient?, cmd: CharacterCommand): String {
        val store = store(context)
        return when (cmd) {
            is CharacterCommand.Invalid -> throw CharacterImportException(cmd.reason)
            is CharacterCommand.Install -> {
                val bearer = if (cmd.sendToken) ha?.bearer() else null
                val bytes = CharacterDownload.fetch(cmd.url, bearer)
                val installed = withContext(Dispatchers.IO) { store.install(bytes) }
                settings.characterRev.value++
                if (cmd.select) settings.assistantCustom = installed.id
                if (cmd.enable) settings.assistantCharacter = true
                "installed ${installed.name} (${installed.id})"
            }
            is CharacterCommand.Switch -> {
                when (cmd.style) {
                    "robot" -> { settings.assistantStyle = ASSISTANT_ROBOT; settings.assistantCustom = "" }
                    "drone" -> { settings.assistantStyle = ASSISTANT_DRONE; settings.assistantCustom = "" }
                    "orb" -> { settings.assistantStyle = ASSISTANT_ORB; settings.assistantCustom = "" }
                    else -> {
                        if (withContext(Dispatchers.IO) { store.list() }.none { it.id == cmd.style }) throw CharacterImportException("No installed character '${cmd.style}'.")
                        settings.assistantCustom = cmd.style
                    }
                }
                "switched to ${cmd.style}"
            }
            is CharacterCommand.Remove -> {
                val gone = withContext(Dispatchers.IO) { store.remove(cmd.id) }
                if (!gone) throw CharacterImportException("No installed character '${cmd.id}'.")
                if (settings.assistantCustom == cmd.id) settings.assistantCustom = ""
                settings.characterRev.value++
                "removed ${cmd.id}"
            }
        }
    }
}
