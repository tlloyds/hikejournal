package com.hikejournal.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.hikejournal.app.data.MapRoute
import kotlin.math.ceil

/** Each miniature has its own scale. Separate GPS segments never acquire connecting lines. */
@Composable
internal fun RoutePrint(routes: List<MapRoute>, modifier: Modifier, reveal: () -> Float) {
    val columns = when (routes.size) {
        1 -> 1
        in 2..4 -> 2
        in 5..9 -> 3
        else -> 4
    }
    Spacer(modifier.semantics {
        contentDescription = "GPS traces from ${routes.size} recorded ${plural(routes.size, "hike")}"
    }.drawWithCache {
        val rows = ceil(routes.size.toFloat() / columns).toInt()
        val width = size.width / columns
        val height = size.height / rows
        val strokes = routes.mapIndexed { index, route ->
            val row = index / columns
            val inRow = minOf(columns, routes.size - row * columns)
            val x = (index % columns + (columns - inRow) / 2f) * width
            val y = row * height
            projectShareRoute(route.segments, width, height, minOf(width, height) * .11f).map { points ->
                val path = Path().apply {
                    moveTo(x + points.first().x, y + points.first().y)
                    for (point in points.drop(1)) lineTo(x + point.x, y + point.y)
                }
                path to PathMeasure().apply { setPath(path, false) }
            }
        }
        val stroke = Stroke(width = if (routes.size == 1) 4.dp.toPx() else 2.5.dp.toPx(),
            cap = StrokeCap.Round, join = StrokeJoin.Round)
        val trace = Path()
        onDrawBehind {
            val amount = reveal()
            strokes.forEachIndexed { index, paths ->
                val fraction = (amount * 1.5f - .5f * index / routes.size).coerceIn(0f, 1f)
                val ink = if (index % 3 == 1) WrappedApricot else WrappedLime
                paths.forEach { (path, measure) ->
                    drawPath(path, Color.White.copy(alpha = .25f), style = stroke)
                    trace.reset()
                    measure.getSegment(0f, measure.length * fraction, trace, true)
                    drawPath(trace, ink, style = stroke)
                    if (measure.length > 0 && fraction < 1f) {
                        val tip = measure.getPosition(measure.length * fraction)
                        drawCircle(Color.White, stroke.width * 1.4f, tip)
                    }
                }
            }
        }
    })
}

@Composable
internal fun WrappedSatellite(
    route: MapRoute, modifier: Modifier, reveal: () -> Float, assets: WrappedSceneAssets? = null,
) {
    val context = LocalContext.current
    BoxWithConstraints(modifier) {
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val liveMap by produceState<android.graphics.Bitmap?>(null, route, width, height, assets != null) {
            if (assets != null) return@produceState
            if (width <= 0 || height <= 0) return@produceState
            val scale = minOf(1f, 1920f / maxOf(width, height))
            value = captureSatelliteRouteMap(context, route.segments, (width * scale).toInt(), (height * scale).toInt(),
                verticalPaddingFraction = .30f)
        }
        val map = if (assets != null) assets.satellites[route.hikeId] else liveMap
        val liveOpacity by animateFloatAsState(if (map == null) 0f else 1f, tween(600), label = "Satellite fade")
        val opacity = if (assets == null) liveOpacity else if (map == null) 0f else (reveal() * 2.5f).coerceIn(0f, 1f)
        if (opacity < 1f) {
            RoutePrint(listOf(route), Modifier.align(Alignment.Center).fillMaxWidth().fillMaxHeight(.47f), reveal)
        }
        map?.let { bitmap ->
            Image(bitmap.asImageBitmap(), "Satellite view of the recorded route", Modifier.fillMaxSize()
                .graphicsLayer { alpha = opacity }, contentScale = ContentScale.Crop)
        }
    }
}
