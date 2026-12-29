package home.kiosk

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject

// Extra cards (stack-in-card, mushroom title/chips, apexcharts, bubble-card button/separator), the entities card's
// special rows and card headers/footers, and the Assist/link tap actions. Each behind its Settings → Dashboard toggle.

/** Settings → Dashboard toggles; on when there are no settings (unit tests). */
val extraCardsOn: Boolean get() = themeSettings?.extraCards ?: true
val specialRowsOn: Boolean get() = themeSettings?.specialRows ?: true
val extraActionsOn: Boolean get() = themeSettings?.extraActions ?: true

/** Opens [url] in whatever app handles it; a path starting with / is on the HA server [base]. Toast if nothing does. */
fun openUrl(context: Context, url: String, base: String) {
    val full = if (url.startsWith("/")) base.trimEnd('/') + url else url
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(full)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "No app can open $full", Toast.LENGTH_LONG).show()
    }
}

/** apexcharts-card as a graph card: each `series[].entity` becomes a line; `graph_span` ("24h", "7d") the hours. */
fun apexAsGraph(card: JSONObject): JSONObject {
    val lines = JSONArray()
    card.optJSONArray("series")?.objects()?.forEach { s ->
        if (s.text("entity").isNotEmpty()) lines.put(JSONObject().put("entity", s.text("entity")).put("name", s.text("name")).put("color", s.text("color")))
    }
    val span = Regex("(\\d+(?:\\.\\d+)?)\\s*(h|d|w|min)?").matchEntire(card.text("graph_span").trim())
    val hours = span?.let {
        val n = it.groupValues[1].toDouble()
        when (it.groupValues[2]) { "d" -> n * 24; "w" -> n * 168; "min" -> n / 60; else -> n }
    } ?: 24.0
    return JSONObject().put("type", "custom:mini-graph-card").put("entities", lines).put("hours_to_show", hours)
}

/** What a button press does: the row's tap_action, else the entity's own default, else its more-info. */
private fun pressOf(conf: JSONObject, id: String?, ctx: CardContext): () -> Unit {
    ctx.runner(tapAct(conf, id), id)?.let { return it }
    val e = id?.let { ctx.states[it] } ?: return {}
    val service = tapService(e)
    return if (service != null) ({ ctx.call(e.domain, service, listOf(e.id), null) }) else ({ ctx.openMoreInfo(e.id) })
}

@Composable
private fun Pill(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(modifier.clip(RoundedCornerShape(50)).background(Chip).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
        Text(text, color = Color.White, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** heading card, and mushroom's title card (`title` and `subtitle`; templates show once HA has rendered them). */
@Composable
fun HeadingCard(card: JSONObject) {
    val title = rememberTemplate(card.text("heading").ifEmpty { card.text("title") }.takeIf { it.isNotEmpty() })?.takeIf { "{{" !in it && "{%" !in it }.orEmpty()
    val sub = rememberTemplate(card.text("subtitle").takeIf { it.isNotEmpty() })?.takeIf { "{{" !in it && "{%" !in it }.orEmpty()
    Column(Modifier.padding(start = 4.dp, top = 8.dp, bottom = 2.dp)) {
        Text(title, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        if (sub.isNotEmpty()) Text(sub, color = TextDim, fontSize = 14.sp)
    }
}

/** bubble-card separator: its name between two lines. */
@Composable
fun SeparatorCard(card: JSONObject) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).height(1.dp).background(Chip))
        val name = card.text("name")
        if (name.isNotEmpty()) Text(name, color = TextDim, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 12.dp))
        Box(Modifier.weight(1f).height(1.dp).background(Chip))
    }
}

/** mushroom chips card: `entity` and `template` chips; the other chip types (back, action, menu…) are skipped. */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun ChipsCard(card: JSONObject, ctx: CardContext) {
    val chips = card.optJSONArray("chips")?.objects().orEmpty().filter { it.text("type") == "entity" || it.text("type") == "template" }
    FlowRow(Modifier.padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        chips.forEach { c ->
            val id = c.text("entity").ifEmpty { null }
            val e = id?.let { ctx.states[it] }
            val text = if (c.text("type") == "template") {
                rememberTemplate(c.text("content").takeIf { it.isNotEmpty() }, id)?.takeIf { "{{" !in it && "{%" !in it }.orEmpty()
            } else when (c.text("content_info")) {
                "name" -> e?.name.orEmpty()
                "none" -> ""
                else -> e?.let { stateText(it).ifEmpty { it.state } }.orEmpty()
            }
            if (e == null && text.isEmpty()) return@forEach
            val color = mushroomColor(c.text("icon_color").takeIf { it.isNotEmpty() })
            Row(
                Modifier.clip(RoundedCornerShape(50)).background(Chip)
                    .combinedClickable(onClick = pressOf(c, id, ctx), onLongClick = ctx.runner(holdAct(c, id), id))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (e != null) Icon(entityIcon(e), null, tint = color ?: if (isActive(e)) entityAccent(e) else Color.White, modifier = Modifier.size(18.dp))
                if (text.isNotEmpty()) Text(text, color = Color.White, fontSize = 13.sp, maxLines = 1)
            }
        }
    }
}

