package com.hikejournal.app.ui

import android.animation.ValueAnimator
import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.activity.compose.LocalActivity
import androidx.core.view.WindowCompat
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import coil.imageLoader
import coil.request.ImageRequest
import coil.size.Scale
import com.hikejournal.app.ui.theme.BrandFamily
import kotlinx.coroutines.launch

@Composable
internal fun WrappedPlayer(
    story: WrappedStory,
    obscured: Boolean,
    onBack: () -> Unit,
    onPeriod: () -> Unit,
    onMenu: () -> Unit,
    onShare: () -> Unit,
    onSharePage: (Int, Float) -> Unit,
) {
    val pager = rememberPagerState { story.pages.size }
    val scope = rememberCoroutineScope()
    val page = pager.settledPage.coerceIn(story.pages.indices)
    val last = page == story.pages.lastIndex
    val current = story.pages[page]
    val context = LocalContext.current
    val window = LocalActivity.current?.window
    val view = LocalView.current
    DisposableEffect(window, view) {
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        val wasLight = controller?.isAppearanceLightStatusBars
        controller?.isAppearanceLightStatusBars = false
        onDispose { if (wasLight != null) controller.isAppearanceLightStatusBars = wasLight }
    }
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    var paused by rememberSaveable {
        val accessibility = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        mutableStateOf(accessibility.isTouchExplorationEnabled || !ValueAnimator.areAnimatorsEnabled())
    }
    var pressed by remember { mutableStateOf(false) }
    val progress = rememberSaveable(page) { mutableFloatStateOf(0f) }
    val playing = !paused && !obscured && !pressed && !last && !pager.isScrollInProgress &&
        lifecycle == Lifecycle.State.RESUMED

    fun moveTo(index: Int) {
        scope.launch {
            pager.animateScrollToPage(index.coerceIn(story.pages.indices), animationSpec = tween(410))
        }
    }
    // Warm only the next chapter. In particular a reel can change frames
    // faster than a full-resolution field photograph arrives over cellular.
    LaunchedEffect(story.pages, page, lifecycle) {
        if (lifecycle != Lifecycle.State.RESUMED) return@LaunchedEffect
        val next = story.pages.getOrNull(page + 1) ?: return@LaunchedEffect
        if ((next.chapter as? Chapter.Trail)?.route != null) return@LaunchedEffect
        for (photo in next.frames) {
            context.imageLoader.execute(ImageRequest.Builder(context).data(photo.url)
                .size(1440).scale(Scale.FILL).build())
        }
    }
    LaunchedEffect(page, playing, current.durationMillis) {
        if (!playing) return@LaunchedEffect
        val duration = (current.durationMillis * (1 - progress.floatValue)).toInt()
        animate(progress.floatValue, 1f, animationSpec = tween(duration, easing = LinearEasing)) { value, _ ->
            progress.floatValue = value
        }
        moveTo(page + 1)
    }

    Box(Modifier.fillMaxSize().background(WrappedPine)) {
        HorizontalPager(
            state = pager,
            modifier = Modifier.fillMaxSize().pointerInput(page) {
                detectTapGestures(
                    onPress = {
                        pressed = true
                        try { tryAwaitRelease() } finally { pressed = false }
                    },
                    onLongPress = {},
                    onTap = {
                        if (it.x < size.width * .33f) moveTo(page - 1)
                        else if (!last) moveTo(page + 1)
                    },
                )
            },
        ) { index ->
            WrappedScene(story, story.pages[index], active = index == page, progress = {
                if (index == page) progress.floatValue else if (index < page) 1f else 0f
            })
        }

        Column(Modifier.fillMaxWidth().safeDrawingPadding().padding(horizontal = 10.dp, vertical = 8.dp)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                repeat(story.pages.size) { index ->
                    Spacer(Modifier.weight(1f).height(3.dp).drawBehind {
                        val fraction = when {
                            index < page || last -> 1f
                            index > page -> 0f
                            else -> progress.floatValue
                        }
                        drawRect(Color.White.copy(alpha = .34f))
                        drawRect(WrappedLime, size = Size(size.width * fraction, size.height))
                    })
                }
            }
            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onBack) { Icon(Icons.Rounded.Close, "Back to Journal", tint = Color.White) }
                Box(Modifier.weight(1f)) {
                    TextButton(onPeriod, contentPadding = PaddingValues(horizontal = 4.dp)) {
                        Text(periodName(story.edition.periodType, story.edition.periodStart),
                            Modifier.weight(1f, fill = false), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Icon(Icons.Rounded.ExpandMore, "Choose period", tint = Color.White)
                    }
                }
                if (!last) {
                    IconButton({ paused = !paused }) {
                        if (paused) Icon(Icons.Rounded.PlayArrow, "Resume story", tint = Color.White)
                        else Icon(Icons.Rounded.Pause, "Pause story", tint = Color.White)
                    }
                }
                IconButton({ onSharePage(page, if (last) 1f else progress.floatValue) }) {
                    Icon(Icons.Rounded.IosShare, "Share this page", tint = Color.White)
                }
                IconButton(onMenu) { Icon(Icons.Rounded.MoreHoriz, "Recap options", tint = Color.White) }
            }
        }
        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().safeDrawingPadding()
                .padding(horizontal = 22.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (last) {
                IconButton({ moveTo(page - 1) }) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Previous chapter", tint = Color.White)
                }
                IconButton({ scope.launch { pager.scrollToPage(0); paused = false } }) {
                    Icon(Icons.Rounded.Replay, "Replay story", tint = Color.White)
                }
                Spacer(Modifier.weight(1f))
                Button(onShare, colors = ButtonDefaults.buttonColors(containerColor = WrappedLime, contentColor = WrappedPine)) {
                    Icon(Icons.Rounded.IosShare, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Share video")
                }
            } else {
                if (page == 0) {
                    Text("Tap to skip · Hold to pause", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium,
                        color = Color.White, maxLines = 2)
                } else {
                    BrandMark(Modifier.size(30.dp, 36.dp))
                    Text("HikeJournal", Modifier.weight(1f).padding(start = 6.dp),
                        style = MaterialTheme.typography.labelLarge, color = Color.White,
                        fontFamily = BrandFamily, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    IconButton({ moveTo(page - 1) }) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Previous chapter", tint = Color.White)
                    }
                }
                IconButton({ moveTo(page + 1) }, Modifier.background(Color.White.copy(alpha = .15f), CircleShape)) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowForward, "Next chapter", tint = Color.White)
                }
            }
        }
    }
}
