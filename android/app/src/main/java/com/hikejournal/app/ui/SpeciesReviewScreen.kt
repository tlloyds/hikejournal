@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.hikejournal.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.hikejournal.app.data.ReviewCandidate
import com.hikejournal.app.data.ReviewItem
import com.hikejournal.app.data.ReviewBatchStatus
import com.hikejournal.app.data.RegionalSpeciesSuggestion
import com.hikejournal.app.data.ReviewPhotoGroup
import com.hikejournal.app.data.buildReviewPhotoGroups
import com.hikejournal.app.data.reviewConfidenceLabel
import com.hikejournal.app.data.splitReviewPhotoGroups
import com.hikejournal.app.data.SecondLookSnapshot
import com.hikejournal.app.data.SecondLookCandidate
import com.hikejournal.app.data.ResearchQuestion
import com.hikejournal.app.ui.theme.Ink
import com.hikejournal.app.ui.theme.InkMuted
import com.hikejournal.app.ui.theme.Line
import com.hikejournal.app.ui.theme.Moss
import com.hikejournal.app.ui.theme.Paper
import com.hikejournal.app.ui.theme.Parchment
import com.hikejournal.app.ui.theme.Trail
import com.hikejournal.app.ui.theme.TrailBadge
import java.util.Locale

@Composable
fun SpeciesReviewScreen(
    queue: List<ReviewItem>,
    loading: Boolean,
    decidingId: String?,
    identifyingId: String?,
    batchIdentifying: Boolean,
    batchProgress: ReviewBatchStatus?,
    inatConnected: Boolean,
    offline: Boolean,
    onRefresh: () -> Unit,
    onDecision: (ReviewItem, String, ReviewCandidate?) -> Unit,
    onRemoveFromReview: (ReviewItem) -> Unit,
    onRequestRecommendation: (ReviewItem) -> Unit,
    onConnectInat: () -> Unit,
    onSubmitBatch: (List<List<String>>) -> Unit,
    onBatchFinished: () -> Unit,
    onNavigateBack: () -> Unit,
    pendingReviewDecisionCount: Int = 0,
    reviewDecisionAttentionCount: Int = 0,
    onRetryReviewDecisionSync: () -> Unit = {},
    secondLookSnapshot: SecondLookSnapshot = SecondLookSnapshot(),
    secondLookLoading: Boolean = false,
    pendingSecondLookOperationCount: Int = 0,
    onOpenSecondLook: () -> Unit = {},
    onRefreshSecondLook: () -> Unit = {},
    onSecondLookDecision: (SecondLookCandidate, String, String) -> Unit = { _, _, _ -> },
    onResearchQuestionAction: (ResearchQuestion, String, String?) -> Unit = { _, _, _ -> },
    onCreateResearchQuestion: (ReviewItem, String) -> Unit = { _, _ -> },
) {
    var index by remember { mutableIntStateOf(0) }
    var horizontalDragDistance by remember { mutableFloatStateOf(0f) }
    var batchMode by remember { mutableStateOf(false) }
    var showingSecondLook by remember { mutableStateOf(false) }
    var secondLookQuestion by remember { mutableStateOf("What detail would settle this identification?") }
    val queueSignature = remember(queue) { queue.joinToString(",") { it.id } }
    val waitingItems = queue.filter { it.candidates.isEmpty() }
    val unsyncedWaitingItems = waitingItems.filterNot { reviewPhotoIsSynced(it) }
    val batchResumable = shouldResumeReviewBatch(batchIdentifying, batchProgress?.state)
    LaunchedEffect(queueSignature) {
        if (queue.isEmpty()) index = 0 else index = index.coerceIn(0, queue.lastIndex)
    }
    LaunchedEffect(batchProgress?.jobId, batchProgress?.state, batchIdentifying) {
        if (batchResumable) {
            batchMode = true
        }
        if (shouldAutoCloseReviewBatch(batchIdentifying, batchProgress?.state)) {
            onBatchFinished()
            batchMode = false
        }
    }
    val item = queue.getOrNull(index)
    val pendingCount = queue.count { it.state == "pending" }
    val waitingCount = queue.count { it.candidates.isEmpty() }

    BackHandler {
        if (showingSecondLook) {
            showingSecondLook = false
        } else when (reviewBackAction(batchMode, batchIdentifying, index)) {
            ReviewBackAction.Wait -> Unit
            ReviewBackAction.CloseBatch -> {
                if (batchProgress?.state == "failed") onBatchFinished()
                batchMode = false
            }
            ReviewBackAction.PreviousPhoto -> index -= 1
            ReviewBackAction.LeaveReview -> onNavigateBack()
        }
    }

    Column(Modifier.fillMaxSize().background(Parchment)) {
        val syncSuffix = when {
            unsyncedWaitingItems.any { it.photo.syncState == "needs_attention" } -> " · ${unsyncedWaitingItems.size} need sync"
            unsyncedWaitingItems.isNotEmpty() -> " · syncing ${unsyncedWaitingItems.size}"
            else -> ""
        }
        val decisionSyncSuffix = when {
            reviewDecisionAttentionCount > 0 -> " · $reviewDecisionAttentionCount decisions need attention"
            pendingReviewDecisionCount > 0 && offline -> " · $pendingReviewDecisionCount decisions saved on this device"
            pendingReviewDecisionCount > 0 -> " · syncing $pendingReviewDecisionCount decisions"
            else -> ""
        }
        BrandScreenHeader(
            title = "Species Review",
            detail = "$pendingCount to decide · $waitingCount need ID$syncSuffix$decisionSyncSuffix",
            actions = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (reviewDecisionAttentionCount > 0) {
                        TextButton(
                            onClick = onRetryReviewDecisionSync,
                            enabled = decidingId == null,
                        ) { Text("Retry sync", color = Paper) }
                    }
                    TextButton(onClick = {
                        showingSecondLook = true
                        onOpenSecondLook()
                    }) { Text("Second Look", color = Paper) }
                    IconButton(onClick = onRefresh, enabled = !loading && decidingId == null) {
                        if (loading) CircularProgressIndicator(Modifier.size(20.dp), color = Paper, strokeWidth = 2.dp)
                        else Icon(Icons.Rounded.Refresh, "Refresh review queue", tint = Paper)
                    }
                }
            },
        )
        if (offline) {
            Text(
                "OFFLINE COPY · DECISIONS SAVE ON THIS DEVICE AND SYNC WHEN CONNECTED",
                style = MaterialTheme.typography.labelMedium,
                color = Paper,
                modifier = Modifier.fillMaxWidth().background(TrailBadge).padding(horizontal = 20.dp, vertical = 8.dp),
            )
        }

        if (showingSecondLook) {
            SecondLookQueueScreen(
                snapshot = secondLookSnapshot,
                loading = secondLookLoading,
                pendingCount = pendingSecondLookOperationCount,
                reviewItems = queue,
                question = secondLookQuestion,
                onQuestionChange = { secondLookQuestion = it },
                onBack = { showingSecondLook = false },
                onRefresh = onRefreshSecondLook,
                onDecision = onSecondLookDecision,
                onQuestionAction = onResearchQuestionAction,
                onCreateQuestion = onCreateResearchQuestion,
            )
        } else when {
            batchMode -> SpeciesBatchIdentificationContent(
                queue = waitingItems,
                submitting = batchIdentifying,
                refreshing = loading,
                progress = batchProgress,
                connected = inatConnected,
                offline = offline,
                onBack = {
                    if (!batchIdentifying) {
                        if (batchProgress?.state == "failed") onBatchFinished()
                        batchMode = false
                    }
                },
                onSubmit = onSubmitBatch,
                onConnectInat = onConnectInat,
            )
            loading && queue.isEmpty() -> ReviewLoading()
            item == null -> ReviewEmpty(
                offline = offline,
                inatConnected = inatConnected,
                onRefresh = onRefresh,
                onConnectInat = onConnectInat,
            )
            else -> Box(
                Modifier.fillMaxSize().pointerInput(queueSignature, index) {
                    detectHorizontalDragGestures(
                        onHorizontalDrag = { _, dragAmount -> horizontalDragDistance += dragAmount },
                        onDragEnd = {
                            when {
                                horizontalDragDistance > 72f && index > 0 -> index -= 1
                                horizontalDragDistance < -72f && index < queue.lastIndex -> index += 1
                            }
                            horizontalDragDistance = 0f
                        },
                        onDragCancel = { horizontalDragDistance = 0f },
                    )
                },
            ) {
                AnimatedContent(
                    targetState = item.id,
                    transitionSpec = {
                        (fadeIn() + slideInHorizontally { it / 8 }) togetherWith
                            (fadeOut() + slideOutHorizontally { -it / 8 })
                    },
                    label = "review-photo",
                ) { targetId ->
                    val targetItem = queue.firstOrNull { it.id == targetId } ?: item
                    val targetPosition = queue.indexOfFirst { it.id == targetId }
                        .takeIf { it >= 0 }
                        ?.plus(1)
                        ?: index + 1
                    ReviewItemContent(
                        item = targetItem,
                        position = targetPosition,
                        total = queue.size,
                        hasNext = targetPosition < queue.size,
                        deciding = decidingId == targetItem.id,
                        identifying = identifyingId == targetItem.id,
                        showBatchId = waitingItems.size > 1,
                        batchIdEnabled = unsyncedWaitingItems.isEmpty() && !loading && !offline &&
                            decidingId == null && identifyingId == null,
                        onBatchId = { if (inatConnected) batchMode = true else onConnectInat() },
                        inatConnected = inatConnected,
                        offline = offline,
                        enabled = reviewPhotoIsSynced(targetItem) && decidingId == null && identifyingId == null,
                        onNext = { if (index < queue.lastIndex) index += 1 },
                        onDecision = onDecision,
                        onRemoveFromReview = onRemoveFromReview,
                        onRequestRecommendation = onRequestRecommendation,
                        onConnectInat = onConnectInat,
                    )
                }
            }
        }
    }
}

