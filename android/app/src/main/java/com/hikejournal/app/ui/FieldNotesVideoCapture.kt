package com.hikejournal.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.PixelCopy
import android.view.Window
import android.view.View
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

internal data class FieldNotesFrame(val page: Int, val progress: Float)

internal fun buildFieldNotesVideoStory(story: WrappedStory, options: WrappedVideoOptions): WrappedStory {
    fun photo(photo: com.hikejournal.app.data.YearbookPhoto?) =
        photo?.let { if (options.routesAndPlaces) it else it.copy(caption = "", locationName = "") }
    val pages = story.pages.filter { options.routesAndPlaces || it.chapter !is Chapter.Place }.map { page ->
        val chapter = if (options.routesAndPlaces) page.chapter else when (val original = page.chapter) {
            is Chapter.Distance -> original.copy(routes = emptyList())
            is Chapter.Trail -> original.copy(
                outing = original.outing.copy(title = "A route to remember", locationName = ""), route = null,
            )
            is Chapter.Guide -> original.copy(discovery = photo(original.discovery))
            is Chapter.SpeciesGroup -> original.copy(group = original.group.copy(photo = photo(original.group.photo)))
            else -> original
        }
        page.copy(chapter = chapter, frames = if (options.photos) page.frames.mapNotNull(::photo) else emptyList())
    }
    return story.copy(
        edition = story.edition.copy(coverNote = if (options.note) story.edition.coverNote else ""),
        pages = pages,
    )
}

internal fun videoDurationMillis(page: WrappedPage): Int = when (page.chapter) {
    Chapter.Cover -> 3_000
    Chapter.Photos -> maxOf(4_000, page.frames.size * 1_500)
    else -> 4_200
}

internal fun videoFrameProgress(page: WrappedPage, elapsedMillis: Float): Float {
    val duration = videoDurationMillis(page).toFloat()
    val elapsed = elapsedMillis.coerceIn(0f, duration)
    if (page.chapter == Chapter.Photos && page.frames.isNotEmpty()) {
        val videoSlot = duration / page.frames.size
        val sceneSlot = page.durationMillis.toFloat() / page.frames.size
        val slot = (elapsed / videoSlot).toInt().coerceAtMost(page.frames.lastIndex)
        val within = elapsed - slot * videoSlot
        val transition = minOf(650f, videoSlot * .6f)
        val sceneWithin = if (slot == 0) within / videoSlot * sceneSlot else if (within < transition) {
            within / transition * 650f
        } else {
            650f + (within - transition) / (videoSlot - transition) * (sceneSlot - 650f)
        }
        return ((slot * sceneSlot + sceneWithin) / page.durationMillis).coerceIn(0f, 1f)
    }
    // Keep the full entrance and route/chart drawing time. Compress the hold after it.
    val reveal = minOf(1_450f, duration)
    val sceneMillis = if (elapsed <= reveal) elapsed else {
        reveal + (elapsed - reveal) / (duration - reveal) * (page.durationMillis - reveal)
    }
    return (sceneMillis / page.durationMillis).coerceIn(0f, 1f)
}

private fun videoFrames(story: WrappedStory): List<FieldNotesFrame> = story.pages.flatMapIndexed { index, page ->
    val count = (videoDurationMillis(page) * VIDEO_FPS + 999) / 1000
    List(count) { frame -> FieldNotesFrame(index, videoFrameProgress(page, frame * 1000f / VIDEO_FPS)) }
}

