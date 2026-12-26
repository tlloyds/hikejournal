package com.hikejournal.app.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import androidx.core.content.FileProvider
import androidx.core.content.res.ResourcesCompat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.hikejournal.app.R
import com.hikejournal.app.data.MapRoute
import com.hikejournal.app.data.YearbookPhoto
import java.io.File
import java.time.Month
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

private const val VIDEO_WIDTH = 720
private const val VIDEO_HEIGHT = 1280
private const val VIDEO_FPS = 20
private const val VIDEO_MIME = MediaFormat.MIMETYPE_VIDEO_AVC

internal data class WrappedVideoOptions(
    val photos: Boolean = true,
    val routesAndPlaces: Boolean = true,
    val note: Boolean = false,
)

@Composable
internal fun WrappedPageShareDialog(story: WrappedStory, index: Int, progress: Float, dismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var options by remember { mutableStateOf(WrappedVideoOptions()) }
    var preview by remember(options) { mutableStateOf<Bitmap?>(null) }
    var error by remember(options) { mutableStateOf<String?>(null) }
    var sharing by remember { mutableStateOf(false) }
    LaunchedEffect(story, index, progress, options) {
        try {
            preview = renderWrappedPage(context, story, index, progress, options)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = "Couldn’t prepare the page. Try turning off the photo."
        }
    }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("Share this Field Notes page") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                preview?.let {
                    Image(it.asImageBitmap(), "Field Notes page preview",
                        Modifier.fillMaxWidth().heightIn(max = 300.dp).aspectRatio(9f / 16f))
                }
                if (preview == null && error == null) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                @Composable
                fun Option(label: String, checked: Boolean, change: (Boolean) -> Unit) {
                    Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = change),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(label, Modifier.weight(1f))
                        Switch(checked, onCheckedChange = null)
                    }
                }
                Option("Include journal photo", options.photos) { options = options.copy(photos = it) }
                Option("Include route and place", options.routesAndPlaces) { options = options.copy(routesAndPlaces = it) }
                if (story.pages.getOrNull(index)?.chapter == Chapter.Cover && story.edition.coverNote.isNotBlank()) {
                    Option("Include cover note", options.note) { options = options.copy(note = it) }
                }
                Text("Photos may contain visible location clues.", style = MaterialTheme.typography.bodySmall)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            Button(enabled = preview != null && !sharing, onClick = {
                val bitmap = preview ?: return@Button
                sharing = true
                scope.launch {
                    try {
                        val uri = wrappedFile(context, "jpg") {
                            check(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it))
                        }
                        launchPreparedImageShare(context, PreparedImageShare(arrayListOf(uri),
                            "HikeJournal Field Notes · ${story.edition.label}", 0), "Share Field Notes page", "Field Notes page")
                        dismiss()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        error = "Couldn’t share the page. Please try again."
                    } finally {
                        sharing = false
                    }
                }
            }) { Text("Share page") }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } },
    )
}

private suspend fun loadWrappedPhoto(context: Context, photo: YearbookPhoto): Bitmap {
    val result = context.imageLoader.execute(
        ImageRequest.Builder(context).data(photo.url).size(VIDEO_WIDTH, VIDEO_HEIGHT)
            .allowHardware(false).build()
    )
    check(result is SuccessResult) { "A story photo could not be loaded. Try again or turn off photos." }
    val drawable = result.drawable
    val bitmap = Bitmap.createBitmap(
        drawable.intrinsicWidth.coerceAtLeast(1), drawable.intrinsicHeight.coerceAtLeast(1), Bitmap.Config.ARGB_8888
    )
    drawable.setBounds(0, 0, bitmap.width, bitmap.height)
    drawable.draw(Canvas(bitmap))
    return bitmap
}

