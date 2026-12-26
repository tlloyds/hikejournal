package com.hikejournal.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Scale
import com.hikejournal.app.data.YearbookMonthSummary
import com.hikejournal.app.data.YearbookPhoto
import java.time.Month
import java.util.Locale

internal val WrappedPine = Color(0xFF0C241B)
internal val WrappedLime = Color(0xFFD0FA83)
internal val WrappedApricot = Color(0xFFFFB174)
private val Cream = Color(0xFFFFFBEB)

internal data class WrappedSceneAssets(
    val photos: Map<String, android.graphics.Bitmap>,
    val satellites: Map<String, android.graphics.Bitmap>,
)

@Composable
internal fun WrappedScene(
    story: WrappedStory,
    page: WrappedPage,
    active: Boolean,
    progress: () -> Float,
    assets: WrappedSceneAssets? = null,
) {
    val chapter = page.chapter
    val entrance = remember { Animatable(0f) }
    LaunchedEffect(active, assets != null) {
        if (assets == null) {
            if (active) entrance.animateTo(1f, tween(850, easing = LinearOutSlowInEasing))
            else entrance.snapTo(0f)
        }
    }
    val trace = remember { Animatable(0f) }
    LaunchedEffect(active, assets != null) {
        if (assets == null) {
            if (active) trace.animateTo(1f, tween(1450))
            else trace.snapTo(0f)
        }
    }
    // The export clock can seek directly to any frame of the same scene.
    val reveal = {
        if (assets != null) FastOutSlowInEasing.transform((progress() * page.durationMillis / 1450f).coerceIn(0f, 1f))
        else trace.value
    }
    val edition = story.edition
    val summary = story.summary
    val frameIndex by remember(page.frames, active, progress) {
        derivedStateOf {
            (progress() * page.frames.size).toInt().coerceIn(0, page.frames.lastIndex.coerceAtLeast(0))
        }
    }
    val frame = page.frames.getOrNull(frameIndex)
    val track = (chapter as? Chapter.Trail)?.route
    PatternedForestSurface(Modifier.fillMaxSize()) {
        val tint = when (chapter) {
            is Chapter.Time -> Color(0xD9A24D26)
            is Chapter.Peak -> Color(0xCC0E6866)
            is Chapter.Place -> Color(0xBD694324)
            else -> Color(0xAA234735)
        }
        Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(
            WrappedPine.copy(.72f), tint, WrappedPine.copy(.85f),
        ))))
        if (track != null) {
            WrappedSatellite(track, Modifier.fillMaxSize(), reveal, assets)
        } else if (frame != null) {
            if (frameIndex > 0) {
                WrappedPhoto(page.frames[frameIndex - 1], progress, assets) { 1f }
            }
            WrappedPhoto(frame, progress, assets) {
                if (frameIndex == 0) 1f else {
                    val elapsed = (progress() * page.frames.size - frameIndex) * page.durationMillis / page.frames.size
                    (elapsed / 650f).coerceIn(0f, 1f)
                }
            }
        }
        val dark = Color(0xFF04140E)
        val dense = chapter == Chapter.Recap || chapter is Chapter.Peak
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
            0f to dark.copy(.82f), .22f to dark.copy(if (dense) .42f else .08f),
            .46f to dark.copy(if (dense) .66f else .15f),
            .75f to dark.copy(if (dense) .87f else .62f), 1f to dark.copy(.96f),
        )))
        BoxWithConstraints(
            Modifier.fillMaxSize().safeDrawingPadding().padding(top = 78.dp, bottom = 90.dp)
                .padding(horizontal = 26.dp),
        ) {
            val height = maxHeight
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                    .heightIn(min = height).graphicsLayer {
                        val amount = if (assets != null) {
                            LinearOutSlowInEasing.transform((progress() * page.durationMillis / 850f).coerceIn(0f, 1f))
                        } else entrance.value
                        alpha = .35f + .65f * amount
                        translationY = (1f - amount) * 26.dp.toPx()
                    },
                verticalArrangement = Arrangement.Bottom,
            ) {
                when (chapter) {
                    Chapter.Cover -> {
                        BrandMark(Modifier.size(58.dp, 69.dp))
                        FittedLine("HikeJournal", 76, Cream)
                        FittedLine("Field Notes", 78, WrappedLime, serif = true)
                        Spacer(Modifier.height(16.dp))
                        Kicker(if (edition.isComplete) periodName(edition.periodType, edition.periodStart)
                            else "${periodName(edition.periodType, edition.periodStart)} · ${edition.periodType} so far", Cream)
                        if (edition.coverNote.isNotBlank()) Caption(edition.coverNote)
                        Spacer(Modifier.height(26.dp))
                    }
                    is Chapter.Distance -> {
                        val miles = summary.miles > 0
                        if (chapter.routes.isNotEmpty()) {
                            RoutePrint(chapter.routes, Modifier.fillMaxWidth().height((height * .46f).coerceAtLeast(132.dp)), reveal)
                            Spacer(Modifier.height(16.dp))
                        }
                        Kicker(if (miles) "You covered" else "You logged")
                        FittedLine(if (miles) milesText(summary.miles) else countText(summary.outingCount), 120, WrappedLime)
                        Headline(if (miles) "miles" else plural(summary.outingCount, "hike"))
                        val detail = buildList {
                            if (miles && summary.outingCount > 0) add("${summary.outingCount} ${plural(summary.outingCount, "hike")}")
                            if (summary.placeCount > 0) add("${summary.placeCount} ${plural(summary.placeCount, "place")}")
                        }
                        if (detail.isNotEmpty()) Caption(detail.joinToString("  ·  "))
                    }
                    is Chapter.Time -> {
                        if (frame == null) {
                            TrailSun(Modifier.fillMaxWidth().height((height * .51f).coerceAtLeast(120.dp)), reveal)
                            Spacer(Modifier.height(18.dp))
                        }
                        Kicker("Recorded trail time", WrappedApricot)
                        FittedLine(trailTime(story.seconds), 105, Cream)
                        val days = story.seconds / 86_400
                        if (days > 0) Headline(if (days == 1L) "A full day outside." else "$days full days outside.")
                        if (story.timedHikes in 1 until summary.outingCount) {
                            Caption("${countText(story.timedHikes)} of ${countText(summary.outingCount)} hikes have recorded time")
                        } else if (chapter.favoriteDay != null) Caption(chapter.favoriteDay)
                    }
                    is Chapter.Trail -> {
                        val hike = chapter.outing
                        Kicker(if (chapter.longest) "Your longest hike" else "A route to remember", WrappedApricot)
                        Headline(hike.title.ifBlank { hike.locationName.ifBlank { "On the trail" } })
                        Caption(listOfNotNull(hike.locationName.takeIf { it.isNotBlank() && it != hike.title },
                            storyDate(hike.date).takeIf { it.isNotBlank() },
                            hike.distanceMiles.takeIf { it > 0 }?.let { "${milesText(it)} mi" },
                            hike.durationSeconds.takeIf { it > 0 }?.let(::trailTime)).joinToString("  ·  "))
                        if (track != null) {
                            Text("Esri · Maxar · Earthstar Geographics · GIS User Community",
                                Modifier.padding(top = 10.dp), color = Color.White.copy(.82f), fontSize = 10.sp, lineHeight = 13.sp)
                        }
                    }
                    is Chapter.Peak -> {
                        Kicker("Your biggest month")
                        val month = chapter.month
                        FittedLine(Month.of(month.month).getDisplayName(java.time.format.TextStyle.FULL, Locale.US), 80, Cream, true)
                        MileageChart(edition.monthlySequence, month, reveal)
                        Headline("${milesText(month.miles)} miles")
                        Caption("Across ${month.outingCount} ${plural(month.outingCount, "hike")}")
                    }
                    is Chapter.Place -> {
                        if (frame == null && chapter.routes.isNotEmpty()) {
                            RoutePrint(chapter.routes, Modifier.fillMaxWidth().height((height * .44f).coerceAtLeast(120.dp)), reveal)
                            Spacer(Modifier.height(18.dp))
                        }
                        Kicker("You kept coming back")
                        Headline(chapter.name)
                        FittedLine("${chapter.visits} visits", 72, WrappedApricot)
                    }
                    is Chapter.Guide -> {
                        Kicker("In your field guide")
                        FittedLine(countText(summary.speciesCount), 114, WrappedLime)
                        Headline("species")
                        if (edition.firstRecords.isNotEmpty()) {
                            Caption("${countText(edition.firstRecords.size)} new to your guide")
                        }
                        chapter.discovery?.let {
                            val detail = listOf(speciesDisplayName(it), it.locationName, storyDate(it.date)).filter { part -> part.isNotBlank() }.distinct()
                            if (detail.isNotEmpty()) Caption(detail.joinToString("  ·  "))
                        }
                    }
                    is Chapter.SpeciesGroup -> {
                        val group = chapter.group
                        Kicker("In your field guide")
                        FittedLine(countText(group.speciesCount), 114, WrappedLime)
                        Headline(when (group.group) {
                            "plants" -> "plant species"
                            "animals" -> "animal species"
                            "fungi" -> "fungi species"
                            else -> "other species"
                        })
                        group.photo?.let {
                            val detail = listOf(speciesDisplayName(it), it.locationName, storyDate(it.date)).filter { part -> part.isNotBlank() }.distinct()
                            if (detail.isNotEmpty()) Caption(detail.joinToString("  ·  "))
                        }
                    }
                    Chapter.Photos -> {
                        if (story.photoCount > 0) {
                            FittedLine(countText(story.photoCount), 116, Cream)
                            Headline(story.photoLabel)
                        } else Headline("From your hikes")
                        val photo = frame
                        if (photo != null) {
                            val location = photo.commonName.ifBlank { photo.caption }
                            Caption(listOf(storyDate(photo.date), photo.locationName, location)
                                .filter { it.isNotBlank() }.distinct().joinToString("  ·  "))
                        }
                    }
                    Chapter.Recap -> {
                        BrandMark(Modifier.size(40.dp, 48.dp))
                        FittedLine("HikeJournal", 48, Cream)
                        FittedLine("Field Notes", 54, WrappedLime, true)
                        Spacer(Modifier.height(12.dp))
                        Kicker(edition.label, Cream)
                        Spacer(Modifier.height(24.dp))
                        story.totals.forEach { (value, label) ->
                            HorizontalDivider(color = Cream.copy(.3f))
                            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(label, Modifier.weight(1f), color = Cream, style = MaterialTheme.typography.titleMedium)
                                Text(value, color = WrappedLime, style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold, fontSize = 26.sp, lineHeight = 30.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WrappedPhoto(
    photo: YearbookPhoto, progress: () -> Float, assets: WrappedSceneAssets?, opacity: () -> Float,
) {
    val context = LocalContext.current
    val modifier = Modifier.fillMaxSize().graphicsLayer {
            val scale = 1f + .09f * progress()
            scaleX = scale
            scaleY = scale
            alpha = opacity()
    }
    val description = photo.caption.ifBlank { photo.commonName.ifBlank { "Journal photo" } }
    val bitmap = assets?.photos?.get(photo.photoId)
    if (bitmap != null) {
        Image(bitmap.asImageBitmap(), description, modifier, contentScale = ContentScale.Crop)
    } else if (assets == null) {
        val request = remember(photo.url) { ImageRequest.Builder(context).data(photo.url).size(1440).scale(Scale.FILL).crossfade(350).build() }
        AsyncImage(model = request, contentDescription = description, contentScale = ContentScale.Crop, modifier = modifier)
    }
}

@Composable
private fun MileageChart(months: List<YearbookMonthSummary>, peak: YearbookMonthSummary, reveal: () -> Float) {
    Row(Modifier.fillMaxWidth().padding(vertical = 34.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        for (month in 1..12) {
            val miles = months.firstOrNull { it.month == month }?.miles ?: 0.0
            val color = if (month == peak.month) WrappedLime else Cream
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.height(162.dp).fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
                    Spacer(Modifier.fillMaxWidth().height((miles / peak.miles * 155 + 4).dp)
                        .graphicsLayer {
                            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(.5f, 1f)
                            scaleY = (reveal() * 1.4f - month * .03f).coerceIn(.02f, 1f)
                        }.background(if (miles > 0) color else Cream.copy(.4f), CircleShape))
                }
                Text(Month.of(month).name.take(1), Modifier.padding(top = 6.dp), color = color,
                    style = MaterialTheme.typography.labelSmall, maxLines = 1)
            }
        }
    }
}

@Composable
private fun FittedLine(text: String, maximum: Int, color: Color, serif: Boolean = false) {
    val base = if (serif) MaterialTheme.typography.displayLarge else MaterialTheme.typography.titleLarge
    val style = base.copy(fontSize = maximum.sp, fontWeight = FontWeight.Bold, lineHeight = (maximum * 1.09).sp,
        letterSpacing = (-.035 * maximum).sp, fontStyle = if (serif) FontStyle.Italic else FontStyle.Normal)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val measured = rememberTextMeasurer().measure(text, style, softWrap = false, maxLines = 1)
        val ratio = (constraints.maxWidth * .97f / measured.size.width.coerceAtLeast(1)).coerceAtMost(1f)
        Text(text, style = style.copy(fontSize = style.fontSize * ratio, lineHeight = style.lineHeight * ratio,
            letterSpacing = style.letterSpacing * ratio), color = color, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun Headline(text: String) {
    Text(text, style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Bold, color = Cream,
        maxLines = 3, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun Kicker(text: String, color: Color = WrappedLime) {
    Text(text.uppercase(Locale.US), color = color, style = MaterialTheme.typography.labelMedium,
        letterSpacing = 1.8.sp, fontWeight = FontWeight.Bold)
}

@Composable
private fun Caption(text: String) {
    Text(text, Modifier.padding(top = 10.dp), color = Cream, style = MaterialTheme.typography.titleMedium,
        maxLines = 3, overflow = TextOverflow.Ellipsis)
}

// A sunrise dial for timed hikes without a second photograph.
@Composable
private fun TrailSun(modifier: Modifier, reveal: () -> Float) {
    Canvas(modifier) {
        val r = size.minDimension * .36f
        val amount = reveal()
        val focus = center + Offset(0f, (1 - amount) * r * .6f)
        drawCircle(Brush.verticalGradient(listOf(Color(0xFFFFE3A2), WrappedApricot, Color(0xFFFF6844)),
            focus.y - r, focus.y + r), r, focus)
        repeat(60) { tick ->
            if (tick <= amount * 60) rotate(tick * 6f, focus) {
                val major = tick % 5 == 0
                drawLine(if (major) Cream else WrappedApricot.copy(.72f),
                    focus - Offset(0f, r * 1.1f), focus - Offset(0f, r * if (major) 1.32f else 1.19f),
                    if (major) 2.5.dp.toPx() else 1.dp.toPx())
            }
        }
    }
}