@Composable
private fun SpeciesBatchIdentificationContent(
    queue: List<ReviewItem>,
    submitting: Boolean,
    refreshing: Boolean,
    progress: ReviewBatchStatus?,
    connected: Boolean,
    offline: Boolean,
    onBack: () -> Unit,
    onSubmit: (List<List<String>>) -> Unit,
    onConnectInat: () -> Unit,
) {
    var selectedIds by remember(queue) { mutableStateOf(queue.map { it.id }.toSet()) }
    var separatePhotoIds by remember(queue) { mutableStateOf(emptySet<String>()) }
    val listState = rememberLazyListState()
    val selectedItems = queue.filter { it.id in selectedIds }
    val proposedGroups = buildReviewPhotoGroups(selectedItems)
    val displayGroups = proposedGroups.sortedBy { it.items.size == 1 }
    val plannedGroups = splitReviewPhotoGroups(proposedGroups, separatePhotoIds)
    val groupedCount = plannedGroups.count { it.items.size > 1 }
    val individualCount = plannedGroups.count { it.items.size == 1 }

    LaunchedEffect(submitting) {
        if (submitting) listState.animateScrollToItem(0)
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().padding(bottom = 92.dp),
    ) {
        item {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 20.dp)) {
                TextButton(
                    onClick = onBack,
                    enabled = !submitting && !refreshing,
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = Moss,
                        disabledContentColor = InkMuted,
                    ),
                    contentPadding = ButtonDefaults.TextButtonContentPadding,
                ) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Back")
                }
                Text("Plan batch IDs", style = MaterialTheme.typography.headlineMedium, color = Ink)
                Text(
                    "Select waiting photos and HikeJournal will propose groups from the same outing within 2 minutes and 12 meters. Split any photo that deserves its own request.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = InkMuted,
                    modifier = Modifier.padding(top = 5.dp),
                )
                Row(
                    Modifier.fillMaxWidth().padding(top = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = { selectedIds = queue.map { it.id }.toSet() },
                        enabled = !submitting && !refreshing,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = Moss,
                            disabledContentColor = InkMuted,
                        ),
                    ) { Text("Select waiting") }
                    OutlinedButton(
                        onClick = {
                            selectedIds = emptySet()
                            separatePhotoIds = emptySet()
                        },
                        enabled = !submitting && !refreshing && selectedIds.isNotEmpty(),
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = Trail,
                            disabledContentColor = InkMuted,
                        ),
                    ) { Text("Clear") }
                }
                Text(
                    "${selectedItems.size} selected · ${plannedGroups.size} ID request${if (plannedGroups.size == 1) "" else "s"} · $groupedCount grouped · $individualCount individual",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (selectedItems.isEmpty()) InkMuted else Moss,
                    modifier = Modifier.padding(top = 15.dp),
                )
                progress?.let { batch ->
                    val total = batch.totalPhotos.coerceAtLeast(1)
                    val current = when {
                        batch.state == "completed" -> total
                        batch.currentPhotoNumber > 0 -> batch.currentPhotoNumber.coerceIn(1, total)
                        else -> 0
                    }
                    val statusLabel = when (batch.state) {
                        "queued" -> "Preparing ID requests…"
                        "running" -> "Submitting photo $current of ${batch.totalPhotos}…"
                        "completed" -> "Submitted ${batch.processedCount} of ${batch.totalPhotos} photos"
                        "failed" -> "Stopped after ${batch.processedCount} of ${batch.totalPhotos} photos"
                        else -> "Updating submission status…"
                    }
                    Text(
                        statusLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (batch.state == "failed") Trail else Moss,
                        modifier = Modifier.padding(top = 14.dp),
                    )
                    LinearProgressIndicator(
                        progress = { current.toFloat() / total.toFloat() },
                        modifier = Modifier.fillMaxWidth().padding(top = 7.dp),
                        color = if (batch.state == "failed") Trail else Moss,
                    )
                    if (batch.currentGroup > 0 && batch.totalGroups > 0 && batch.state == "running") {
                        Text(
                            "Request ${batch.currentGroup} of ${batch.totalGroups}",
                            style = MaterialTheme.typography.bodySmall,
                            color = InkMuted,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            }
        }
        if (displayGroups.isEmpty()) {
            item {
                Text(
                    "Choose at least one photo to build the request plan.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = InkMuted,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 18.dp),
                )
            }
        } else {
            items(displayGroups, key = { group -> group.photoIds.joinToString("|") }) { group ->
                BatchGroupSection(
                    group = group,
                    selectedIds = selectedIds,
                    separatePhotoIds = separatePhotoIds,
                    enabled = !submitting && !refreshing,
                    onSelectedChange = { photoId, selected ->
                        selectedIds = if (selected) selectedIds + photoId else selectedIds - photoId
                        separatePhotoIds = separatePhotoIds - photoId
                    },
                    onSeparateChange = { photoId, separate ->
                        separatePhotoIds = if (separate) separatePhotoIds + photoId else separatePhotoIds - photoId
                    },
                )
            }
        }
        item {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 18.dp)) {
                Text(
                    "Two-photo groups use the stronger top suggestion for both photos. Larger groups need a shared top-choice consensus; otherwise the request saves individual suggestions.",
                    style = MaterialTheme.typography.bodySmall,
                    color = InkMuted,
                )
                Button(
                    onClick = {
                        if (connected) onSubmit(plannedGroups.map { it.photoIds }) else onConnectInat()
                    },
                    enabled = plannedGroups.isNotEmpty() && !submitting && !refreshing && !offline,
                    modifier = Modifier.fillMaxWidth().padding(top = 14.dp).height(52.dp),
                ) {
                    if (submitting || refreshing) CircularProgressIndicator(Modifier.size(19.dp), color = Paper, strokeWidth = 2.dp)
                    else Icon(Icons.Rounded.Refresh, null)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        when {
                            submitting -> "Submitting ID requests…"
                            refreshing -> "Refreshing remaining photos…"
                            !connected -> "Connect iNaturalist"
                            else -> "Submit ${plannedGroups.size} ID request${if (plannedGroups.size == 1) "" else "s"}"
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun BatchGroupSection(
    group: ReviewPhotoGroup,
    selectedIds: Set<String>,
    separatePhotoIds: Set<String>,
    enabled: Boolean,
    onSelectedChange: (String, Boolean) -> Unit,
    onSeparateChange: (String, Boolean) -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            Text(
                if (group.items.size > 1) "Proposed group · ${group.items.size} photos" else "Individual",
                style = MaterialTheme.typography.titleMedium,
                color = Ink,
                modifier = Modifier.weight(1f),
            )
            if (group.items.size > 1) {
                Text(
                    "${formatGroupMetric(group.timeSpanMinutes, "min")} · ${formatGroupMetric(group.maxDistanceMeters, "m")}",
                    style = MaterialTheme.typography.labelMedium,
                    color = InkMuted,
                )
            }
        }
        group.items.forEach { item ->
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(
                    checked = item.id in selectedIds && item.id !in separatePhotoIds,
                    onCheckedChange = { checked -> onSelectedChange(item.id, checked) },
                    enabled = enabled,
                )
                AsyncImage(
                    model = item.photo.url,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(58.dp).clip(RoundedCornerShape(4.dp)),
                )
                Column(Modifier.weight(1f).padding(start = 10.dp)) {
                    Text(
                        item.hikeTitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        item.photo.takenAt ?: item.hikeDate.ifBlank { "Time unavailable" },
                        style = MaterialTheme.typography.bodySmall,
                        color = InkMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (group.items.size > 1 && item.id in selectedIds) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Checkbox(
                            checked = item.id in separatePhotoIds,
                            onCheckedChange = { separate -> onSeparateChange(item.id, separate) },
                            enabled = enabled,
                        )
                        Text("Split", style = MaterialTheme.typography.labelSmall, color = InkMuted)
                    }
                }
            }
        }
    }
}

