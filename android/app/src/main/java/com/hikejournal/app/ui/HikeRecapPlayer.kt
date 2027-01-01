package com.hikejournal.app.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.util.Log
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.hikejournal.app.data.Hike
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class PreparedRecap(val story: HikeRecap, val assets: HikeRecapAssets)

@Composable
internal fun HikeRecapDialog(hike: Hike, onDismiss: () -> Unit) {
    val context = LocalContext.current.applicationContext
    var prepared by remember(hike) { mutableStateOf<PreparedRecap?>(null) }
    var failed by remember(hike) { mutableStateOf(false) }
    LaunchedEffect(hike, failed) {
        if (failed) return@LaunchedEffect
        try {
            val story = withContext(Dispatchers.Default) { buildHikeRecap(hike) }
            prepared = PreparedRecap(story, prepareHikeRecap(context, story))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("HikeRecap", "Could not prepare the recap", e)
            failed = true
        }
    }
    val bounds = shareDialogBounds()
    Dialog(onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        DisposableEffect(window) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        }
        Box(bounds.background(WrappedPine), contentAlignment = Alignment.Center) {
            val ready = prepared
            if (ready == null) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    if (failed) {
                        Text("Couldn’t load this hike.", color = Color.White)
                        Button({ failed = false }) { Text("Try again") }
                    } else {
                        CircularProgressIndicator(color = WrappedLime)
                        Text("Preparing your Hike Recap…", color = Color.White)
                    }
                    TextButton(onDismiss) { Text("Cancel", color = WrappedLime) }
                }
            } else {
                key(ready.story) {
                    RecapPlayer(ready.story, ready.assets, bounds, onDismiss) {
                        prepared = ready.copy(assets = it)
                    }
                }
            }
        }
    }
}