/** One entities-card row: a special type when Settings → Draw special rows is on, else a plain entity row. */
@Composable
fun RowItem(row: JSONObject, ctx: CardContext) {
    if (specialRowsOn && row.text("type") in SPECIAL_ROWS) SpecialRow(row, ctx) else EntityCard(row, ctx)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SpecialRow(row: JSONObject, ctx: CardContext) {
    val type = row.text("type")
    val id = row.text("entity").ifEmpty { null }
    val e = id?.let { ctx.states[it] }
    @Composable fun line(name: String, onClick: (() -> Unit)?, trailing: @Composable () -> Unit) {
        Row(
            Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(name, color = Color.White, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            trailing()
        }
    }
    when (type) {
        "divider" -> Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).height(1.dp).background(Chip))
        "section" -> Text(row.text("label"), color = TextDim, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 16.dp, top = 10.dp, bottom = 2.dp))
        "weblink" -> row.text("url").let { url -> line(row.text("name").ifEmpty { url }, { ctx.openUrl(url) }) { Text("›", color = TextDim, fontSize = 18.sp) } }
        "attribute" -> if (e != null) {
            val v = e.attributes.opt(row.text("attribute"))?.takeUnless { it == JSONObject.NULL }?.toString().orEmpty()
            line(row.text("name").ifEmpty { e.name }, { ctx.openMoreInfo(e.id) }) {
                Text(row.text("prefix") + v + row.text("suffix"), color = Color.White, fontSize = 15.sp)
            }
        }
        "button" -> line(row.text("name").ifEmpty { e?.name.orEmpty() }, null) { Pill(row.text("action_name").ifEmpty { "Run" }, onClick = pressOf(row, id, ctx)) }
        "call-service", "perform-action" -> {
            val act = parseAct(JSONObject(row.toString()).put("action", "perform-action"), id)
            line(row.text("name"), null) { Pill(row.text("action_name").ifEmpty { "Run" }, onClick = ctx.runner(act, id) ?: {}) }
        }
        "buttons" -> ButtonsRow(row.optJSONArray("entities"), ctx)
        "conditional" -> row.optJSONObject("row")?.let { inner ->
            if (conditionsMet(row.optJSONArray("conditions"), inner.text("entity"), ctx.states)) RowItem(inner, ctx)
        }
        else -> EntityCard(row, ctx) // simple-entity
    }
}

/** A row of buttons, one per entity (a string or {entity, name, tap_action}) or action ({name, tap_action}). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ButtonsRow(items: JSONArray?, ctx: CardContext) {
    val buttons = (0 until (items?.length() ?: 0)).mapNotNull { i ->
        items!!.optJSONObject(i) ?: items.optString(i).takeIf { it.isNotEmpty() }?.let { JSONObject().put("entity", it) }
    }
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        buttons.forEach { b ->
            val id = b.text("entity").ifEmpty { null }
            val name = b.text("name").ifEmpty { id?.let { ctx.states[it]?.name }.orEmpty() }
            if (name.isNotEmpty()) Pill(name, onClick = pressOf(b, id, ctx))
        }
    }
}

/** An entities/glance card's `header` or `footer`: buttons, a graph or a picture. */
@Composable
private fun HeaderFooter(conf: JSONObject?, ctx: CardContext) {
    when (conf?.text("type")) {
        "buttons" -> ButtonsRow(conf.optJSONArray("entities"), ctx)
        "graph" -> GraphCard(
            JSONObject().put("type", "custom:mini-graph-card").put("entities", JSONArray().put(conf.text("entity")))
                .put("hours_to_show", conf.optDouble("hours_to_show", 24.0)),
            ctx,
        )
        "picture" -> PictureCard(JSONObject().put("type", "picture").put("image", conf.opt("image")).put("tap_action", conf.opt("tap_action")), ctx)
    }
}

/** [content] with the card's `header` above and `footer` below, when Settings → Draw special rows is on. */
@Composable
fun WithHeaderFooter(card: JSONObject, ctx: CardContext, content: @Composable () -> Unit) {
    if (!specialRowsOn) return content()
    Column {
        HeaderFooter(card.optJSONObject("header"), ctx)
        content()
        HeaderFooter(card.optJSONObject("footer"), ctx)
    }
}
