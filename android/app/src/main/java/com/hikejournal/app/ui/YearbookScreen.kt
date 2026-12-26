package com.hikejournal.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.hikejournal.app.data.Hike
import com.hikejournal.app.data.YearbookRecord
import com.hikejournal.app.data.YearbookSnapshot
import com.hikejournal.app.ui.theme.*
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.launch

@Composable
internal fun WrappedEntry(onPlay: () -> Unit) {
    PatternedForestSurface(Modifier.fillMaxWidth().clickable(onClickLabel = "Play Field Notes", onClick = onPlay)) {
        Row(
            Modifier.fillMaxWidth().background(Brush.horizontalGradient(listOf(WrappedPine, Color.Transparent)))
                .padding(horizontal = 20.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("HIKEJOURNAL", style = MaterialTheme.typography.labelSmall, color = WrappedLime)
                Text("Field Notes ${LocalDate.now().year}", style = MaterialTheme.typography.headlineMedium,
                    fontStyle = FontStyle.Italic, color = Color.White)
            }
            Icon(Icons.Rounded.PlayArrow, "Play HikeJournal Field Notes", tint = WrappedPine,
                modifier = Modifier.size(44.dp).background(WrappedLime, CircleShape).padding(8.dp))
        }
    }
}

private enum class Panel { Period, Menu, Log, Edit, Share, Video, Page }