private fun formatGroupMetric(value: Double, suffix: String): String =
    if (suffix == "min") "${String.format(Locale.US, "%.1f", value)} $suffix"
    else "${String.format(Locale.US, "%.0f", value)} $suffix"

internal fun shouldShowInatConnectionAction(inatConnected: Boolean): Boolean = !inatConnected

@Composable
private fun ReviewItemContent(
    item: ReviewItem,
    position: Int,
    total: Int,
    hasNext: Boolean,
    deciding: Boolean,
    identifying: Boolean,
    showBatchId: Boolean,
    batchIdEnabled: Boolean,
    onBatchId: () -> Unit,
    inatConnected: Boolean,
    offline: Boolean,
    enabled: Boolean,
    onNext: () -> Unit,
    onDecision: (ReviewItem, String, ReviewCandidate?) -> Unit,
    onRemoveFromReview: (ReviewItem) -> Unit,
    onRequestRecommendation: (ReviewItem) -> Unit,
    onConnectInat: () -> Unit,
) {
    var selectedIndex by remember(item.id) { mutableIntStateOf(0) }
    var selectedRegionalTaxonId by remember(item.id) { mutableStateOf<Long?>(null) }
    val selectedBaseCandidate = item.candidates.getOrNull(selectedIndex)
    val selectedRegionalSuggestion = selectedBaseCandidate?.regionalSuggestions
        ?.firstOrNull { it.taxonId == selectedRegionalTaxonId }
    val selected = if (selectedBaseCandidate != null && selectedRegionalSuggestion != null) {
        selectedBaseCandidate.copy(
            taxonId = selectedRegionalSuggestion.taxonId,
            commonName = selectedRegionalSuggestion.commonName,
            scientificName = selectedRegionalSuggestion.scientificName,
            confidence = null,
            regionalSuggestions = emptyList(),
        )
    } else {
        selectedBaseCandidate
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(
            bottom = 72.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
        ),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 20.dp),
    ) {
        item {
            Box(Modifier.fillMaxWidth().height(390.dp).background(Moss)) {
                AsyncImage(
                    model = item.photo.url,
                    contentDescription = "Photo awaiting species review",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
                Box(
                    Modifier.fillMaxWidth().height(130.dp).align(Alignment.BottomCenter).background(
                        Brush.verticalGradient(listOf(Color.Transparent, Color(0xD8324223))),
                    ),
                )
                Column(Modifier.align(Alignment.BottomStart).padding(20.dp)) {
                    Text("$position OF $total", style = MaterialTheme.typography.labelMedium, color = Paper)
                    Text(item.hikeTitle, style = MaterialTheme.typography.headlineMedium, color = Paper, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val place = item.locationName.ifBlank { item.hikeDate }
                    if (place.isNotBlank()) Text(place, style = MaterialTheme.typography.bodyMedium, color = Color(0xFFE6EDD9), maxLines = 1)
                }
            }
        }

        item {
            Column(Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 20.dp, vertical = 22.dp)) {
                if (item.candidates.isEmpty()) {
                    val photoSynced = reviewPhotoIsSynced(item)
                    Text(
                        when (item.photo.syncState) {
                            "needs_attention" -> "Photo needs sync attention"
                            else -> if (photoSynced) "Not sure what you saw?" else "Waiting for photo sync"
                        },
                        style = MaterialTheme.typography.titleLarge.copy(fontSize = 24.sp, lineHeight = 29.sp, fontWeight = FontWeight.Bold),
                        color = Ink,
                    )
                    Text(
                        when (item.photo.syncState) {
                            "needs_attention" -> "Resolve the sync notice, then HikeJournal will include this photo in Batch ID."
                            else -> if (photoSynced) {
                                "Let us help you identify the plants, animals and insects you encounter. We’ll use your photo and location to suggest a possible match."
                            } else {
                                "This selected photo is in the review queue and will become available for identification as soon as its upload finishes."
                            }
                        },
                        style = MaterialTheme.typography.bodyLarge,
                        color = InkMuted,
                        modifier = Modifier.padding(top = 7.dp),
                    )
                    Button(
                        onClick = { if (inatConnected) onRequestRecommendation(item) else onConnectInat() },
                        enabled = !offline && !identifying &&
                            (!inatConnected || (enabled && photoSynced)),
                        modifier = Modifier.fillMaxWidth().padding(top = 20.dp).height(52.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = com.hikejournal.app.ui.theme.Fern, contentColor = Moss),
                    ) {
                        if (identifying) CircularProgressIndicator(Modifier.size(19.dp), color = Paper, strokeWidth = 2.dp)
                        Text(
                            when {
                                identifying -> "Asking iNaturalist…"
                                !inatConnected -> "Connect iNaturalist"
                                !photoSynced -> "Upload before ID"
                                else -> "Identify this sighting"
                            },
                        )
                    }
                    if (showBatchId) {
                        OutlinedButton(
                            onClick = onBatchId,
                            enabled = batchIdEnabled,
                            modifier = Modifier.fillMaxWidth().padding(top = 10.dp).height(52.dp),
                        ) { Text("Batch ID") }
                    }
                    OutlinedButton(
                        onClick = { onRemoveFromReview(item) },
                        enabled = !identifying && !deciding,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = InkMuted),
                        modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                    ) {
                        if (deciding) CircularProgressIndicator(Modifier.size(18.dp), color = Trail, strokeWidth = 2.dp)
                        else Icon(Icons.Rounded.Close, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Remove from review")
                    }
                    TextButton(
                        onClick = onNext,
                        enabled = hasNext && !identifying,
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    ) { Text("Skip for now", color = InkMuted) }
                    if (shouldShowInatConnectionAction(inatConnected)) {
                        TextButton(onClick = onConnectInat, enabled = !identifying, modifier = Modifier.fillMaxWidth().padding(top = 5.dp)) {
                            Text("Connect iNaturalist")
                        }
                    }
                } else {
                    Text("Choose the best match", style = MaterialTheme.typography.headlineMedium, color = Ink)
                    Text("The first option is the current suggestion.", style = MaterialTheme.typography.bodyMedium, color = InkMuted)
                    Spacer(Modifier.height(13.dp))
                    item.candidates.forEachIndexed { candidateIndex, candidate ->
                        CandidateRow(
                            candidate = candidate,
                            selected = selectedIndex == candidateIndex,
                            onClick = {
                                selectedIndex = candidateIndex
                                selectedRegionalTaxonId = null
                            },
                        )
                    }
                    selectedBaseCandidate?.regionalSuggestions?.takeIf { it.isNotEmpty() }?.let { suggestions ->
                        Spacer(Modifier.height(18.dp))
                        Text("Regional possibilities", style = MaterialTheme.typography.titleMedium, color = Ink)
                        Text(
                            "Nearby iNaturalist observations · geographic evidence only, separate from photo confidence.",
                            style = MaterialTheme.typography.bodySmall,
                            color = InkMuted,
                            modifier = Modifier.padding(top = 4.dp, bottom = 7.dp),
                        )
                        suggestions.forEach { suggestion ->
                            RegionalSuggestionButton(
                                suggestion = suggestion,
                                selected = selectedRegionalSuggestion?.taxonId == suggestion.taxonId,
                                onClick = { selectedRegionalTaxonId = suggestion.taxonId },
                            )
                        }
                    }

                    Button(
                        onClick = { onDecision(item, "confirm", selected) },
                        enabled = enabled && selected != null,
                        modifier = Modifier.fillMaxWidth().padding(top = 18.dp).height(52.dp),
                    ) {
                        if (deciding) CircularProgressIndicator(Modifier.size(19.dp), color = Paper, strokeWidth = 2.dp)
                        else Icon(Icons.Rounded.Check, null)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            when {
                                selectedRegionalSuggestion != null -> "Confirm regional ID"
                                selectedIndex == 0 -> "Confirm ID"
                                else -> "Use this ID"
                            },
                        )
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(onClick = onNext, enabled = hasNext && deciding.not(), modifier = Modifier.weight(1f)) {
                            Icon(Icons.Rounded.SkipNext, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("Skip")
                        }
                        OutlinedButton(
                            onClick = { onDecision(item, "reject", null) },
                            enabled = enabled,
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Trail),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Rounded.Close, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("Reject")
                        }
                    }
                    Text(
                        "Reject removes this suggestion but keeps the photo queued for a better ID.",
                        style = MaterialTheme.typography.bodySmall,
                        color = InkMuted,
                        modifier = Modifier.padding(top = 9.dp),
                    )
                    OutlinedButton(
                        onClick = { onRemoveFromReview(item) },
                        enabled = enabled,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Trail),
                        modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                    ) {
                        if (deciding) CircularProgressIndicator(Modifier.size(18.dp), color = Trail, strokeWidth = 2.dp)
                        else Icon(Icons.Rounded.Close, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Remove from review")
                    }
                }
            }
        }
        item { IdentificationSafetyFooter() }
    }
}

