package com.hikejournal.app.ui

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import kotlin.math.sin

/** A small moving park poster for the saved conditions, with no additional map or photo requests. */
internal class RecapLandscape(condition: String) {
    private val sunny = condition == "Clear" || condition == "Partly cloudy"
    private val snow = condition == "Snow"
    private val rain = condition in listOf("Rain", "Drizzle", "Thunderstorms")
    private val clear = condition == "Clear"
    private val fog = condition == "Foggy"
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sky = LinearGradient(
        0f, 0f, 0f, 660f,
        intArrayOf(0xFF0A2A2B.toInt(), if (sunny) 0xFF56A499.toInt() else 0xFF577D88.toInt(),
            if (sunny) 0xFFFFD690.toInt() else 0xFFCBDED5.toInt()),
        floatArrayOf(0f, .37f, .78f), Shader.TileMode.CLAMP,
    )
    private val cloud = Path().apply {
        moveTo(0f, 0f)
        cubicTo(12f, -29f, 40f, -40f, 78f, -36f)
        cubicTo(106f, -122f, 221f, -140f, 265f, -53f)
        cubicTo(308f, -69f, 331f, -42f, 342f, -21f)
        quadTo(393f, -24f, 405f, 0f)
        close()
    }
    private val far = Path().apply {
        moveTo(-60f, 494f)
        lineTo(110f, 379f)
        lineTo(170f, 413f)
        lineTo(230f, 396f)
        lineTo(414f, 512f)
        lineTo(590f, 374f)
        lineTo(810f, 458f)
        lineTo(810f, 900f)
        lineTo(-60f, 900f)
        close()
    }
    private val middle = Path().apply {
        moveTo(-60f, 424f)
        cubicTo(195f, 438f, 305f, 670f, 805f, 436f)
        lineTo(805f, 900f)
        lineTo(-60f, 900f)
        close()
    }
    private val forest = Path().apply {
        moveTo(-60f, 620f)
        for (i in -4..40) {
            val x = i * 21f
            val y = 626f + 86f * sin(x / 200f) - x / 7
            val height = 35f + (i * i * 41 % 69)
            // The two foreground trees frame the sky above the valley.
            val h = when (i) { 2 -> 225f; 31 -> 182f; else -> height }
            val w = h * .19f
            lineTo(x - w, y)
            for (j in 0..3) {
                val base = y - h * .2f * j
                lineTo(x - w * (.2f - .04f * j), base - h * .24f)
                lineTo(x - w * (.85f - .18f * j), base - h * .2f)
            }
            lineTo(x, y - h)
            for (j in 3 downTo 0) {
                val base = y - h * .2f * j
                lineTo(x + w * (.85f - .18f * j), base - h * .2f)
                lineTo(x + w * (.2f - .04f * j), base - h * .24f)
            }
            lineTo(x + w, y)
        }
        lineTo(820f, 1280f)
        lineTo(-80f, 1280f)
        close()
    }

    fun draw(canvas: Canvas, progress: Float) = with(canvas) {
        paint.shader = sky
        drawRect(0f, 0f, 720f, 1280f, paint)
        paint.shader = null
        if (sunny) {
            val y = 394f - 64f * progress
            paint.color = 0x34FFEDAC
            drawCircle(417f, y, 171f, paint)
            drawCircle(417f, y, 143f, paint)
            paint.color = 0xFFFFF3BC.toInt()
            drawCircle(417f, y, 111f, paint)
        }
        fun cloudAt(x: Float, y: Float, scale: Float) {
            save()
            translate(x, y)
            scale(scale, scale)
            drawPath(cloud, paint)
            restore()
        }
        if (!clear && !fog) {
            paint.color = if (sunny) 0xBDFFF2D3.toInt() else 0x6089A6AB
            cloudAt(-170f + 145f * progress, 337f, 1.08f)
            cloudAt(441f - 110f * progress, 405f, .87f)
            if (!sunny) cloudAt(65f + 115f * progress, 243f, 1.44f)
        }
        paint.color = if (sunny) 0xFF688F74.toInt() else 0xFF64878A.toInt()
        drawPath(far, paint)
        paint.color = 0xFF2D6057.toInt()
        drawPath(middle, paint)
        if (fog) {
            paint.color = 0x55F8FFEF
            cloudAt(-80f + 100f * progress, 541f, 2.2f)
        }
        if (rain || snow) {
            paint.color = 0x9CFFFBEF.toInt()
            paint.strokeWidth = 2f
            for (i in 1..80) {
                val y = 160f + (i * 143 + progress * (if (snow) 320f else 1780f)) % 550
                val x = (i * 197 + 830 - y * .16f) % 780
                if (snow) drawCircle(x, y, 2f + i % 3, paint) else drawLine(x, y, x - 4, y + 25, paint)
            }
        }
        save()
        translate(-38 * progress, 0f)
        paint.color = 0xFF09251F.toInt()
        drawPath(forest, paint)
        restore()
    }
}