private suspend fun renderWrappedPage(
    context: Context, story: WrappedStory, index: Int, progress: Float, options: WrappedVideoOptions,
): Bitmap = withContext(Dispatchers.IO) {
    val page = story.pages[index]
    val frame = page.frames.getOrNull((progress * page.frames.size).toInt().coerceIn(0, (page.frames.size - 1).coerceAtLeast(0)))
    val photo = if (options.photos && frame != null) loadWrappedPhoto(context, frame) else null
    var satellite: Bitmap? = null
    var renderer: WrappedVideoRenderer? = null
    try {
        val routes = if (!options.routesAndPlaces) emptyList() else when (val chapter = page.chapter) {
            is Chapter.Distance -> chapter.routes.take(8)
            is Chapter.Trail -> listOfNotNull(chapter.route)
            is Chapter.Place -> chapter.routes.take(6)
            else -> emptyList()
        }
        if (options.routesAndPlaces) {
            satellite = (page.chapter as? Chapter.Trail)?.route?.let {
                captureSatelliteRouteMap(context, it.segments, VIDEO_WIDTH, VIDEO_HEIGHT, .30f)
            }
        }
        val selected = page.copy(frames = listOfNotNull(frame))
        val videoPage = VideoPage(selected, listOfNotNull(photo), if (satellite == null) videoRoutePaths(routes) else emptyList(), satellite, 4)
        renderer = WrappedVideoRenderer(context, story, options)
        renderer.frame(videoPage, .8f, index, story.pages.size).copy(Bitmap.Config.ARGB_8888, false)
    } finally {
        renderer?.close()
        photo?.recycle()
        satellite?.recycle()
    }
}

@Composable
internal fun WrappedVideoDialog(story: WrappedStory, dismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var options by remember { mutableStateOf(WrappedVideoOptions()) }
    var task by remember { mutableStateOf<Job?>(null) }
    var progress by remember { mutableFloatStateOf(0f) }
    var error by remember { mutableStateOf<String?>(null) }
    val working = task != null
    fun cancel() {
        task?.cancel()
        dismiss()
    }
    AlertDialog(
        onDismissRequest = ::cancel,
        title = { Text("Share your Field Notes video") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Export the full story as a portrait MP4. The video is silent.",
                    style = MaterialTheme.typography.bodyMedium)
                if (working) {
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                    Text("Creating video… ${(progress * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
                } else {
                    @Composable
                    fun Option(label: String, checked: Boolean, change: (Boolean) -> Unit) {
                        Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = change)
                            .padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(label, Modifier.weight(1f))
                            Switch(checked, onCheckedChange = null)
                        }
                    }
                    Option("Include journal photos", options.photos) { options = options.copy(photos = it) }
                    Option("Include route shapes and places", options.routesAndPlaces) { options = options.copy(routesAndPlaces = it) }
                    Option("Include cover note", options.note) { options = options.copy(note = it) }
                    Text("Photos may contain visible location clues. Exported video contains no photo metadata.",
                        style = MaterialTheme.typography.bodySmall)
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            if (!working) Button(onClick = {
                error = null
                progress = 0f
                task = scope.launch {
                    try {
                        val file = exportWrappedVideo(context, story, options) { progress = it }
                        shareWrappedVideo(context, file)
                        dismiss()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        error = e.message?.takeIf { it.startsWith("A story photo") }
                            ?: "Couldn’t create the video on this device. Please try again."
                    } finally {
                        task = null
                    }
                }
            }) { Text("Create and share") }
        },
        dismissButton = { TextButton(onClick = ::cancel) { Text("Cancel") } },
    )
}

private data class VideoPage(
    val page: WrappedPage,
    val photos: List<Bitmap>,
    val paths: List<Path>,
    val satellite: Bitmap?,
    val seconds: Int,
)