@Composable
private fun RegionalSuggestionButton(
    suggestion: RegionalSpeciesSuggestion,
    selected: Boolean,
    onClick: () -> Unit,
) {
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = if (selected) com.hikejournal.app.ui.theme.Fern else Color.Transparent,
            contentColor = Ink,
        ),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Text(suggestion.commonName, style = MaterialTheme.typography.titleSmall, color = Ink)
            Text(
                "${suggestion.scientificName} · ${suggestion.rank} · " +
                    "${suggestion.observationCount} nearby record${if (suggestion.observationCount == 1) "" else "s"}" +
                    if (suggestion.radiusKm > 0) " within ${suggestion.radiusKm} km" else "",
                style = MaterialTheme.typography.bodySmall,
                color = InkMuted,
            )
        }
    }
}

internal enum class ReviewBackAction { Wait, CloseBatch, PreviousPhoto, LeaveReview }

internal fun reviewBackAction(
    batchMode: Boolean,
    batchIdentifying: Boolean,
    index: Int,
): ReviewBackAction = when {
    batchMode && batchIdentifying -> ReviewBackAction.Wait
    batchMode -> ReviewBackAction.CloseBatch
    index > 0 -> ReviewBackAction.PreviousPhoto
    else -> ReviewBackAction.LeaveReview
}

