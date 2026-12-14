package com.hikejournal.app.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.hikejournal.app.data.YearbookRecord
import com.hikejournal.app.data.YearbookSnapshot
import com.hikejournal.app.ui.theme.Ink
import com.hikejournal.app.ui.theme.InkMuted
import com.hikejournal.app.ui.theme.Line
import com.hikejournal.app.ui.theme.Lichen
import com.hikejournal.app.ui.theme.Fern
import com.hikejournal.app.ui.theme.Moss
import com.hikejournal.app.ui.theme.Paper
import com.hikejournal.app.ui.theme.Parchment
import com.hikejournal.app.ui.theme.Trail
import com.hikejournal.app.ui.theme.TrailText
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.launch

@Composable
internal fun YearbookScreen(
    periodType: String,
    periodStart: String,
    snapshot: YearbookSnapshot?,
    loading: Boolean,
    onBack: () -> Unit,
    onPeriodChange: (String, String) -> Unit,
    onSaveEdits: (YearbookSnapshot, String?, List<String>, String) -> Unit,
) {
    val context = LocalContext.current
    var showPicker by rememberSaveable { mutableStateOf(false) }
    var showEditor by rememberSaveable { mutableStateOf(false) }
    var showDetails by rememberSaveable { mutableStateOf(false) }
    var selectedCover by rememberSaveable(periodType, periodStart) { mutableStateOf<String?>(null) }
    var hiddenIds by rememberSaveable(periodType, periodStart) { mutableStateOf(emptyList<String>()) }
    var note by rememberSaveable(periodType, periodStart) { mutableStateOf("") }
    var coverChoice by rememberSaveable(periodType, periodStart) { mutableStateOf<String?>(null) }
    val current = snapshot?.takeIf { it.periodType == periodType && it.periodStart == periodStart }

    LaunchedEffect(current?.periodStart, current?.coverPhotoId, current?.hiddenPhotoIds, current?.coverNote) {
        current?.let {
            selectedCover = it.coverPhotoId
            coverChoice = it.coverPhotoId
            hiddenIds = it.hiddenPhotoIds
            note = it.coverNote
        }
    }

    Column(Modifier.fillMaxSize().background(Parchment)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back to Journal") }
            Text("JOURNAL YEARBOOK", style = MaterialTheme.typography.labelLarge, color = Moss, modifier = Modifier.weight(1f))
            TextButton(onClick = {
                val normalized = runCatching { LocalDate.parse(periodStart) }.getOrElse { LocalDate.now().withDayOfMonth(1).minusMonths(1) }
                val nextType = if (periodType == "month") "year" else "month"
                onPeriodChange(nextType, if (nextType == "year") "${normalized.year}-01-01" else "${normalized.year}-${normalized.monthValue.toString().padStart(2, '0')}-01")
            }) { Text(if (periodType == "month") "Year" else "Month", color = Ink) }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { shiftPeriod(periodType, periodStart, -1, onPeriodChange) }) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Previous period")
            }
            TextButton(onClick = { showPicker = true }) {
                Icon(Icons.Rounded.CalendarMonth, null, tint = Moss, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(current?.label ?: periodStart, style = MaterialTheme.typography.titleMedium, color = Ink)
            }
            IconButton(onClick = { shiftPeriod(periodType, periodStart, 1, onPeriodChange) }) {
                Icon(Icons.AutoMirrored.Rounded.ArrowForward, "Next period")
            }
        }
        if (loading && current == null) {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(color = Moss)
                Text("Gathering your field year…", color = InkMuted, modifier = Modifier.padding(top = 12.dp))
            }
        } else if (current == null) {
            Text("This edition is unavailable offline. Reconnect to open it.", color = InkMuted, modifier = Modifier.padding(24.dp))
        } else {
            val beats = buildList {
                add("cover")
                add("numbers")
                if (current.summary.places.isNotEmpty()) add("place")
                if (current.firstRecords.isNotEmpty() || current.firstAtPlace.isNotEmpty() || current.firstThisYear.isNotEmpty() || current.rediscoveries.isNotEmpty() || current.seasonSpecies.isNotEmpty()) add("fieldGuide")
                if (periodType == "year" && current.monthlySequence.size > 1) add("rhythm")
                if (current.openQuestions.isNotEmpty() || current.milestones.isNotEmpty()) add("nextTime")
            }
            val pagerState = androidx.compose.foundation.pager.rememberPagerState(pageCount = { beats.size })
            val coroutineScope = androidx.compose.runtime.rememberCoroutineScope()
            LaunchedEffect(current.periodStart, current.periodType) { pagerState.scrollToPage(0) }

            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    beats.forEachIndexed { index, _ ->
                        val progress by androidx.compose.animation.core.animateFloatAsState(
                            targetValue = if (index <= pagerState.currentPage) 1f else 0f,
                            label = "yearbook story progress",
                        )
                        Box(
                            Modifier.weight(1f).height(4.dp).clip(RoundedCornerShape(8.dp)).background(Line)
                                .clickable { coroutineScope.launch { pagerState.animateScrollToPage(index) } },
                        ) {
                            Box(Modifier.fillMaxHeight().fillMaxWidth(progress).background(Moss))
                        }
                    }
                }
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp),
                    pageSpacing = 12.dp,
                ) { page ->
                    YearbookStoryPage(
                        beat = beats[page], snapshot = current,
                        selectedCover = selectedCover,
                    )
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilledTonalButton(onClick = { showDetails = true }, modifier = Modifier.weight(1f)) {
                        Text("Field log", maxLines = 1)
                    }
                    IconButton(onClick = { coverChoice = selectedCover ?: current.coverPhotoId; showEditor = true }) {
                        Icon(Icons.Rounded.Tune, "Edit yearbook", tint = Moss)
                    }
                    IconButton(onClick = { shareYearbookSummary(context, current) }) {
                        Icon(Icons.Rounded.IosShare, "Share summary", tint = Moss)
                    }
                    IconButton(onClick = { shareYearbookPDF(context, current) }) {
                        Icon(Icons.Rounded.PictureAsPdf, "Create PDF", tint = Moss)
                    }
                }
            }

            if (showDetails) {
                YearbookDetailsSheet(
                    snapshot = current,
                    hiddenIds = hiddenIds,
                    selectedCover = selectedCover,
                    onDismiss = { showDetails = false },
                    onSelectCover = { photoId ->
                        selectedCover = photoId
                        coverChoice = photoId
                        onSaveEdits(current, photoId, hiddenIds, note)
                    },
                    onTogglePhoto = { photoId ->
                        val nextHidden = if (photoId in hiddenIds) hiddenIds - photoId else hiddenIds + photoId
                        val nextCover = if (photoId in nextHidden && selectedCover == photoId) {
                            (current.photos + current.hiddenPhotos).firstOrNull { it.photoId !in nextHidden }?.photoId
                        } else selectedCover
                        hiddenIds = nextHidden
                        selectedCover = nextCover
                        coverChoice = nextCover
                        onSaveEdits(current, nextCover, nextHidden, note)
                    },
                )
            }
        }
    }

    if (showPicker) {
        val value = runCatching { LocalDate.parse(periodStart) }.getOrElse { LocalDate.now() }
        AlertDialog(
            onDismissRequest = { showPicker = false },
            title = { Text(if (periodType == "month") "Choose a month" else "Choose a year") },
            text = {
                LazyColumn(Modifier.height(300.dp)) {
                    if (periodType == "month") {
                        items((1..12).toList()) { month ->
                            TextButton(onClick = {
                                onPeriodChange("month", "${value.year}-${month.toString().padStart(2, '0')}-01")
                                showPicker = false
                            }) { Text(YearMonth.of(value.year, month).format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.US))) }
                        }
                    } else {
                        items((LocalDate.now().year downTo 2000).toList()) { year ->
                            TextButton(onClick = { onPeriodChange("year", "$year-01-01"); showPicker = false }) { Text(year.toString()) }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { showPicker = false }) { Text("Close") } },
        )
    }
    if (showEditor && current != null) {
        AlertDialog(
            onDismissRequest = { showEditor = false },
            title = { Text("Edit this edition") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    Text("Cover photo", style = MaterialTheme.typography.labelLarge, color = Moss)
                    (current.photos + current.hiddenPhotos).distinctBy { it.photoId }.filterNot { it.photoId in hiddenIds }.forEach { photo ->
                        TextButton(onClick = { coverChoice = photo.photoId }) {
                            Text(if (coverChoice == photo.photoId) "✓  ${photo.commonName.ifBlank { photo.date }}" else photo.commonName.ifBlank { photo.date })
                        }
                    }
                    OutlinedTextField(value = note, onValueChange = { note = it.take(500) }, label = { Text("Short note") }, supportingText = { Text("Up to 500 characters") })
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    onSaveEdits(current, coverChoice, hiddenIds, note)
                    showEditor = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showEditor = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun YearbookStoryPage(beat: String, snapshot: YearbookSnapshot, selectedCover: String?) {
    val shape = RoundedCornerShape(24.dp)
    when (beat) {
        "cover" -> {
            val cover = snapshot.photos.firstOrNull { it.photoId == selectedCover } ?: snapshot.photos.firstOrNull()
            Box(Modifier.fillMaxSize().clip(shape).background(Moss)) {
                if (cover?.url?.isNotBlank() == true) {
                    AsyncImage(cover.url, cover.caption.ifBlank { "Yearbook cover photograph" }, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                }
                Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Transparent, Color(0x660B160F), Color(0xE60B160F)))))
                Column(Modifier.align(Alignment.BottomStart).padding(26.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("HIKEJOURNAL  ·  FIELD YEARBOOK", style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = .86f))
                    Text("${if (snapshot.periodType == "month") monthName(snapshot.periodStart) else snapshot.periodStart.take(4)} in the field", style = MaterialTheme.typography.displaySmall, color = Color.White)
                    if (snapshot.coverNote.isNotBlank()) Text(snapshot.coverNote, style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = .88f), maxLines = 3, overflow = TextOverflow.Ellipsis)
                    if (!snapshot.isComplete) Text("STILL IN PROGRESS", style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = .8f))
                }
            }
        }
        "numbers" -> {
            val outsideTime = snapshot.summary.activeSeconds.takeIf { it > 0 }?.let(::formatYearbookDuration)
            Column(
                Modifier.fillMaxSize().clip(shape).background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(Paper, Lichen))).padding(28.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("YOUR TRAIL, BY THE NUMBERS", style = MaterialTheme.typography.labelMedium, color = TrailText)
                Column {
                    Text(String.format(Locale.US, "%.1f", snapshot.summary.miles), style = MaterialTheme.typography.displayLarge, color = Ink, maxLines = 1)
                    Text("MILES WANDERED", style = MaterialTheme.typography.labelMedium, color = Moss)
                    HorizontalDivider(Modifier.padding(vertical = 22.dp), color = Line)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        YearbookBigNumber(snapshot.summary.outingCount.toString(), "OUTINGS")
                        YearbookBigNumber(snapshot.summary.placeCount.toString(), "PLACES")
                        YearbookBigNumber(snapshot.summary.speciesCount.toString(), "SPECIES")
                    }
                }
                Text(
                    outsideTime?.let { "${snapshot.summary.photoCount} field photos · $it on the trail." }
                        ?: "${snapshot.summary.photoCount} field photos came along for the walk.",
                    style = MaterialTheme.typography.bodyLarge, color = InkMuted,
                )
            }
        }
        "place" -> {
            val top = snapshot.summary.places.firstOrNull()
            val visits = top?.second ?: 0
            Box(Modifier.fillMaxSize().clip(shape).background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(Moss, Fern)))) {
                Box(Modifier.align(Alignment.TopEnd).padding(top = 18.dp, end = 20.dp).size(220.dp).clip(androidx.compose.foundation.shape.CircleShape).background(Color.White.copy(alpha = .045f)))
                Column(Modifier.fillMaxSize().padding(28.dp), verticalArrangement = Arrangement.SpaceBetween) {
                    Text("YOUR MOST VISITED PLACE", style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = .82f))
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(top?.first ?: "Out on the trail", style = MaterialTheme.typography.displayMedium, color = Color.White, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        Text("$visits ${if (visits == 1) "visit" else "visits"} · ${snapshot.summary.placeCount} places explored", style = MaterialTheme.typography.bodyLarge, color = Color.White.copy(alpha = .9f))
                        Text("Some trails become part of the story.", style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium), color = Color.White.copy(alpha = .78f))
                    }
                }
            }
        }
        "fieldGuide" -> {
            val record = snapshot.firstRecords.firstOrNull() ?: snapshot.rediscoveries.firstOrNull() ?: snapshot.firstAtPlace.firstOrNull() ?: snapshot.firstThisYear.firstOrNull()
            val photoId = record?.photoId ?: snapshot.seasonSpecies.firstOrNull()?.let { it.photoId }
            val photo = (snapshot.photos + snapshot.hiddenPhotos).firstOrNull { it.photoId == photoId } ?: snapshot.photos.firstOrNull()
            val headline = record?.let { it.commonName.ifBlank { it.title } }
                ?: snapshot.seasonSpecies.firstOrNull()?.let { it.commonName.ifBlank { it.title } }
                ?: "The season"
            Box(Modifier.fillMaxSize().clip(shape).background(Moss)) {
                if (photo?.url?.isNotBlank() == true) AsyncImage(photo.url, photo.caption.ifBlank { "Field guide photograph" }, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Transparent, Color(0xD90B160F)))))
                Column(Modifier.fillMaxSize().padding(26.dp), verticalArrangement = Arrangement.SpaceBetween) {
                    Text(if (record == null) "IN STEP WITH THE SEASON" else "A NEW PAGE IN YOUR FIELD GUIDE", style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = .86f))
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(headline, style = MaterialTheme.typography.displaySmall, color = Color.White, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        record?.scientificName?.takeIf(String::isNotBlank)?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = .82f)) }
                        val count = snapshot.firstRecords.size + snapshot.firstAtPlace.size + snapshot.firstThisYear.size + snapshot.rediscoveries.size + snapshot.seasonSpecies.size
                        Text("$count notable field guide ${if (count == 1) "moment" else "moments"} this edition", style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = .8f))
                    }
                }
            }
        }
        "rhythm" -> {
            val months = snapshot.monthlySequence.sortedBy { it.month }
            val peak = months.maxByOrNull { it.miles }
            val maxMiles = (months.maxOfOrNull { it.miles } ?: 0.0).coerceAtLeast(1.0)
            Column(Modifier.fillMaxSize().clip(shape).background(Brush.verticalGradient(listOf(Paper, Parchment))).padding(26.dp), verticalArrangement = Arrangement.SpaceBetween) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("THE YEAR HAD A RHYTHM", style = MaterialTheme.typography.labelMedium, color = TrailText)
                    Text("Every month left a trace.", style = MaterialTheme.typography.headlineMedium, color = Ink)
                }
                Row(Modifier.fillMaxWidth().height(210.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
                    months.forEach { month ->
                        val targetHeight = (month.miles / maxMiles * 145.0 + 8.0).dp
                        val barHeight by androidx.compose.animation.core.animateDpAsState(targetValue = targetHeight, label = "monthly trail bar")
                        Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
                            Box(Modifier.fillMaxWidth().height(barHeight).clip(RoundedCornerShape(topStart = 5.dp, topEnd = 5.dp)).background(if (month.month == peak?.month) Trail else Fern))
                            Text(YearMonth.of(month.year, month.month).format(DateTimeFormatter.ofPattern("MMMM", Locale.US)).take(1), style = MaterialTheme.typography.labelSmall, color = InkMuted, modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    HorizontalDivider(color = Line)
                    peak?.let { Text("${YearMonth.of(it.year, it.month).format(DateTimeFormatter.ofPattern("MMMM", Locale.US))} was your biggest month: ${String.format(Locale.US, "%.1f", it.miles)} miles across ${it.outingCount} ${if (it.outingCount == 1) "outing" else "outings"}.", style = MaterialTheme.typography.bodyMedium, color = Ink) }
                }
            }
        }
        else -> {
            val question = snapshot.openQuestions.firstOrNull()
            val milestone = snapshot.milestones.firstOrNull()
            val headline = question?.let { it.commonName.ifBlank { it.title } }
                ?: milestone?.let { it.commonName.ifBlank { it.title } }
                ?: "The next trail is waiting."
            Column(Modifier.fillMaxSize().clip(shape).background(Brush.linearGradient(listOf(Lichen, Paper))).padding(28.dp), verticalArrangement = Arrangement.SpaceBetween) {
                Text(if (question == null) "A MARK WORTH KEEPING" else "TAKE THIS QUESTION WITH YOU", style = MaterialTheme.typography.labelMedium, color = TrailText)
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(if (question == null) "✳" else "?", style = MaterialTheme.typography.displayMedium, color = Fern)
                    Text(headline, style = MaterialTheme.typography.displaySmall, color = Ink)
                    Text(question?.date?.takeIf(String::isNotBlank)?.take(10) ?: if (question != null) "OPEN FIELD QUESTION" else "MILESTONE", style = MaterialTheme.typography.labelMedium, color = TrailText)
                }
                Text("Keep looking closely. There’s always another good reason to head back out.", style = MaterialTheme.typography.bodyLarge, color = InkMuted)
            }
        }
    }
}