internal suspend fun exportWrappedVideo(
    context: Context,
    story: WrappedStory,
    options: WrappedVideoOptions,
    onProgress: (Float) -> Unit,
): File = withContext(Dispatchers.IO) {
    val job = currentCoroutineContext()[Job]!!
    val pages = story.pages.filter { options.routesAndPlaces || it.chapter !is Chapter.Place }
    require(pages.isNotEmpty())
    val loaded = mutableMapOf<String, Bitmap>()
    val maps = mutableListOf<Bitmap>()
    var output: File? = null
    try {
        if (options.photos) {
            for (photo in pages.flatMap { it.frames }.distinctBy { it.photoId }) {
                job.ensureActive()
                loaded[photo.photoId] = loadWrappedPhoto(context, photo)
            }
        }
        val prepared = pages.map { page ->
            val routes = if (!options.routesAndPlaces) emptyList() else when (val chapter = page.chapter) {
                is Chapter.Distance -> chapter.routes.take(8)
                is Chapter.Trail -> listOfNotNull(chapter.route)
                is Chapter.Place -> chapter.routes.take(6)
                else -> emptyList()
            }
            val satellite = if (options.routesAndPlaces) {
                (page.chapter as? Chapter.Trail)?.route?.let {
                    captureSatelliteRouteMap(context, it.segments, VIDEO_WIDTH, VIDEO_HEIGHT, .30f)
                }?.also { maps.add(it) }
            } else null
            VideoPage(page, page.frames.mapNotNull { loaded[it.photoId] },
                if (satellite == null) videoRoutePaths(routes) else emptyList(), satellite,
                if (page.chapter == Chapter.Photos) maxOf(4, page.frames.size * 2) else 4)
        }
        val dir = File(context.cacheDir, "shared_hikes").apply { mkdirs() }
        dir.listFiles().orEmpty().filter {
            (it.name.startsWith("Wrapped-") || it.name.startsWith("FieldNotes-")) &&
                System.currentTimeMillis() - it.lastModified() > 86_400_000L
        }.forEach(File::delete)
        output = File.createTempFile("FieldNotes-", ".mp4", dir)
        val renderer = WrappedVideoRenderer(context, story, options)
        try {
            encodeWrappedVideo(output, prepared, renderer, job, onProgress)
        } finally {
            renderer.close()
        }
        output
    } catch (e: Throwable) {
        output?.delete()
        throw e
    } finally {
        loaded.values.forEach(Bitmap::recycle)
        maps.forEach(Bitmap::recycle)
    }
}

private fun videoRoutePaths(routes: List<MapRoute>): List<Path> {
    if (routes.isEmpty()) return emptyList()
    val columns = if (routes.size == 1) 1 else 2
    val rows = (routes.size + columns - 1) / columns
    val width = 600f / columns
    val height = 440f / rows
    return routes.flatMapIndexed { index, route ->
        val x = 60f + (index % columns) * width
        val y = 220f + (index / columns) * height
        projectShareRoute(route.segments, width, height, 20f).filter { it.size > 1 }.map { points ->
            Path().apply {
                moveTo(x + points.first().x, y + points.first().y)
                points.drop(1).forEach { lineTo(x + it.x, y + it.y) }
            }
        }
    }
}

