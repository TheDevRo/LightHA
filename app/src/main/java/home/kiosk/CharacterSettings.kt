package home.kiosk

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val ImportError = Color(0xFFE57373)

/** Picker values from here up are installed custom characters (index into the installed list); below are the built-in styles. */
private const val CUSTOM_BASE = 100

/**
 * Settings > Voice > Assistant character: Robot, Drone, Orb and the installed custom characters, the buttons to import
 * one from a file or a link, and the colour choices for whichever is picked.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CharacterPicker(settings: Settings) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val rev = settings.characterRev.value
    val installed by produceState<List<InstalledCharacter>>(emptyList(), rev) {
        value = withContext(Dispatchers.IO) { Characters.store(context).list() }
    }
    val active = installed.indexOfFirst { it.id == settings.assistantCustom }
    var note by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var link by remember { mutableStateOf("") }

    fun startImport(block: suspend () -> InstalledCharacter) {
        if (busy) return
        busy = true
        note = null
        scope.launch {
            try {
                val c = block()
                settings.characterRev.value++
                settings.assistantCustom = c.id
                failed = false
                note = "Imported ${c.name}."
                link = ""
            } catch (e: CharacterImportException) {
                failed = true
                note = e.explain()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed = true
                note = "Couldn't import: ${e.message}"
            } finally {
                busy = false
            }
        }
    }

    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) startImport { Characters.importFromFile(context, uri) }
    }

    val options = listOf(ASSISTANT_ROBOT to "Robot", ASSISTANT_DRONE to "Drone", ASSISTANT_ORB to "Orb") +
        installed.mapIndexed { i, c -> (CUSTOM_BASE + i) to c.name }
    Choices(options, if (active >= 0) CUSTOM_BASE + active else settings.assistantStyle) { v ->
        if (v >= CUSTOM_BASE) installed.getOrNull(v - CUSTOM_BASE)?.let { settings.assistantCustom = it.id }
        else { settings.assistantStyle = v; settings.assistantCustom = "" }
    }

    if (active >= 0) CustomCustomize(settings, installed[active]) { removed ->
        scope.launch {
            withContext(Dispatchers.IO) { Characters.store(context).remove(removed.id) }
            settings.assistantCustom = ""
            settings.characterRev.value++
            failed = false
            note = "Removed ${removed.name}."
        }
    } else AssistantCustomize(settings)

    Text("Custom characters", color = Color.White, fontSize = 15.sp)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(onClick = { pickFile.launch(arrayOf("*/*")) }, enabled = !busy) { Text("Import from file") }
        if (busy) Text("Importing…", color = TextDim, fontSize = 13.sp)
    }
    OutlinedTextField(
        link, { link = it }, label = { Text("Link to a character") }, placeholder = { Text("https://example.com/pip.lhchar") },
        singleLine = true, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
    )
    Button(onClick = { startImport { Characters.importFromLink(context, link) } }, enabled = !busy && link.isNotBlank()) { Text("Import from a link") }
    note?.let { Text(it, color = if (failed) ImportError else Amber, fontSize = 13.sp) }
    Text(
        "A character is a .json, .lhchar or .zip file made with the SDK in the LightHA repository (sdk/). It only describes shapes, pictures and movement; it can't run code. Home Assistant can also send one with command_character.",
        color = TextDim, fontSize = 13.sp,
    )
}

/** The picked custom character's live preview, one colour row per palette slot, Reset colors and Remove. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CustomCustomize(settings: Settings, installed: InstalledCharacter, onRemove: (InstalledCharacter) -> Unit) {
    val context = LocalContext.current
    val rev = settings.characterRev.value
    val loaded = remember(installed.id, rev) { Characters.store(context).load(installed.id) }
    if (loaded == null) {
        Text("This character's files are damaged, so the built-in Robot is shown. Remove it and import it again.", color = ImportError, fontSize = 13.sp)
        OutlinedButton(onClick = { onRemove(installed) }) { Text("Remove") }
        return
    }
    val slots = loaded.def.palette.keys.toList()
    val look = CustomLook(loaded, customPalette(loaded.def) { slot -> settings.look(customLookKey(loaded.id, slot), -1) })
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        AssistantPreview(ASSISTANT_ROBOT, AssistantLook(), look)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(loaded.def.name, color = Color.White, fontSize = 15.sp)
            (loaded.def.root["author"] as? String)?.takeIf { it.isNotBlank() }?.let { Text("by $it", color = TextDim, fontSize = 13.sp) }
            if (slots.isNotEmpty()) Text("Reset colors", color = Amber, fontSize = 14.sp, modifier = Modifier.clip(RoundedCornerShape(50)).clickable {
                slots.forEach { settings.setLook(customLookKey(loaded.id, it), -1) }
            }.padding(vertical = 6.dp))
            Text("Remove", color = ImportError, fontSize = 14.sp, modifier = Modifier.clip(RoundedCornerShape(50)).clickable { onRemove(installed) }.padding(vertical = 6.dp))
        }
    }
    for (slot in slots) {
        val key = customLookKey(loaded.id, slot)
        val cur = settings.look(key, -1)
        Text(slot, color = TextDim, fontSize = 13.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val own = cur !in ASSISTANT_SWATCHES.indices
            Text(
                "Original", color = if (own) CardBg else Color.White, fontSize = 14.sp,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(if (own) Amber else Chip).clickable { settings.setLook(key, -1) }
                    .padding(horizontal = 16.dp, vertical = 6.dp),
            )
            ASSISTANT_SWATCHES.forEachIndexed { i, s ->
                Column(
                    Modifier.size(32.dp).clip(CircleShape).background(Color(s.light))
                        .border(if (i == cur) 3.dp else 1.dp, if (i == cur) Color.White else Color(0x33FFFFFF), CircleShape)
                        .clickable { settings.setLook(key, i) },
                ) {}
            }
        }
    }
}