private suspend fun prepareSceneAssets(context: Context, story: WrappedStory): WrappedSceneAssets {
    val photos = mutableMapOf<String, Bitmap>()
    val maps = mutableMapOf<String, Bitmap>()
    try {
        withContext(Dispatchers.IO) {
            for (photo in story.pages.flatMap { it.frames }.distinctBy { it.photoId }) {
                photos[photo.photoId] = loadWrappedPhoto(context, photo)
            }
        }
        for (route in story.pages.mapNotNull { (it.chapter as? Chapter.Trail)?.route }.distinctBy { it.hikeId }) {
            val map = captureSatelliteRouteMap(context, route.segments, VIDEO_WIDTH, VIDEO_HEIGHT, .30f)
                ?: error("Satellite map unavailable. Retry with a connection or turn off route shapes and places.")
            maps[route.hikeId] = map
        }
        return WrappedSceneAssets(photos, maps)
    } catch (e: Throwable) {
        photos.values.forEach(Bitmap::recycle)
        maps.values.forEach(Bitmap::recycle)
        throw e
    }
}

/**
 * Captures the player's scene from its own window. A separate progress window covers it
 * during export, so sharing does not replay the story for the user.
 */
@Composable
internal fun FieldNotesVideoCapture(
    story: WrappedStory,
    options: WrappedVideoOptions,
    onComplete: (File) -> Unit,
    onError: (String) -> Unit,
    onCancel: () -> Unit,
    framePlan: List<FieldNotesFrame>? = null,
    assetsOverride: WrappedSceneAssets? = null,
) {
    val context = LocalContext.current.applicationContext
    val exportStory = remember(story, options) { buildFieldNotesVideoStory(story, options) }
    val plan = remember(exportStory, framePlan) { framePlan ?: videoFrames(exportStory) }
    var assets by remember { mutableStateOf<WrappedSceneAssets?>(null) }
    var progress by remember { mutableFloatStateOf(0f) }
    var frameIndex by remember { mutableIntStateOf(0) }
    var currentScene by remember { mutableIntStateOf(0) }
    var finishing by remember { mutableStateOf(false) }
    var bounds by remember { mutableStateOf<Rect?>(null) }
    val drawn = remember { Channel<Int>(Channel.CONFLATED) }
    LaunchedEffect(exportStory) {
        try {
            check(plan.isNotEmpty())
            assets = assetsOverride ?: prepareSceneAssets(context, exportStory)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onError(e.message?.takeIf { it.startsWith("A story photo") || it.startsWith("Satellite map") }
                ?: "Couldn’t prepare the story. Please try again.")
        }
    }
    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val view = LocalView.current
        val window = (view.parent as? DialogWindowProvider)?.window
        DisposableEffect(window) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        }
        BoxWithConstraints(Modifier.fillMaxSize().background(WrappedPine), contentAlignment = Alignment.Center) {
                val ready = assets
                if (ready != null) {
                    val token = frameIndex
                    val frame = plan[token]
                    val width = minOf(maxWidth, maxHeight * 9f / 16f)
                    Box(
                        Modifier.width(width).aspectRatio(9f / 16f)
                            .onGloballyPositioned { coordinates ->
                                val point = coordinates.positionInWindow()
                                val rect = Rect(point.x.roundToInt(), point.y.roundToInt(),
                                    point.x.roundToInt() + coordinates.size.width,
                                    point.y.roundToInt() + coordinates.size.height)
                                if (rect.width() > 0 && rect.height() > 0) bounds = rect
                            }
                            .drawWithContent {
                                drawContent()
                                drawn.trySend(token)
                            },
                    ) {
                        WrappedScene(exportStory, exportStory.pages[frame.page], active = true,
                            progress = { frame.progress }, assets = ready)
                    }
                }
        }
        val ready = assets
        val rect = bounds
        LaunchedEffect(ready, rect, window) {
            if (ready == null || rect == null || window == null) return@LaunchedEffect
            var output: File? = null
            var completed = false
            try {
                val dir = File(context.cacheDir, "shared_hikes").apply { mkdirs() }
                dir.listFiles().orEmpty().filter {
                    it.name.startsWith("FieldNotes-") && System.currentTimeMillis() - it.lastModified() > 86_400_000L
                }.forEach(File::delete)
                val file = File.createTempFile("FieldNotes-", ".mp4", dir)
                output = file
                val buffers = List(3) { Bitmap.createBitmap(VIDEO_WIDTH, VIDEO_HEIGHT, Bitmap.Config.ARGB_8888) }
                try {
                    coroutineScope {
                        val available = Channel<Bitmap>(buffers.size)
                        val frames = Channel<Bitmap>(2)
                        buffers.forEach { available.send(it) }
                        val encoder = async(Dispatchers.IO) {
                            encodeCapturedVideo(file, frames, available, plan.size) { }
                        }
                        for (index in plan.indices) {
                            ensureActive()
                            check(window.decorView.isShown && window.decorView.windowVisibility == View.VISIBLE) {
                                "The story window is no longer visible."
                            }
                            frameIndex = index
                            withTimeout(15_000) {
                                while (drawn.receive() != index) { /* wait for this scene */ }
                            }
                            // The draw callback precedes the window's buffer submission.
                            withFrameNanos { }
                            val bitmap = available.receive()
                            var copied = false
                            repeat(4) {
                                if (!copied) {
                                    copied = copyWindowFrame(window, rect, bitmap)
                                    if (!copied) withFrameNanos { }
                                }
                            }
                            check(copied) { "The story window could not be captured." }
                            frames.send(bitmap)
                            currentScene = plan[index].page
                            if (index % VIDEO_FPS == 0) progress = index.toFloat() / plan.size
                        }
                        frames.close()
                        finishing = true
                        progress = 1f
                        encoder.await()
                        available.close()
                    }
                } finally {
                    buffers.forEach(Bitmap::recycle)
                }
                completed = true
                onComplete(file)
            } catch (e: TimeoutCancellationException) {
                onError("The story stopped rendering. Please keep the app open and try again.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("FieldNotesVideo", "Video export failed", e)
                onError("Couldn’t capture the story. Please keep the app open and try again.")
            } finally {
                if (!completed) output?.delete()
            }
        }
    }
    // PixelCopy reads the scene window only. A separate window keeps progress and controls
    // out of the MP4 while allowing the user to cancel at any time.
    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        DisposableEffect(window) {
            window?.setDimAmount(0f)
            onDispose { }
        }
        Box(Modifier.fillMaxSize().background(WrappedPine).safeDrawingPadding().padding(32.dp),
            contentAlignment = Alignment.Center) {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("Creating your Field Notes video", color = Color.White)
                Text(when {
                    assets == null -> "Preparing photos and maps…"
                    finishing -> "Finishing your video…"
                    else -> "Rendering scene ${currentScene + 1} of ${exportStory.pages.size}"
                }, color = Color.White.copy(alpha = .8f))
                if (assets == null) LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = WrappedLime)
                else LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth(), color = WrappedLime)
                Text("You can share it as soon as it’s ready. Keep HikeJournal open.", color = Color.White.copy(alpha = .7f))
                TextButton(onClick = onCancel) { Text("Cancel", color = WrappedLime) }
            }
        }
    }
}

private suspend fun copyWindowFrame(window: Window, rect: Rect, bitmap: Bitmap): Boolean =
    suspendCoroutine { continuation ->
        // PixelCopy cannot be cancelled. Wait for its callback before reusing the bitmap.
        try {
            // Window PixelCopy may offset its source Rect for surface insets.
            // Give each request its own copy so those offsets cannot accumulate.
            PixelCopy.request(window, Rect(rect), bitmap, { result ->
                if (result != PixelCopy.SUCCESS) Log.w("FieldNotesVideo", "PixelCopy result $result, rect=$rect, window=${window.decorView.width}x${window.decorView.height}")
                continuation.resume(result == PixelCopy.SUCCESS)
            }, Handler(Looper.getMainLooper()))
        } catch (e: IllegalArgumentException) {
            Log.w("FieldNotesVideo", "PixelCopy request rejected", e)
            continuation.resume(false)
        }
    }
