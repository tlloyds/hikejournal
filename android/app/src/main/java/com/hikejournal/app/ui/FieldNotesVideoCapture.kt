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

private fun videoFrames(story: WrappedStory): List<FieldNotesFrame> = story.pages.flatMapIndexed { index, page ->
    val count = (page.durationMillis * VIDEO_FPS + 999) / 1000
    List(count) { frame -> FieldNotesFrame(index, frame.toFloat() / count) }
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
 * Captures the very same scene used by the player. The viewport is visible while exporting
 * so Android can copy its rendered window surface. Controls are outside the captured rect.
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
        Column(Modifier.fillMaxSize().background(WrappedPine), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Creating Field Notes video", Modifier.weight(1f), color = Color.White)
                TextButton(onClick = onCancel) { Text("Cancel", color = WrappedLime) }
            }
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth(), color = WrappedLime)
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                val ready = assets
                if (ready == null) {
                    Text("Preparing photos and maps…", color = Color.White)
                } else {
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
            Spacer(Modifier.navigationBarsPadding())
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
                            if (index % VIDEO_FPS == 0) progress = index.toFloat() / plan.size
                        }
                        frames.close()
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