private class WrappedVideoRenderer(
    context: Context,
    private val story: WrappedStory,
    private val options: WrappedVideoOptions,
) {
    private val bitmap = Bitmap.createBitmap(VIDEO_WIDTH, VIDEO_HEIGHT, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(bitmap)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val pattern = BitmapFactory.decodeResource(context.resources, R.drawable.hj_pattern_green)
    private val brand = ResourcesCompat.getFont(context, R.font.quicksand_700)
    private val display = ResourcesCompat.getFont(context, R.font.cormorant_garamond_700)
    private val lime = 0xFFD0FA83.toInt()
    private val cream = 0xFFFFFBEB.toInt()
    private val apricot = 0xFFFFB174.toInt()
    private val dark = 0xFF04140E.toInt()
    private val shade = LinearGradient(0f, 0f, 0f, VIDEO_HEIGHT.toFloat(),
        intArrayOf(0xA004140E.toInt(), 0x1804140E, 0x5504140E, 0xF504140E.toInt()),
        floatArrayOf(0f, .23f, .48f, .91f), Shader.TileMode.CLAMP)

    private fun image(source: Bitmap, zoom: Float) {
        val scale = maxOf(VIDEO_WIDTH.toFloat() / source.width, VIDEO_HEIGHT.toFloat() / source.height) * zoom
        val w = source.width * scale / 2
        val h = source.height * scale / 2
        paint.color = Color.WHITE
        canvas.drawBitmap(source, null, RectF(360 - w, 640 - h, 360 + w, 640 + h), paint)
    }

    private fun line(text: String, x: Float, y: Float, size: Float, color: Int, serif: Boolean = false, maxWidth: Float = 600f) {
        paint.typeface = if (serif) display else brand
        paint.textSize = size
        paint.color = color
        if (paint.measureText(text) > maxWidth) paint.textSize *= maxWidth / paint.measureText(text)
        canvas.drawText(text, x, y, paint)
    }

    private fun heading(text: String, y: Float, size: Float = 54f, color: Int = cream): Float {
        paint.typeface = brand
        paint.textSize = size
        val lines = textLines(text, paint, 600f, 3)
        lines.forEachIndexed { i, value -> line(value, 60f, y + i * size * 1.14f, size, color) }
        return y + (lines.size - 1) * size * 1.14f
    }

    fun frame(page: VideoPage, fraction: Float, index: Int, total: Int): Bitmap {
        canvas.drawColor(dark)
        val photo = page.photos.getOrNull((fraction * page.photos.size).toInt().coerceAtMost(page.photos.lastIndex))
        image(page.satellite ?: photo ?: pattern, if (page.satellite == null) 1f + .045f * fraction else 1f)
        paint.color = Color.WHITE
        paint.shader = shade
        canvas.drawRect(0f, 0f, 720f, 1280f, paint)
        paint.shader = null
        if (page.paths.isNotEmpty()) {
            val reveal = (fraction * 3).coerceIn(0f, 1f)
            canvas.save()
            canvas.scale(.94f + .06f * reveal, .94f + .06f * reveal, 360f, 440f)
            paint.color = lime
            paint.alpha = (255 * reveal).toInt()
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 5f
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeJoin = Paint.Join.ROUND
            page.paths.forEach { canvas.drawPath(it, paint) }
            paint.style = Paint.Style.FILL
            paint.alpha = 255
            canvas.restore()
        }
        line("HikeJournal", 60f, 91f, 30f, cream)
        line("FIELD NOTES", 60f, 129f, 22f, lime)
        if (page.satellite != null) {
            line("Esri · Maxar · Earthstar Geographics · GIS User Community", 60f, 167f, 17f, cream)
        }
        val rise = (1f - (fraction * 5).coerceIn(0f, 1f)) * 26f
        canvas.save()
        canvas.translate(0f, rise)
        when (val chapter = page.page.chapter) {
            Chapter.Cover -> {
                line(periodName(story.edition.periodType, story.edition.periodStart), 60f, 830f, 34f, cream)
                line("HikeJournal", 60f, 945f, 86f, cream)
                line("Field Notes", 56f, 1064f, 112f, lime, true)
                if (options.note && story.edition.coverNote.isNotBlank()) {
                    heading(story.edition.coverNote.take(100), 1120f, 26f)
                }
            }
            is Chapter.Distance -> {
                line("You covered", 60f, 826f, 34f, apricot)
                line(milesText(story.summary.miles), 56f, 969f, 128f, lime)
                line("miles", 60f, 1050f, 60f, cream)
                line("${countText(story.summary.outingCount)} ${plural(story.summary.outingCount, "hike")} · ${countText(story.summary.placeCount)} places", 60f, 1120f, 29f, cream)
            }
            is Chapter.Time -> {
                line("Recorded trail time", 60f, 826f, 34f, apricot)
                line(trailTime(story.seconds), 56f, 970f, 100f, cream)
                if (story.timedHikes > 0) line("${countText(story.timedHikes)} of ${countText(story.summary.outingCount)} hikes timed", 60f, 1050f, 32f, lime)
                else chapter.favoriteDay?.let { line(it, 60f, 1050f, 32f, lime) }
            }
            is Chapter.Trail -> {
                line(if (chapter.longest) "Your longest hike" else "A route to remember", 60f, 826f, 34f, apricot)
                val end = heading(if (options.routesAndPlaces) chapter.outing.title else "A route to remember", 906f)
                line("${storyDate(chapter.outing.date)} · ${milesText(chapter.outing.distanceMiles)} mi", 60f, end + 58f, 30f, lime)
            }
            is Chapter.Peak -> {
                line("Your biggest month", 60f, 826f, 34f, apricot)
                line(Month.of(chapter.month.month).getDisplayName(TextStyle.FULL, Locale.US), 60f, 935f, 78f, cream, true)
                line("${milesText(chapter.month.miles)} miles", 60f, 1030f, 55f, lime)
                line("Across ${chapter.month.outingCount} hikes", 60f, 1090f, 30f, cream)
            }
            is Chapter.Place -> {
                line("You kept coming back", 60f, 826f, 34f, apricot)
                val end = heading(if (options.routesAndPlaces) chapter.name else "A place you returned to", 910f)
                line("${chapter.visits} visits", 60f, end + 65f, 42f, lime)
            }
            is Chapter.Guide -> {
                line("In your field guide", 60f, 826f, 34f, apricot)
                line(countText(story.summary.speciesCount), 56f, 970f, 128f, lime)
                line("species", 60f, 1050f, 60f, cream)
                chapter.discovery?.commonName?.takeIf { it.isNotBlank() }?.let { line(it, 60f, 1120f, 30f, cream) }
            }
            is Chapter.SpeciesGroup -> {
                line("In your field guide", 60f, 826f, 34f, apricot)
                line(countText(chapter.group.speciesCount), 56f, 970f, 128f, lime)
                val label = when (chapter.group.group) {
                    "plants" -> "plant species"
                    "animals" -> "animal species"
                    "fungi" -> "fungi species"
                    else -> "other species"
                }
                line(label, 60f, 1050f, 60f, cream)
                chapter.group.photo?.commonName?.takeIf { options.photos && it.isNotBlank() }?.let { line(it, 60f, 1120f, 30f, cream) }
            }
            Chapter.Photos -> {
                line(countText(story.photoCount), 56f, 970f, 128f, cream)
                line(story.photoLabel, 60f, 1050f, 60f, lime)
                val frames = page.page.frames
                frames.getOrNull((fraction * frames.size).toInt().coerceAtMost(frames.lastIndex))?.let {
                    if (options.photos) line(storyDate(it.date), 60f, 1120f, 30f, cream)
                }
            }
            Chapter.Recap -> {
                line("HikeJournal", 60f, 420f, 70f, cream)
                line("Field Notes", 56f, 516f, 94f, lime, true)
                line(story.edition.label, 60f, 580f, 32f, cream)
                story.totals.forEachIndexed { i, (value, label) ->
                    val y = 680f + i * 72f
                    line(label, 60f, y, 32f, cream)
                    line(value, 380f, y, 38f, lime, maxWidth = 275f)
                }
            }
        }
        canvas.restore()
        paint.color = lime
        canvas.drawRect(60f, 1212f, 60f + 600f * (index + fraction) / total, 1217f, paint)
        return bitmap
    }

    fun close() {
        bitmap.recycle()
        pattern.recycle()
    }
}

private fun encodeWrappedVideo(
    file: File, pages: List<VideoPage>, renderer: WrappedVideoRenderer, job: Job, onProgress: (Float) -> Unit,
) {
    val format = MediaFormat.createVideoFormat(VIDEO_MIME, VIDEO_WIDTH, VIDEO_HEIGHT).apply {
        setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
        setInteger(MediaFormat.KEY_BIT_RATE, 5_000_000)
        setInteger(MediaFormat.KEY_FRAME_RATE, VIDEO_FPS)
        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
        setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT601_NTSC)
        setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
        setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
    }
    val codec = MediaCodec.createEncoderByType(VIDEO_MIME)
    var muxer: MediaMuxer? = null
    var muxerStarted = false
    var codecStarted = false
    try {
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        codecStarted = true
        val writer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        muxer = writer
        val info = MediaCodec.BufferInfo()
        var track = -1
        fun drain(end: Boolean) {
            var idle = 0
            while (true) {
                job.ensureActive()
                val index = codec.dequeueOutputBuffer(info, if (end) 10_000 else 0)
                when {
                    index == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        if (!end) return
                        check(++idle < 1000) { "Video encoder timed out." }
                    }
                    index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        check(!muxerStarted)
                        track = writer.addTrack(codec.outputFormat)
                        writer.start()
                        muxerStarted = true
                    }
                    index >= 0 -> {
                        val buffer = codec.getOutputBuffer(index)
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                        if (info.size > 0) {
                            check(muxerStarted && buffer != null)
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            writer.writeSampleData(track, buffer, info)
                        }
                        val done = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        codec.releaseOutputBuffer(index, false)
                        if (done) return
                    }
                }
            }
        }
        fun inputIndex(): Int {
            var idle = 0
            while (true) {
                job.ensureActive()
                val index = codec.dequeueInputBuffer(10_000)
                if (index >= 0) return index
                drain(false)
                check(++idle < 1000) { "Video encoder timed out." }
            }
        }
        val pixels = IntArray(VIDEO_WIDTH * VIDEO_HEIGHT)
        val converter = VideoYuvConverter()
        val totalFrames = pages.sumOf { it.seconds * VIDEO_FPS }
        var frame = 0
        pages.forEachIndexed { index, page ->
            val count = page.seconds * VIDEO_FPS
            repeat(count) { local ->
                job.ensureActive()
                val bitmap = renderer.frame(page, local.toFloat() / count, index, pages.size)
                bitmap.getPixels(pixels, 0, VIDEO_WIDTH, 0, 0, VIDEO_WIDTH, VIDEO_HEIGHT)
                val input = inputIndex()
                val image = checkNotNull(codec.getInputImage(input)) { "Video encoder has no YUV input." }
                converter.write(pixels, image)
                codec.queueInputBuffer(input, 0, VIDEO_WIDTH * VIDEO_HEIGHT * 3 / 2,
                    frame * 1_000_000L / VIDEO_FPS, 0)
                drain(false)
                frame++
                if (frame % VIDEO_FPS == 0) onProgress(frame.toFloat() / totalFrames)
            }
        }
        codec.queueInputBuffer(inputIndex(), 0, 0, frame * 1_000_000L / VIDEO_FPS, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        drain(true)
        onProgress(1f)
    } finally {
        if (codecStarted) runCatching { codec.stop() }
        codec.release()
        if (muxerStarted) runCatching { muxer?.stop() }
        muxer?.release()
    }
}