@Composable
private fun YearbookBigNumber(value: String, label: String) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(value, style = MaterialTheme.typography.headlineLarge, color = Ink)
        Text(label, style = MaterialTheme.typography.labelSmall, color = TrailText)
    }
}

private fun formatYearbookDuration(seconds: Long): String {
    val totalMinutes = (seconds / 60).coerceAtLeast(1)
    val hours = totalMinutes / 60
    val minutes = totalMinutes % 60
    return when {
        hours == 0L -> "$minutes min"
        minutes == 0L -> "$hours hr"
        else -> "$hours hr $minutes min"
    }
}

@Composable
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
private fun YearbookDetailsSheet(
    snapshot: YearbookSnapshot,
    hiddenIds: List<String>,
    selectedCover: String?,
    onDismiss: () -> Unit,
    onSelectCover: (String) -> Unit,
    onTogglePhoto: (String) -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Parchment) {
        LazyColumn(Modifier.fillMaxWidth().fillMaxHeight(.86f), contentPadding = PaddingValues(bottom = 36.dp)) {
            item { YearbookSectionTitle("On the trail", "${snapshot.outings.size} outings") }
            items(snapshot.outings, key = { "detail:outing:${it.id}" }) { outing ->
                YearbookPlainRow(outing.title, "${outing.date.take(10)} · ${outing.locationName.ifBlank { "Recorded outing" }} · ${outing.distanceMiles} mi")
            }
            yearbookRecords("New to your guide", snapshot.firstRecords, "first")
            yearbookRecords("First at a place", snapshot.firstAtPlace, "atplace")
            yearbookRecords("First this year", snapshot.firstThisYear, "thisyear")
            yearbookRecords("Rediscovered", snapshot.rediscoveries, "rediscovery")
            if (snapshot.phenophaseCounts.isNotEmpty()) {
                item {
                    YearbookSectionTitle("The season", "Stages you explicitly tagged")
                    Text(snapshot.phenophaseCounts.toSortedMap().entries.joinToString(" · ") { "${it.key.replace('_', ' ')} ${it.value}" }, style = MaterialTheme.typography.bodyMedium, color = Ink, modifier = Modifier.padding(horizontal = 22.dp))
                }
            }
            yearbookRecords("Season species", snapshot.seasonSpecies, "season")
            yearbookRecords("Milestones", snapshot.milestones, "milestone")
            if (snapshot.openQuestions.isNotEmpty()) {
                item { YearbookSectionTitle("Next time", "Questions and evidence to bring back outside") }
                items(snapshot.openQuestions, key = { "detail:question:${it.id}" }) { row -> YearbookPlainRow(row.commonName.ifBlank { row.title }, row.date) }
            }
            if (snapshot.monthlySequence.size > 1) {
                item { YearbookSectionTitle("A year in visits", "Distinct totals by month") }
                items(snapshot.monthlySequence, key = { "detail:month:${it.year}:${it.month}" }) { month ->
                    YearbookPlainRow(YearMonth.of(month.year, month.month).format(DateTimeFormatter.ofPattern("MMMM", Locale.US)), "${month.outingCount} outings · ${month.miles} mi · ${month.speciesCount} species · ${month.photoCount} photos")
                }
            }
            val editionPhotos = (snapshot.photos + snapshot.hiddenPhotos).distinctBy { it.photoId }.sortedByDescending { it.date }
            if (editionPhotos.isNotEmpty()) {
                item { YearbookSectionTitle("Photographs", "Choose a cover or keep a photo out of this edition") }
                items(editionPhotos, key = { "detail:photo:${it.photoId}" }) { photo ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                        AsyncImage(photo.url, photo.caption.ifBlank { "Journal photograph" }, Modifier.size(66.dp).clip(RoundedCornerShape(4.dp)).background(Line), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(photo.commonName.ifBlank { photo.caption.ifBlank { "Field photograph" } }, color = Ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(photo.date.take(10), color = InkMuted, style = MaterialTheme.typography.bodySmall)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            if (photo.photoId !in hiddenIds) TextButton(onClick = { onSelectCover(photo.photoId) }) { Text(if (selectedCover == photo.photoId) "Cover ✓" else "Cover", color = Moss) }
                            TextButton(onClick = { onTogglePhoto(photo.photoId) }) { Text(if (photo.photoId in hiddenIds) "Restore" else "Hide", color = Moss) }
                        }
                    }
                }
            }
            item { Text(snapshot.guidance, style = MaterialTheme.typography.bodySmall, color = InkMuted, modifier = Modifier.padding(horizontal = 22.dp, vertical = 24.dp)) }
        }
    }
}

