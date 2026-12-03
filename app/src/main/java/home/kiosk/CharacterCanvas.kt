package home.kiosk

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Typeface
import android.util.Log
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.LinearGradientShader
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PaintingStyle
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RadialGradientShader
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import androidx.compose.ui.graphics.Canvas as GfxCanvas

/** A custom character with the palette to draw it in (the person's colour picks applied, see [customPalette]). */
class CustomLook(val loaded: LoadedCharacter, val palette: Map<String, String>)

/** The character state a voice mode plays. */
fun characterStateFor(mode: AssistantMode) = when (mode) {
    AssistantMode.IDLE -> "idle"
    AssistantMode.LISTENING -> "listening"
    AssistantMode.THINKING -> "thinking"
    AssistantMode.SPEAKING -> "speaking"
    AssistantMode.ERROR -> "error"
}

/**
 * The installed custom character picked in Settings with the person's colour choices, or null when none is picked, the
 * assistant character is off, or it can't be loaded (then the built-in one is used). Reloads when one is installed or removed.
 */
@Composable
fun customLookFor(settings: Settings): CustomLook? {
    val context = LocalContext.current
    val id = settings.assistantCustom
    val rev = settings.characterRev.value
    val loaded = remember(id, rev) { if (id.isEmpty()) null else Characters.store(context).load(id) }
    return loaded?.takeIf { settings.assistantCharacter }?.let { c ->
        CustomLook(c, customPalette(c.def) { slot -> settings.look(customLookKey(c.id, slot), -1) })
    }
}

/** Width in dp of a custom character drawn [heightDp] tall: its canvas keeps its shape. */
fun customWidthDp(def: CharacterDef, heightDp: Int): Float = (heightDp * def.width / def.height).toFloat()

/**
 * A custom character, animated like the built-in ones: one frame clock that only runs while it is composed, about
 * 10 fps while idle, and the same smoothing of the voice level. If evaluating or drawing throws, [onFailed] is called
 * once so the caller can show the built-in Robot instead.
 */
