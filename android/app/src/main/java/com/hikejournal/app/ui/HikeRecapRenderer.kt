package com.hikejournal.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import androidx.core.content.res.ResourcesCompat
import com.hikejournal.app.R
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt

/** Draws in portrait video coordinates. Playback and export use separate instances of the same scene. */
internal class HikeRecapRenderer(context: Context, private val recap: HikeRecap, private val assets: HikeRecapAssets) {
    private val brand = ResourcesCompat.getFont(context, R.font.quicksand_700)
    private val display = ResourcesCompat.getFont(context, R.font.cormorant_garamond_700)
    private val mark = BitmapFactory.decodeResource(context.resources, R.drawable.hj_logo_color_icon)
    private val pattern = BitmapFactory.decodeResource(context.resources, R.drawable.hj_pattern_green)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val cream = 0xFFFFFBEB.toInt()
    private val lime = 0xFFD0FA83.toInt()
    private val apricot = 0xFFFFB174.toInt()
    private val pine = 0xFF061D14.toInt()
    private val shade = LinearGradient(0f, 0f, 0f, 1280f,
        intArrayOf(0xC004140E.toInt(), 0x1004140E, 0x1604140E, 0xF504140E.toInt()),
        floatArrayOf(0f, .23f, .47f, .9f), Shader.TileMode.CLAMP)
    private val landscape = recap.weather?.let { RecapLandscape(it.condition) }
    private val speciesPhoto = recap.sightings.lastOrNull()?.let { assets.photos[it.photo.id] }
    private val spark = Path().apply {
        moveTo(0f, -1f)
        quadTo(.1f, -.1f, .72f, 0f)
        quadTo(.1f, .1f, 0f, 1f)
        quadTo(-.1f, .1f, -.72f, 0f)
        quadTo(-.1f, -.1f, 0f, -1f)
        close()
    }
    private val fractions = recap.path.progressBySegment()
    private val route = Path().apply {
        for (segment in assets.track) segment.forEachIndexed { i, p ->
            if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y)
        }
    }
    private val traveled = Path()
    private val iris = Path()
    private val bounds = RectF()

    private fun ease(value: Float): Float {
        val t = value.coerceIn(0f, 1f)
        return t * t * (3 - 2 * t)
    }

    private fun Canvas.photo(bitmap: Bitmap, zoom: Float = 1f) {
        val scale = maxOf(720f / bitmap.width, 1280f / bitmap.height) * zoom
        val w = bitmap.width * scale / 2
        val h = bitmap.height * scale / 2
        bounds.set(360 - w, 640 - h, 360 + w, 640 + h)
        paint.color = Color.WHITE
        drawBitmap(bitmap, null, bounds, paint)
    }

    private fun Canvas.gradient() {
        paint.color = Color.WHITE
        paint.shader = shade
        drawRect(0f, 0f, 720f, 1280f, paint)
        paint.shader = null
    }

    private fun Canvas.line(text: String, y: Float, size: Float, color: Int, x: Float = 54f,
                            width: Float = 612f, serif: Boolean = false) {
        paint.typeface = if (serif) display else brand
        paint.color = color
        paint.textSize = size
        val length = paint.measureText(text)
        if (length > width) paint.textSize *= width / length
        drawText(text, x, y, paint)
    }

    private fun Canvas.heading(value: String, bottom: Float, kicker: String) {
        paint.typeface = display
        paint.textSize = 80f
        val lines = textLines(value, paint, 612f, 2)
        line(kicker, bottom - (lines.size - 1) * 78f - 94f, 26f, lime)
        lines.forEachIndexed { index, text ->
            line(text, bottom - (lines.lastIndex - index) * 78f, 80f, cream, serif = true)
        }
    }

    // Use the very same distance fractions as the GPS matches, even on multi-segment routes.
    private fun position(progress: Float, trace: Path? = null): ShareRoutePoint {
        trace?.rewind()
        for ((index, points) in assets.track.withIndex()) {
            val values = fractions[index]
            trace?.moveTo(points.first().x, points.first().y)
            for (i in 1 until points.size) {
                val end = points[i]
                if (progress < values[i]) {
                    val start = points[i - 1]
                    val t = (progress - values[i - 1]) / (values[i] - values[i - 1])
                    val p = ShareRoutePoint(start.x + t * (end.x - start.x), start.y + t * (end.y - start.y))
                    trace?.lineTo(p.x, p.y)
                    return p
                }
                trace?.lineTo(end.x, end.y)
            }
        }
        return assets.track.last().last()
    }

    private val pins = if (recap.mapped) recap.sightings.mapNotNull { stop ->
        stop.progress?.let { it to position(it) }
    } else emptyList()

    private fun Canvas.map(frame: RecapFrame, focus: Float): ShareRoutePoint {
        val point = position(frame.progress, traveled)
        val zoom = 1f + 1.35f * focus
        val tx = ((360f - point.x * 2.35f) * focus).coerceIn(720f * (1 - zoom), 0f)
        val ty = ((580f - point.y * 2.35f) * focus).coerceIn(1280f * (1 - zoom), 0f)
        val x = point.x * zoom + tx
        val y = point.y * zoom + ty
        save()
        translate(tx, ty)
        scale(zoom, zoom)
        photo(assets.satellite ?: pattern)
        restore()
        drawColor(0x4604190E)
        gradient()
        save()
        translate(tx, ty)
        scale(zoom, zoom)
        paint.style = Paint.Style.STROKE
        fun stroke(path: Path, width: Float, color: Int) {
            paint.strokeWidth = width / zoom
            paint.color = color
            drawPath(path, paint)
        }
        stroke(route, 12f, 0x95051910.toInt())
        stroke(route, 5f, 0xAAFFFBEB.toInt())
        stroke(traveled, 16f, 0xC004140E.toInt())
        stroke(traveled, 8f, lime)
        paint.style = Paint.Style.FILL
        for ((progress, pin) in pins) {
            paint.color = pine
            drawCircle(pin.x, pin.y, 11f / zoom, paint)
            paint.color = if (progress <= frame.progress) apricot else cream
            drawCircle(pin.x, pin.y, 7f / zoom, paint)
        }
        restore()
        paint.color = 0x55D0FA83
        drawCircle(x, y, 25f + 24f * focus, paint)
        paint.color = cream
        drawCircle(x, y, 15f + 7f * focus, paint)
        paint.color = if (focus > 0) apricot else pine
        drawCircle(x, y, 9f + 6f * focus, paint)
        return ShareRoutePoint(x, y)
    }

    private fun Canvas.wordmark() {
        paint.color = Color.WHITE
        bounds.set(54f, 60f, 113f, 130f)
        drawBitmap(mark, null, bounds, paint)
        line("HikeJournal", 108f, 40f, cream, x = 128f)
    }

    private fun Canvas.sparks(millis: Int, x: Float, y: Float) {
        for (i in 0..2) {
            val t = ease((millis - 140 * i) / 560f)
            if (t == 0f) continue
            val size = (if (i == 0) 46f else 22f) * t
            save()
            translate(x + (if (i == 1) -60f else if (i == 2) 51f else 0f) * t, y + (1 - t) * 35f - i * 24f)
            rotate((1 - t) * 60f)
            scale(size, size)
            paint.color = if (i == 0) apricot else lime
            drawPath(spark, paint)
            restore()
        }
    }

    private fun Canvas.weatherScene(weather: RecapWeather, millis: Int) {
        landscape?.draw(this, millis.toFloat() / RECAP_WEATHER_MS)
        val rise = 54f * (1 - ease(millis / 660f))
        line("TRAIL WEATHER", 775f + rise, 26f, lime)
        line(weather.temperature.ifEmpty { weather.condition.ifEmpty { "Conditions" } },
            900f + rise, 116f, cream)
        if (weather.temperature.isNotEmpty()) line(weather.condition, 982f + rise, 72f, apricot, serif = true)
        weather.details.chunked(2).forEachIndexed { index, values ->
            line(values.joinToString("   ·   "), 1060f + index * 52f + rise, 32f, cream)
        }
        line(weather.credit, 1214f, 21f, cream)
    }

    private fun Canvas.speciesScene(millis: Int) {
        val stats = recap.stats
        photo(speciesPhoto ?: pattern, 1f + .055f * millis / RECAP_SPECIES_MS)
        gradient()
        drawColor(0x7104140E)
        val amount = ease(millis / 950f)
        val top = 645f - stats.groups.size * 54f + (1 - amount) * 36f
        line(countText((amount * stats.speciesCount).roundToInt().coerceAtLeast(1)),
            top + 115f, 210f, lime, width = 485f)
        sparks(millis, 590f, top + 45f)
        line("Species observed", top + 204f, 78f, cream, serif = true)
        if (stats.identifiedPhotos > 0) {
            line("${countText(stats.identifiedPhotos)} ${plural(stats.identifiedPhotos, "photo")} with IDs",
                top + 266f, 34f, cream)
        }
        val largest = stats.groups.maxOfOrNull { it.second } ?: return
        stats.groups.forEachIndexed { i, (group, count) ->
            val y = top + 344f + i * 92f
            line(group.replaceFirstChar { it.uppercase() }, y, 34f, cream, width = 460f)
            val text = countText(count)
            paint.typeface = brand
            paint.textSize = 34f
            line(text, y, 34f, lime, 666f - paint.measureText(text))
            paint.color = 0x46FFFBEB
            drawRoundRect(54f, y + 18f, 666f, y + 28f, 5f, 5f, paint)
            paint.color = if (i == 0) lime else apricot
            val length = 612f * count / largest * ease((millis - 220 - 110 * i) / 720f)
            drawRoundRect(54f, y + 18f, 54f + length, y + 28f, 5f, 5f, paint)
        }
    }

    private fun Canvas.finale(millis: Int) {
        val amount = ease(millis / 650f)
        drawColor(Color.argb((175 * amount).toInt(), 4, 20, 14))
        val y = 540f + (3 - (recap.totals.size + 1) / 2) * 65f + (1 - amount) * 40f
        sparks(millis, 559f, y - 236f)
        heading(recap.title, y, "HIKE COMPLETE")
        line(recap.date, y + 61f, 32f, cream)
        recap.totals.forEachIndexed { i, (value, label) ->
            val x = 54f + i % 2 * 322f
            val baseline = y + 189f + i / 2 * 157f + 44f * (1 - ease((millis - i * 100) / 540f))
            line(value, baseline, 64f, lime, x, 288f)
            line(label, baseline + 44f, 30f, cream, x, 288f)
        }
    }

    fun draw(canvas: Canvas, millis: Int) = with(canvas) {
        val frame = recap.frame(millis)
        val stop = frame.stop
        val located = recap.mapped && stop?.progress != null
        val edge = min(frame.stopMillis, recap.stopDuration - frame.stopMillis)
        val focus = if (located) ease(edge / 650f) else 0f
        val open = if (stop != null) ease((edge - if (located) 600 else 0) / 500f) else 0f
        val image = stop?.let { assets.photos[it.photo.id] }

        save()
        clipRect(0f, 0f, 720f, 1280f)
        drawColor(pine)
        if (frame.weatherMillis >= 0 || frame.speciesMillis >= 0) {
            if (frame.weatherMillis >= 0) weatherScene(checkNotNull(recap.weather), frame.weatherMillis)
            else speciesScene(frame.speciesMillis)
            wordmark()
            restore()
            return@with
        }
        val origin = if (recap.mapped) map(frame, focus) else {
            photo(pattern)
            gradient()
            ShareRoutePoint(360f, 640f)
        }
        if (stop != null && image != null && open > 0) {
            save()
            iris.rewind()
            iris.addCircle(origin.x, origin.y, 1040f * open, Path.Direction.CW)
            clipPath(iris)
            photo(image, 1f + .055f * frame.stopMillis / recap.stopDuration)
            gradient()
            val rise = 42f * (1f - open)
            val index = recap.sightings.indexOf(stop) + 1
            val mile = if (located) "   ·   " + String.format(Locale.US, "%.2f MI", recap.miles * frame.progress) else ""
            val label = if (stop.identified) "SIGHTING" else "PHOTO"
            heading(stop.displayName, 1065f + rise, "$label  $index / ${recap.sightings.size}$mile")
            line(stop.scientificName, 1128f + rise, 34f, cream, serif = true)
            restore()
        }
        if (frame.finishMillis >= 0) {
            finale(frame.finishMillis)
        } else if (open == 0f) {
            if (millis < RECAP_INTRO_MS) {
                save()
                translate(0f, 48f * (1f - ease(millis / 700f)))
                heading(recap.title, 1065f, "HIKE RECAP")
                line(recap.date, 1128f, 32f, cream)
                restore()
            } else if (recap.mapped && (stop == null || located)) {
                line(String.format(Locale.US, "%.2f mi", recap.miles * frame.progress), 1080f, 78f, lime)
                line(recap.title, 1134f, 32f, cream)
            }
        }
        wordmark()
        if (recap.mapped && assets.satellite != null && open < 1f) {
            line("Esri · Maxar · Earthstar Geographics · GIS User Community", 1214f, 19f, cream)
        }
        restore()
    }
}