private fun LazyListScope.yearbookRecords(title: String, rows: List<YearbookRecord>, prefix: String) {
    if (rows.isNotEmpty()) {
        item { YearbookSectionTitle(title, "${rows.size} field ${if (rows.size == 1) "moment" else "moments"}") }
        items(rows, key = { "detail:$prefix:${it.id}" }) { YearbookRecordRow(it) }
    }
}

@Composable
private fun YearbookMetric(value: String, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.titleLarge, color = Ink)
        Text(label, style = MaterialTheme.typography.labelSmall, color = TrailText)
    }
}

@Composable
private fun YearbookSectionTitle(title: String, detail: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 22.dp)) {
        Text(title, style = MaterialTheme.typography.headlineSmall, color = Ink)
        Text(detail, style = MaterialTheme.typography.bodySmall, color = InkMuted, modifier = Modifier.padding(top = 2.dp))
    }
}

@Composable
private fun YearbookPlainRow(title: String, detail: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 10.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = Ink)
        if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodySmall, color = InkMuted, modifier = Modifier.padding(top = 2.dp))
    }
}

@Composable
private fun YearbookRecordRow(record: YearbookRecord) {
    val detail = listOf(record.date, record.placeName, record.firstType.replace('_', ' ')).filter(String::isNotBlank).joinToString(" · ")
    YearbookPlainRow(record.commonName.ifBlank { record.title }, listOf(record.scientificName, detail).filter(String::isNotBlank).joinToString(" · "))
}