internal fun shouldAutoCloseReviewBatch(batchIdentifying: Boolean, state: String?): Boolean =
    !batchIdentifying && state == "completed"

internal fun shouldResumeReviewBatch(batchIdentifying: Boolean, state: String?): Boolean =
    batchIdentifying || state in setOf("queued", "running", "failed")

internal fun reviewPhotoIsSynced(item: ReviewItem): Boolean =
    item.photo.syncState == "synced" && !item.photo.url.startsWith("file:")

@Composable
private fun CandidateRow(
    candidate: ReviewCandidate,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Column(Modifier.weight(1f).padding(start = 7.dp)) {
            Text(candidate.commonName, style = MaterialTheme.typography.titleMedium, color = Ink)
            if (candidate.scientificName.isNotBlank()) {
                Text(candidate.scientificName, style = MaterialTheme.typography.bodyMedium, color = InkMuted, fontStyle = FontStyle.Italic)
            }
            reviewConfidenceLabel(candidate.confidence)?.let { confidence ->
                Text(confidence, style = MaterialTheme.typography.bodySmall, color = InkMuted)
            }
            Text(
                candidate.ecology.displayLabel,
                style = MaterialTheme.typography.bodySmall,
                color = when (candidate.ecology.label) {
                    "invasive" -> Color(0xFF9A4B32)
                    "non_native" -> Color(0xFF8A6A2F)
                    "native" -> Moss
                    else -> InkMuted
                },
            )
        }
    }
}