@Composable
fun CustomCharacter(look: CustomLook, mode: AssistantMode, mic: Float, heightDp: Int, modifier: Modifier = Modifier, onFailed: () -> Unit = {}) {
    val modeNow by rememberUpdatedState(mode)
    val micNow by rememberUpdatedState(mic)
    val paletteNow by rememberUpdatedState(look.palette)
    val def = look.loaded.def
    val player = remember(look.loaded) { CharacterPlayer(def) }
    val painter = remember(look.loaded) { CharacterPainter(look.loaded) }
    var props by remember(look.loaded) { mutableStateOf<Map<String, Props>>(emptyMap()) }
    var level by remember { mutableFloatStateOf(0f) }
    var broken by remember(look.loaded) { mutableStateOf(false) }

    LaunchedEffect(look.loaded) {
        var start = 0L
        try {
            while (true) {
                if (modeNow == AssistantMode.IDLE) delay(90)
                withFrameNanos { now ->
                    if (start == 0L) start = now
                    val t = (now - start) / 1e9
                    level += (assistantLevel(modeNow, micNow, t.toFloat()) - level) * 0.35f
                    props = player.frame(characterStateFor(modeNow), t, level.toDouble(), paletteNow)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("Character", "evaluating ${look.loaded.id} failed: $e")
            broken = true
        }
    }
    LaunchedEffect(broken) { if (broken) onFailed() }

    Canvas(modifier.size(customWidthDp(def, heightDp).dp, heightDp.dp)) {
        if (broken) return@Canvas
        val k = size.height / def.height.toFloat()
        try {
            drawIntoCanvas { canvas -> painter.draw(canvas, props, k) }
        } catch (e: Exception) {
            Log.w("Character", "drawing ${look.loaded.id} failed: $e")
            broken = true
        }
    }
}

/**
 * Draws evaluated props: layers in order, nested groups' transforms (translate to x,y plus the pivot, rotate, scale,
 * back by the pivot), opacity multiplied down the tree, blend modes, gradients, paths, text, PNG sprite frames and pixel
 * art. Pixel art and sprites are cached; nothing is allocated per frame beyond small gradient shaders.
 */
class CharacterPainter(private val loaded: LoadedCharacter) {
    private val def = loaded.def
    private val paint = Paint().apply { isAntiAlias = true }
    private val shapePaths = HashMap<CharLayer, Path>()
    private val images = HashMap<String, Bitmap?>()
    private val pixelImages = HashMap<String, Bitmap>()
    private val nativePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)

    fun draw(canvas: GfxCanvas, props: Map<String, Props>, scale: Float) {
        if (props.isEmpty()) return
        canvas.save()
        canvas.scale(scale, scale)
        canvas.clipRect(0f, 0f, def.width.toFloat(), def.height.toFloat())
        try {
            drawLayers(canvas, def.layers, props, 1.0)
        } finally {
            canvas.restore()
        }
    }

    private fun d(v: Any?, dflt: Double = 0.0) = (v as? Double) ?: dflt
    private fun f(v: Any?, dflt: Double = 0.0) = d(v, dflt).toFloat()

    private fun drawLayers(canvas: GfxCanvas, layers: List<CharLayer>, props: Map<String, Props>, parentAlpha: Double) {
        for (layer in layers) {
            val p = props[layer.id] ?: continue
            if (p["visible"] != true) continue
            val opacity = d(p["opacity"], 1.0)
            if (opacity <= 0) continue
            val alpha = parentAlpha * opacity
            val pivot = p["pivot"] as? List<*>
            val px = f(pivot?.getOrNull(0))
            val py = f(pivot?.getOrNull(1))
            canvas.save()
            canvas.translate(f(p["x"]) + px, f(p["y"]) + py)
            canvas.rotate(f(p["rotate"]))
            canvas.scale(f(p["scaleX"], 1.0), f(p["scaleY"], 1.0))
            canvas.translate(-px, -py)
            try {
                when (layer.type) {
                    "group" -> drawLayers(canvas, layer.children, props, alpha)
                    "text" -> drawText(canvas, p, alpha)
                    "image" -> drawImage(canvas, p, alpha)
                    "pixels" -> drawPixels(canvas, layer, p, alpha)
                    else -> drawShape(canvas, layer, p, alpha)
                }
            } finally {
                canvas.restore()
            }
        }
    }

    // ------------------------------------------------------------- paints

    private fun color(c: Rgba, alpha: Double) = Color((c.r / 255).toFloat(), (c.g / 255).toFloat(), (c.b / 255).toFloat(), (c.a * alpha).toFloat().coerceIn(0f, 1f))

    private fun blend(name: Any?): BlendMode = when (name) {
        "add" -> BlendMode.Plus
        "screen" -> BlendMode.Screen
        "multiply" -> BlendMode.Multiply
        else -> BlendMode.SrcOver
    }

    private fun gradient(g: Map<*, *>): Shader? {
        val stops = (g["stops"] as? List<*>)?.mapNotNull { s ->
            val pair = s as? List<*>
            val offset = pair?.getOrNull(0) as? Double
            val c = parseColor(pair?.getOrNull(1))
            if (offset != null && c != null) offset.toFloat() to color(c, 1.0) else null
        }?.sortedBy { it.first } ?: return null
        if (stops.size < 2) return null
        val colors = stops.map { it.second }
        val offsets = stops.map { it.first }
        val linear = g["linear"] as? List<*>
        if (linear != null && linear.size == 4) {
            return LinearGradientShader(Offset(f(linear[0]), f(linear[1])), Offset(f(linear[2]), f(linear[3])), colors, offsets)
        }
        val radial = g["radial"] as? List<*>
        if (radial != null && radial.size == 3) {
            val r = f(radial[2])
            if (r <= 0f) return null
            return RadialGradientShader(Offset(f(radial[0]), f(radial[1])), r, colors, offsets)
        }
        return null
    }

    /** Sets [paint]'s colour or gradient for a fill/stroke value; false when there is nothing to paint. */
    private fun setPaintSource(value: Any?, alpha: Double): Boolean {
        paint.shader = null
        when (value) {
            is String -> {
                val c = parseColor(value) ?: return false
                paint.color = color(c, alpha)
            }
            is Map<*, *> -> {
                paint.shader = gradient(value) ?: return false
                paint.color = Color.Black.copy(alpha = alpha.toFloat().coerceIn(0f, 1f))
            }
            else -> return false
        }
        return true
    }

    private fun drawShape(canvas: GfxCanvas, layer: CharLayer, p: Props, alpha: Double) {
        paint.blendMode = blend(p["blend"])
        paint.colorFilter = null
        paint.style = PaintingStyle.Fill
        if (setPaintSource(p["fill"], alpha)) fillShape(canvas, layer, p)
        val width = d(p["strokeWidth"])
        if (p["stroke"] != null && width > 0) {
            paint.style = PaintingStyle.Stroke
            paint.strokeWidth = width.toFloat()
            paint.strokeJoin = StrokeJoin.Round
            paint.strokeCap = when (p["lineCap"]) { "round" -> StrokeCap.Round; "square" -> StrokeCap.Square; else -> StrokeCap.Butt }
            if (setPaintSource(p["stroke"], alpha)) fillShape(canvas, layer, p)
        }
        paint.shader = null
    }

    /** Draws the layer's outline with whatever [paint] is set to (fill or stroke). */
    private fun fillShape(canvas: GfxCanvas, layer: CharLayer, p: Props) {
        when (layer.type) {
            "rect" -> {
                val w = f(p["w"]); val h = f(p["h"]); val r = f(p["r"])
                if (r > 0f) canvas.drawRoundRect(0f, 0f, w, h, r, r, paint) else canvas.drawRect(0f, 0f, w, h, paint)
            }
            "circle" -> canvas.drawCircle(Offset(f(p["cx"]), f(p["cy"])), f(p["r"]), paint)
            "ellipse" -> {
                val cx = f(p["cx"]); val cy = f(p["cy"]); val rx = f(p["rx"]); val ry = f(p["ry"])
                canvas.drawOval(cx - rx, cy - ry, cx + rx, cy + ry, paint)
            }
            "path" -> canvas.drawPath(shapePaths.getOrPut(layer) { buildPath(layer) }, paint)
            "polygon" -> canvas.drawPath(shapePaths.getOrPut(layer) { buildPolygon(layer) }, paint)
        }
    }

    private fun buildPath(layer: CharLayer): Path {
        val path = Path()
        for (op in layer.ops ?: emptyList()) {
            val v = op.v
            when (op.kind) {
                'M' -> path.moveTo(v[0].toFloat(), v[1].toFloat())
                'L' -> path.lineTo(v[0].toFloat(), v[1].toFloat())
                'Q' -> path.quadraticTo(v[0].toFloat(), v[1].toFloat(), v[2].toFloat(), v[3].toFloat())
                'C' -> path.cubicTo(v[0].toFloat(), v[1].toFloat(), v[2].toFloat(), v[3].toFloat(), v[4].toFloat(), v[5].toFloat())
                else -> path.close()
            }
        }
        return path
    }

    private fun buildPolygon(layer: CharLayer): Path {
        val path = Path()
        (layer.raw["points"] as? List<*>)?.forEachIndexed { i, pt ->
            val xy = pt as List<*>
            val x = f(xy[0]); val y = f(xy[1])
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        return path
    }

    // ------------------------------------------------------- text and bitmaps

    private fun xfer(name: Any?): PorterDuffXfermode? = when (name) {
        "add" -> PorterDuffXfermode(PorterDuff.Mode.ADD)
        "screen" -> PorterDuffXfermode(PorterDuff.Mode.SCREEN)
        "multiply" -> PorterDuffXfermode(PorterDuff.Mode.MULTIPLY)
        else -> null
    }

    private fun drawText(canvas: GfxCanvas, p: Props, alpha: Double) {
        val text = p["text"] as? String ?: return
        val np = nativePaint
        np.reset()
        np.isAntiAlias = true
        np.typeface = Typeface.create(Typeface.SANS_SERIF, if (p["weight"] == "bold") Typeface.BOLD else Typeface.NORMAL)
        np.textSize = f(p["size"], 12.0)
        np.textAlign = when (p["align"]) { "middle" -> android.graphics.Paint.Align.CENTER; "end" -> android.graphics.Paint.Align.RIGHT; else -> android.graphics.Paint.Align.LEFT }
        np.xfermode = xfer(p["blend"])
        val fill = p["fill"]
        if (fill is Map<*, *>) {
            np.shader = gradient(fill)
            np.alpha = (alpha * 255).toInt().coerceIn(0, 255)
        } else {
            val c = if (fill == null) Rgba(0.0, 0.0, 0.0, 1.0) else parseColor(fill) ?: return
            np.color = color(c, alpha).toArgb()
        }
        canvas.nativeCanvas.drawText(text, 0f, 0f, np)
    }

    private fun image(name: String): Bitmap? {
        if (images.containsKey(name)) return images[name]
        val file = loaded.assetFile(name)
        val bmp = try {
            if (file == null) null else BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inScaled = false })
        } catch (e: Exception) {
            Log.w("Character", "can't decode asset $name: $e")
            null
        }
        images[name] = bmp
        return bmp
    }

    private fun drawImage(canvas: GfxCanvas, p: Props, alpha: Double) {
        val name = p["asset"] as? String ?: return
        val bmp = image(name) ?: return
        val asset = def.assets[name]
        val fw = (asset?.get("frameWidth") as? Double)?.toInt()?.coerceIn(1, bmp.width) ?: bmp.width
        val fh = (asset?.get("frameHeight") as? Double)?.toInt()?.coerceIn(1, bmp.height) ?: bmp.height
        val cols = maxOf(1, bmp.width / fw)
        val rows = maxOf(1, bmp.height / fh)
        val index = d(p["frame"]).toInt() % (cols * rows)
        val sx = (index % cols) * fw
        val sy = (index / cols) * fh
        val np = nativePaint
        np.reset()
        np.isAntiAlias = true
        np.isFilterBitmap = p["pixelated"] != true
        np.alpha = (alpha * 255).toInt().coerceIn(0, 255)
        np.xfermode = xfer(p["blend"])
        parseColor(p["tint"])?.let { t ->
            np.colorFilter = PorterDuffColorFilter(color(t, 1.0).toArgb(), PorterDuff.Mode.MULTIPLY)
        }
        canvas.nativeCanvas.drawBitmap(bmp, android.graphics.Rect(sx, sy, sx + fw, sy + fh), RectF(0f, 0f, f(p["w"]), f(p["h"])), np)
    }

    private fun drawPixels(canvas: GfxCanvas, layer: CharLayer, p: Props, alpha: Double) {
        val frame = d(p["frame"]).toInt()
        val colors = p["colors"] as? Map<*, *> ?: return
        val key = "${layer.id}|$frame|${colors.hashCode()}"
        val bmp = pixelImages[key] ?: buildPixels(layer.raw, frame, colors)?.also {
            if (pixelImages.size > 64) pixelImages.clear()
            pixelImages[key] = it
        } ?: return
        val size = f(p["pixel"], 1.0)
        val np = nativePaint
        np.reset()
        np.isFilterBitmap = false
        np.alpha = (alpha * 255).toInt().coerceIn(0, 255)
        np.xfermode = xfer(p["blend"])
        canvas.nativeCanvas.drawBitmap(bmp, null, RectF(0f, 0f, bmp.width * size, bmp.height * size), np)
    }

    /** One bitmap pixel per art pixel; '.' and ' ' stay transparent. */
    private fun buildPixels(raw: Obj, frame: Int, colors: Map<*, *>): Bitmap? {
        val rows = pixelRows(raw, frame)
        if (rows.isEmpty()) return null
        val width = rows[0].codePointCount(0, rows[0].length)
        if (width <= 0) return null
        val argb = IntArray(width * rows.size)
        val parsed = HashMap<String, Int>()
        rows.forEachIndexed { y, row ->
            var x = 0
            var i = 0
            while (i < row.length && x < width) {
                val cp = row.codePointAt(i)
                i += Character.charCount(cp)
                val ch = String(Character.toChars(cp))
                if (ch != "." && ch != " ") {
                    val value = parsed.getOrPut(ch) {
                        val c = parseColor(colors[ch]) ?: return@getOrPut 0
                        ((c.a * 255 + 0.5).toInt() shl 24) or (c.r.toInt() shl 16) or (c.g.toInt() shl 8) or c.b.toInt()
                    }
                    argb[y * width + x] = value
                }
                x++
            }
        }
        val bmp = Bitmap.createBitmap(width, rows.size, Bitmap.Config.ARGB_8888)
        bmp.setPixels(argb, 0, width, 0, 0, width, rows.size)
        return bmp
    }
}