@Composable
private fun RecapPlayer(
    story: HikeRecap,
    assets: HikeRecapAssets,
    bounds: Modifier,
    onDismiss: () -> Unit,
    updateAssets: (HikeRecapAssets) -> Unit,
) {
    val context = LocalContext.current
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    var settings by remember { mutableStateOf(RecapOptions(story.photos, true, story.weather != null)) }
    var options by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<RecapOptions?>(null) }
    var exporting by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    val recap = remember(settings, assets) {
        val requested = settings.photos
        val loaded = requested.ids.filter { it in assets.photos }
        story.copy(
            photos = if (loaded.size == requested.ids.size) requested else requested.choose(loaded),
            showMapAndTitle = settings.showMap,
            weather = story.weather.takeIf { settings.showWeather },
        )
    }
    val renderer = remember(recap, assets) { HikeRecapRenderer(context, recap, assets) }
    val duration = recap.durationMillis
    var position by remember(recap) { mutableIntStateOf(0) }
    var paused by remember {
        val accessibility = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        mutableStateOf(accessibility.isTouchExplorationEnabled || !ValueAnimator.areAnimatorsEnabled())
    }
    val playing = !paused && !options && pending == null && !exporting && lifecycle == Lifecycle.State.RESUMED
    LaunchedEffect(recap, playing) {
        if (!playing) return@LaunchedEffect
        val from = position
        val start = withFrameNanos { it }
        while (position < duration) {
            withFrameNanos { time ->
                position = (from + (time - start) / 1_000_000L).coerceAtMost(duration.toLong()).toInt()
            }
        }
        paused = true
    }

    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onDismiss) { Icon(Icons.Rounded.Close, "Close Hike Recap", tint = Color.White) }
            Text("Hike Recap", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, color = Color.White)
            TextButton({ options = true }) {
                Icon(Icons.Rounded.Tune, null, tint = WrappedLime)
                Spacer(Modifier.width(6.dp))
                Text("Options", color = WrappedLime)
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            val width = minOf(maxWidth, maxHeight * 9f / 16f)
            Canvas(Modifier.width(width).aspectRatio(9f / 16f).semantics {
                contentDescription = recap.describeFrame(position)
            }) {
                val canvas = drawContext.canvas.nativeCanvas
                canvas.save()
                canvas.scale(size.width / VIDEO_WIDTH, size.height / VIDEO_HEIGHT)
                renderer.draw(canvas, position)
                canvas.restore()
            }
        }
        if (recap.sightings.size != settings.photos.ids.size) {
            Text("Some photos couldn’t load. Open Options to retry or choose others.",
                style = MaterialTheme.typography.bodySmall, color = WrappedLime,
                modifier = Modifier.padding(horizontal = 20.dp))
        }
        Slider(position.toFloat(), { paused = true; position = it.toInt() },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).semantics { contentDescription = "Seek recap" },
            valueRange = 0f..duration.toFloat(),
            colors = SliderDefaults.colors(thumbColor = WrappedLime, activeTrackColor = WrappedLime,
                inactiveTrackColor = Color.White.copy(alpha = .28f)))
        Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 18.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            IconButton({
                if (position == duration) position = 0
                paused = !paused
            }) {
                when {
                    position == duration -> Icon(Icons.Rounded.Replay, "Replay recap", tint = Color.White)
                    paused -> Icon(Icons.Rounded.PlayArrow, "Play recap", tint = Color.White)
                    else -> Icon(Icons.Rounded.Pause, "Pause recap", tint = Color.White)
                }
            }
            fun clock(ms: Int) = String.format(Locale.US, "%d:%02d", ms / 60000, ms / 1000 % 60)
            Text("${clock(position)} / ${clock(duration)}", Modifier.weight(1f), color = Color.White,
                style = MaterialTheme.typography.labelLarge)
            Button({ paused = true; exporting = true },
                colors = ButtonDefaults.buttonColors(containerColor = WrappedLime, contentColor = WrappedPine)) {
                Icon(Icons.Rounded.IosShare, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Share video")
            }
        }
    }
    if (options) {
        RecapOptionsDialog(story, settings, assets, bounds, onCancel = { options = false }) { changes ->
            options = false
            if (changes != settings || recap.sightings.size != settings.photos.ids.size) pending = changes
        }
    }
    pending?.let { changes ->
        LaunchedEffect(changes) {
            val loaded = loadRecapPhotos(context, changes.photos.selected, assets.photos)
            updateAssets(assets.copy(photos = loaded))
            settings = changes
            pending = null
        }
        AlertDialog(onDismissRequest = { pending = null },
            text = { Text("Preparing photos…") },
            confirmButton = { TextButton({ pending = null }) { Text("Cancel") } })
    }
    if (exporting) {
        var progress by remember { mutableFloatStateOf(0f) }
        LaunchedEffect(recap) {
            var file: File? = null
            var shared = false
            try {
                file = newRecapFile(context, "mp4")
                exportHikeRecap(context, recap, assets, file) { progress = it }
                shareWrappedVideo(context, file)
                shared = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("HikeRecap", "Video export failed", e)
                error = true
            } finally {
                if (!shared) file?.delete()
            }
            exporting = false
        }
        AlertDialog(onDismissRequest = { exporting = false }, title = { Text("Creating your video") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                    Text("Keep HikeJournal open. Android sharing will open when your video is ready.")
                }
            }, confirmButton = { TextButton({ exporting = false }) { Text("Cancel") } })
    }
    if (error) {
        AlertDialog(onDismissRequest = { error = false }, title = { Text("Couldn’t share this video") },
            text = { Text("Check your free space and try again.") },
            confirmButton = { TextButton({ error = false; exporting = true }) { Text("Retry") } },
            dismissButton = { TextButton({ error = false }) { Text("Cancel") } })
    }
}

internal suspend fun exportHikeRecap(
    context: Context, recap: HikeRecap, assets: HikeRecapAssets, file: File, progress: (Float) -> Unit,
) = withContext(Dispatchers.Default) {
    val renderer = HikeRecapRenderer(context, recap, assets)
    renderVideoFrames(file, recap.durationMillis * VIDEO_FPS / 1000, progress) { index, bitmap ->
        renderer.draw(Canvas(bitmap), index * 1000 / VIDEO_FPS)
    }
}