private fun shiftPeriod(type: String, start: String, amount: Long, callback: (String, String) -> Unit) {
    val date = runCatching { LocalDate.parse(start) }.getOrElse { LocalDate.now().withDayOfMonth(1).minusMonths(1) }
    callback(type, if (type == "month") date.withDayOfMonth(1).plusMonths(amount).toString() else "${date.year + amount}-01-01")
}

private fun monthName(start: String): String = runCatching {
    LocalDate.parse(start).format(DateTimeFormatter.ofPattern("MMMM", Locale.US))
}.getOrDefault("This month")

private fun shareYearbookSummary(context: Context, snapshot: YearbookSnapshot) {
    val bitmap = Bitmap.createBitmap(1080, 1350, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val background = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(0f, 0f, 1080f, 1350f, intArrayOf(0xFF20372B.toInt(), 0xFF607044.toInt(), 0xFFB4A477.toInt()), null, Shader.TileMode.CLAMP)
    }
    canvas.drawRect(0f, 0f, 1080f, 1350f, background)
    val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x55F4EBD1; strokeWidth = 2f; style = Paint.Style.STROKE }
    canvas.drawCircle(940f, 190f, 250f, line)
    canvas.drawCircle(940f, 190f, 190f, line)
    val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.rgb(246, 243, 231) }
    ink.typeface = Typeface.create("serif", Typeface.BOLD)
    ink.textSize = 34f
    canvas.drawText("HIKEJOURNAL  /  FIELD YEARBOOK", 76f, 118f, ink)
    ink.typeface = Typeface.create("serif", Typeface.NORMAL)
    ink.textSize = 88f
    canvas.drawText(snapshot.label, 76f, 440f, ink)
    ink.textSize = 54f
    canvas.drawText("in the field", 76f, 515f, ink)
    val detail = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFE7E0C9.toInt()
        textSize = 36f
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }
    canvas.drawText("${snapshot.summary.outingCount} outings", 76f, 650f, detail)
    canvas.drawText("${snapshot.summary.miles} miles recorded", 76f, 710f, detail)
    canvas.drawText("${snapshot.summary.speciesCount} species photographed", 76f, 770f, detail)
    snapshot.firstRecords.firstOrNull()?.let { row ->
        detail.textSize = 30f
        canvas.drawText("First record · ${row.commonName.take(32)}", 76f, 932f, detail)
    }
    val file = File(context.cacheDir, "yearbook-card-${snapshot.periodType}-${snapshot.periodStart}.png")
    runCatching { file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    bitmap.recycle()
    if (!file.isFile) return
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "image/png"
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_TEXT, "${snapshot.label} in the field · ${snapshot.summary.outingCount} outings · ${snapshot.summary.speciesCount} species")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, "Share yearbook card"))
}