@Composable
internal fun YearbookScreen(
    periodType: String,
    periodStart: String,
    snapshot: YearbookSnapshot?,
    hikes: List<Hike>,
    loading: Boolean,
    onBack: () -> Unit,
    onPeriodChange: (String, String) -> Unit,
    onSaveEdits: (YearbookSnapshot, String?, List<String>, String) -> Unit,
) = key(periodType, periodStart) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var panel by rememberSaveable { mutableStateOf<Panel?>(null) }
    var sharedPage by remember { mutableIntStateOf(0) }
    var sharedProgress by remember { mutableFloatStateOf(0f) }
    val matching = snapshot?.takeIf { it.periodType == periodType && it.periodStart == periodStart }
    val story = remember(matching, hikes) { matching?.let { buildWrappedStory(it, hikes) } }
    val name = periodName(periodType, periodStart)
    val dismiss = { panel = null }
    if (story == null || story.pages.isEmpty()) {
        PatternedForestSurface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().fillMaxSize().verticalScroll(rememberScrollState())
                .padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically)) {
                BrandMark(Modifier.height(74.dp))
                if (loading) {
                    Text("Gathering your $name highlights…", color = Color.White)
                    CircularProgressIndicator(color = WrappedLime)
                } else {
                    Text(if (story == null) "Couldn’t load $name" else "No entries for $name",
                        style = MaterialTheme.typography.headlineMedium, color = Color.White)
                    if (story == null) {
                        Text("Check your connection and try again.", color = Color.White)
                        TextButton(onClick = { onPeriodChange(periodType, periodStart) }) {
                            Text("Try again", color = WrappedLime)
                        }
                    }
                    FilledTonalButton(onClick = { panel = Panel.Period }) { Text("Choose another period") }
                }
            }
            IconButton(onClick = onBack, modifier = Modifier.safeDrawingPadding().padding(8.dp)) {
                Icon(Icons.Rounded.Close, "Back to Journal", tint = Color.White)
            }
        }
    } else {
        val current = story.edition
        WrappedPlayer(story, panel != null, onBack, onPeriod = { panel = Panel.Period },
            onMenu = { panel = Panel.Menu }, onShare = { panel = Panel.Video },
            onSharePage = { index, progress ->
                sharedPage = index
                sharedProgress = progress
                panel = Panel.Page
            })
        when (panel) {
            Panel.Menu -> WrappedMenu(
                onDismiss = dismiss,
                onSelect = { panel = it },
                onPdf = {
                    dismiss()
                    scope.launch { shareWrappedPdf(context, story) }
                },
            )
            Panel.Share -> WrappedSharePreview(story, dismiss)
            Panel.Video -> WrappedVideoDialog(story, dismiss)
            Panel.Page -> WrappedPageShareDialog(story, sharedPage, sharedProgress, dismiss)
            Panel.Edit -> EditWrapped(story, dismiss) { id, note ->
                onSaveEdits(current, id, current.hiddenPhotoIds, note)
                dismiss()
            }
            Panel.Log -> YearbookDetailsSheet(
                snapshot = current,
                story = story,
                hiddenIds = current.hiddenPhotoIds,
                selectedCover = story.cover?.photoId,
                onDismiss = dismiss,
                onSelectCover = { onSaveEdits(current, it, current.hiddenPhotoIds, current.coverNote) },
                onTogglePhoto = { id ->
                    val hidden = if (id in current.hiddenPhotoIds) current.hiddenPhotoIds - id else current.hiddenPhotoIds + id
                    val cover = story.cover?.photoId?.takeUnless { it in hidden }
                        ?: story.gallery.firstOrNull { it.photoId !in hidden }?.photoId
                    onSaveEdits(current, cover, hidden, current.coverNote)
                },
            )
            else -> Unit
        }
    }
    if (panel == Panel.Period) {
        WrappedPeriodPicker(periodStart, dismiss) { type, start ->
            dismiss()
            onPeriodChange(type, start)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WrappedMenu(onDismiss: () -> Unit, onSelect: (Panel) -> Unit, onPdf: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Parchment) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            listOf(
                Triple("Share full story as video", Icons.Rounded.Videocam, Panel.Video),
                Triple("Share recap", Icons.Rounded.IosShare, Panel.Share),
                Triple("Field log", Icons.AutoMirrored.Rounded.MenuBook, Panel.Log),
                Triple("Edit cover and note", Icons.Rounded.Tune, Panel.Edit),
                Triple("Print or share PDF", Icons.Rounded.PictureAsPdf, null),
            ).forEach { (label, icon, target) ->
                Row(Modifier.fillMaxWidth().clickable { if (target == null) onPdf() else onSelect(target) }
                    .padding(horizontal = 24.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(icon, null, tint = Moss)
                    Text(label, Modifier.padding(start = 16.dp), style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}

@Composable
private fun WrappedPeriodPicker(start: String, onDismiss: () -> Unit, onSelect: (String, String) -> Unit) {
    val now = YearMonth.now()
    val last = now.minusMonths(1)
    var year by rememberSaveable { mutableIntStateOf(LocalDate.parse(start).year) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { year-- }, enabled = year > 1) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Previous year")
                }
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { Text(year.toString()) }
                IconButton(onClick = { year++ }, enabled = year < now.year) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowForward, "Next year")
                }
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                FilledTonalButton({ onSelect("year", LocalDate.of(year, 1, 1).toString()) }, Modifier.fillMaxWidth()) {
                    Text(if (year == now.year) "Year so far" else "Full year")
                }
                (1..12).chunked(3).forEach { months ->
                    Row {
                        months.forEach { month ->
                            val date = YearMonth.of(year, month)
                            TextButton({ onSelect("month", date.atDay(1).toString()) }, Modifier.weight(1f),
                                enabled = date <= now, contentPadding = PaddingValues(0.dp)) {
                                Text(date.format(DateTimeFormatter.ofPattern("MMM", Locale.US)))
                            }
                        }
                    }
                }
                HorizontalDivider()
                TextButton({ onSelect("month", last.atDay(1).toString()) }, Modifier.fillMaxWidth()) { Text("Last month") }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun EditWrapped(story: WrappedStory, onDismiss: () -> Unit, onSave: (String?, String) -> Unit) {
    var cover by rememberSaveable { mutableStateOf(story.cover?.photoId) }
    var note by rememberSaveable { mutableStateOf(story.edition.coverNote) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit cover") },
        text = {
            LazyColumn(Modifier.heightIn(max = 440.dp)) {
                item {
                    OutlinedTextField(value = note, onValueChange = { note = it.take(500) }, label = { Text("Cover note") },
                        maxLines = 4, supportingText = { Text("Private to your recap") })
                }
                items(story.gallery.filterNot { it.photoId in story.edition.hiddenPhotoIds }, key = { it.photoId }) { photo ->
                    Row(Modifier.fillMaxWidth().clickable { cover = photo.photoId }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        AsyncImage(photo.url, null, Modifier.size(54.dp), contentScale = ContentScale.Crop)
                        Text(photo.commonName.ifBlank { photo.caption.ifBlank { photo.date } }, Modifier.weight(1f).padding(8.dp),
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (photo.photoId == cover) Icon(Icons.Rounded.Check, "Selected", tint = Moss)
                    }
                }
            }
        },
        confirmButton = { TextButton({ onSave(cover, note) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
private fun YearbookDetailsSheet(
    snapshot: YearbookSnapshot,
    story: WrappedStory,
    hiddenIds: List<String>,
    selectedCover: String?,
    onDismiss: () -> Unit,
    onSelectCover: (String) -> Unit,
    onTogglePhoto: (String) -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Parchment) {
        LazyColumn(Modifier.fillMaxWidth().fillMaxHeight(.86f), contentPadding = PaddingValues(bottom = 36.dp)) {
            item {
                YearbookSectionTitle(snapshot.label, "${snapshot.summary.photoCount} field guide photos · ${snapshot.summary.speciesCount} species")
                if (snapshot.coverNote.isNotBlank()) Text(snapshot.coverNote, Modifier.padding(horizontal = 22.dp))
                YearbookSectionTitle("On the trail", "${snapshot.outings.size} outings")
            }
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
            val editionPhotos = story.gallery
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
        itemsIndexed(rows, key = { index, row -> "detail:$prefix:$index:${row.id}" }) { _, row -> YearbookRecordRow(row) }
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