@Composable
private fun ReviewLoading() {
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        CircularProgressIndicator(color = Moss, strokeWidth = 2.dp)
        Text("Gathering field decisions…", style = MaterialTheme.typography.bodyMedium, color = InkMuted, modifier = Modifier.padding(top = 12.dp))
    }
}

@Composable
private fun ReviewEmpty(
    offline: Boolean,
    inatConnected: Boolean,
    onRefresh: () -> Unit,
    onConnectInat: () -> Unit,
) {
    Column(
        Modifier.fillMaxSize().padding(horizontal = 34.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.size(82.dp).clip(CircleShape).background(Color(0xFFDCE5D7)), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Check, null, tint = Moss, modifier = Modifier.size(42.dp))
        }
        Text("Review queue clear", style = MaterialTheme.typography.headlineMedium, color = Ink, modifier = Modifier.padding(top = 18.dp))
        Text("New photos marked for species review will gather here.", style = MaterialTheme.typography.bodyLarge, color = InkMuted, modifier = Modifier.padding(top = 6.dp))
        if (shouldShowInatConnectionAction(inatConnected)) {
            Button(
                onClick = onConnectInat,
                enabled = !offline,
                modifier = Modifier.fillMaxWidth().padding(top = 22.dp).height(52.dp),
            ) {
                Text("Connect iNaturalist")
            }
        }
        OutlinedButton(
            onClick = onRefresh,
            modifier = Modifier.padding(top = if (inatConnected) 22.dp else 10.dp),
        ) { Text("Check again") }
    }
}