private fun shareYearbookPDF(context: Context, snapshot: YearbookSnapshot) {
    val document = PdfDocument()
    val page = document.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
    val canvas = page.canvas
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.rgb(39, 54, 43); textSize = 22f; typeface = android.graphics.Typeface.create("serif", android.graphics.Typeface.NORMAL) }
    val body = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.rgb(50, 61, 52); textSize = 12f }
    canvas.drawColor(android.graphics.Color.rgb(246, 243, 231))
    canvas.drawText("HikeJournal · ${snapshot.label}", 44f, 68f, paint)
    body.textSize = 14f
    canvas.drawText("${snapshot.summary.outingCount} outings · ${snapshot.summary.miles} miles · ${snapshot.summary.speciesCount} species", 44f, 98f, body)
    var y = 142f
    if (snapshot.coverNote.isNotBlank()) {
        body.textSize = 13f
        canvas.drawText(snapshot.coverNote.take(88), 44f, y, body)
        y += 30f
    }
    body.textSize = 15f
    canvas.drawText("First records", 44f, y, body)
    y += 22f
    body.textSize = 11f
    snapshot.firstRecords.take(16).forEach { row ->
        canvas.drawText("• ${row.commonName.take(55)} · ${row.date.take(10)}", 52f, y, body)
        y += 18f
    }
    if (snapshot.outings.isNotEmpty() && y < 760f) {
        y += 16f
        body.textSize = 15f
        canvas.drawText("Outings", 44f, y, body)
        y += 22f
        body.textSize = 11f
        snapshot.outings.take(12).forEach { row ->
            if (y < 800f) {
                canvas.drawText("• ${row.title.take(38)} · ${row.date.take(10)} · ${row.distanceMiles} mi", 52f, y, body)
                y += 18f
            }
        }
    }
    document.finishPage(page)
    val file = File(context.cacheDir, "yearbook-${snapshot.periodType}-${snapshot.periodStart}.pdf")
    runCatching { file.outputStream().use(document::writeTo) }
    document.close()
    if (!file.isFile) return
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "application/pdf"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, "Print or share yearbook PDF"))
}