// Respect the encoder's plane strides, including interleaved chroma layouts.
private class VideoYuvConverter {
    private val y0 = ByteArray(VIDEO_WIDTH)
    private val y1 = ByteArray(VIDEO_WIDTH)
    private val u = ByteArray(VIDEO_WIDTH / 2)
    private val v = ByteArray(VIDEO_WIDTH / 2)
    private fun luma(c: Int): Byte {
        val r = c shr 16 and 255
        val g = c shr 8 and 255
        val b = c and 255
        return (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).toByte()
    }

    fun write(pixels: IntArray, image: android.media.Image) {
        val planes = image.planes
        val buffers = planes.map { it.buffer }
        val bases = buffers.map { it.position() }
        fun row(plane: Int, y: Int, values: ByteArray) {
            val layout = planes[plane]
            val buffer = buffers[plane]
            val start = bases[plane] + y * layout.rowStride
            if (layout.pixelStride == 1) {
                buffer.position(start)
                buffer.put(values)
            } else {
                for (x in values.indices) buffer.put(start + x * layout.pixelStride, values[x])
            }
        }
        for (y in 0 until VIDEO_HEIGHT step 2) {
            val top = y * VIDEO_WIDTH
            val bottom = top + VIDEO_WIDTH
            for (x in 0 until VIDEO_WIDTH step 2) {
                val a = pixels[top + x]
                val b = pixels[top + x + 1]
                val c = pixels[bottom + x]
                val d = pixels[bottom + x + 1]
                y0[x] = luma(a)
                y0[x + 1] = luma(b)
                y1[x] = luma(c)
                y1[x + 1] = luma(d)
                val red = ((a shr 16 and 255) + (b shr 16 and 255) + (c shr 16 and 255) + (d shr 16 and 255)) shr 2
                val green = ((a shr 8 and 255) + (b shr 8 and 255) + (c shr 8 and 255) + (d shr 8 and 255)) shr 2
                val blue = ((a and 255) + (b and 255) + (c and 255) + (d and 255)) shr 2
                u[x / 2] = (((-38 * red - 74 * green + 112 * blue + 128) shr 8) + 128).toByte()
                v[x / 2] = (((112 * red - 94 * green - 18 * blue + 128) shr 8) + 128).toByte()
            }
            row(0, y, y0)
            row(0, y + 1, y1)
            row(1, y / 2, u)
            row(2, y / 2, v)
        }
    }
}

internal fun shareWrappedVideo(context: Context, file: File) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "video/mp4"
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newUri(context.contentResolver, "HikeJournal Field Notes video", uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, "Share Field Notes video"))
}