@Composable
private fun SecondLookQueueScreen(
    snapshot: SecondLookSnapshot,
    loading: Boolean,
    pendingCount: Int,
    reviewItems: List<ReviewItem>,
    question: String,
    onQuestionChange: (String) -> Unit,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onDecision: (SecondLookCandidate, String, String) -> Unit,
    onQuestionAction: (ResearchQuestion, String, String?) -> Unit,
    onCreateQuestion: (ReviewItem, String) -> Unit,
) {
    LazyColumn(
        Modifier.fillMaxSize().background(Parchment),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 36.dp),
    ) {
        item {
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
                Column(Modifier.weight(1f)) {
                    Text("SECOND LOOK", style = MaterialTheme.typography.labelMedium, color = Moss)
                    Text("Related photos", style = MaterialTheme.typography.headlineSmall, color = Ink)
                }
                IconButton(onClick = onRefresh, enabled = !loading) {
                    if (loading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Rounded.Refresh, "Refresh Second Look")
                }
            }
        }
        if (pendingCount > 0) {
            item {
                Text("$pendingCount decision${if (pendingCount == 1) "" else "s"} saved on this device. They will retry when connected.",
                    style = MaterialTheme.typography.bodyMedium, color = InkMuted, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
            }
        }
        item {
            Text("A changed identification can surface photos that shared its former exact taxon. Each observation stays independent until you choose an action.",
                style = MaterialTheme.typography.bodyMedium, color = InkMuted, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
        }
        if (snapshot.candidates.isEmpty()) {
            item {
                Text("No related photos are waiting.", style = MaterialTheme.typography.titleMedium, color = Ink, modifier = Modifier.padding(20.dp))
            }
        }
        items(snapshot.candidates, key = { it.id }) { candidate ->
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("You changed ${candidate.formerName.ifBlank { "an identification" }}. This photo shared the same exact taxon.",
                    style = MaterialTheme.typography.titleMedium, color = Ink)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecondLookPhotoThumb(candidate.changed.photo?.url.orEmpty(), "Corrected reference photo", Modifier.weight(1f))
                    SecondLookPhotoThumb(candidate.related.photo?.url.orEmpty(), "Related journal photo", Modifier.weight(1f))
                }
                Text("Current ID: ${candidate.related.commonName} · ${candidate.related.rank.ifBlank { "rank unknown" }}",
                    style = MaterialTheme.typography.bodySmall, color = InkMuted)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = { onDecision(candidate, "keep", "") }) { Text("Keep") }
                    TextButton(onClick = { onDecision(candidate, "revisit", question) }) { Text("Revisit") }
                    TextButton(onClick = { onDecision(candidate, "leave_unresolved", question) }) { Text("Leave unresolved") }
                    TextButton(onClick = { onDecision(candidate, "dismiss", "") }) { Text("Dismiss") }
                }
                OutlinedTextField(
                    value = question,
                    onValueChange = onQuestionChange,
                    label = { Text("What detail would help?") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
                )
            }
            HorizontalDivider(color = Line)
        }
        if (snapshot.questions.isNotEmpty()) {
            item {
                Text("OPEN QUESTIONS · ${snapshot.questions.size}", style = MaterialTheme.typography.labelMedium, color = Moss,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp))
            }
        }
        items(snapshot.questions, key = { it.id }) { item ->
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(item.question, style = MaterialTheme.typography.titleMedium, color = Ink)
                if (item.anchorPhoto != null) SecondLookPhotoThumb(item.anchorPhoto.url, "Question reference photo", Modifier.fillMaxWidth().height(170.dp))
                if (item.evidence.isNotBlank()) Text(item.evidence, style = MaterialTheme.typography.bodySmall, color = InkMuted)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (item.status == "snoozed") TextButton(onClick = { onQuestionAction(item, "reopen", null) }) { Text("Reopen") }
                    else TextButton(onClick = { onQuestionAction(item, "snooze", null) }) { Text("Snooze") }
                    val linkedPhoto = reviewItems.firstOrNull()?.photo
                    if (linkedPhoto != null) TextButton(onClick = { onQuestionAction(item, "link_photo", linkedPhoto.id) }) { Text("Link review photo") }
                    TextButton(onClick = { onQuestionAction(item, "resolve", null) }) { Text("Resolve") }
                    TextButton(onClick = { onQuestionAction(item, "dismiss", null) }) { Text("Dismiss") }
                }
            }
            HorizontalDivider(color = Line)
        }
        if (reviewItems.isNotEmpty()) {
            item {
                Text("UNRESOLVED FROM SPECIES REVIEW", style = MaterialTheme.typography.labelMedium, color = Moss,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp))
            }
            items(reviewItems.take(8), key = { "unresolved-${it.id}" }) { item ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    SecondLookPhotoThumb(item.photo.url, "Review photo", Modifier.size(68.dp))
                    Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                        Text(item.hikeTitle.ifBlank { "Everyday sightings" }, style = MaterialTheme.typography.titleSmall, color = Ink)
                        Text(item.photo.caption.ifBlank { "No caption" }, style = MaterialTheme.typography.bodySmall, color = InkMuted, maxLines = 2)
                    }
                    TextButton(onClick = { onCreateQuestion(item, question) }) { Text("Ask") }
                }
            }
        }
    }
}

@Composable
private fun SecondLookPhotoThumb(url: String, label: String, modifier: Modifier = Modifier) {
    AsyncImage(
        model = url,
        contentDescription = label,
        modifier = modifier.heightIn(min = 68.dp).clip(RoundedCornerShape(12.dp)).background(Line),
        contentScale = ContentScale.Crop,
    )
}
