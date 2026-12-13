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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import com.hikejournal.app.ui.theme.Moss
import com.hikejournal.app.ui.theme.Paper
import com.hikejournal.app.ui.theme.Parchment
import com.hikejournal.app.ui.theme.TrailText
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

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
            val cover = current.photos.firstOrNull { it.photoId == selectedCover } ?: current.photos.firstOrNull()
            val editionPhotos = (current.photos + current.hiddenPhotos).distinctBy { it.photoId }
            LazyColumn(contentPadding = PaddingValues(bottom = 104.dp)) {
                item {
                    if (cover?.url?.isNotBlank() == true) {
                        AsyncImage(
                            model = cover.url,
                            contentDescription = cover.caption.ifBlank { "Yearbook cover photo" },
                            modifier = Modifier.fillMaxWidth().height(258.dp).background(Line),
                            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                        )
                    }
                    Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 22.dp)) {
                        Text(current.label.uppercase(Locale.US), style = MaterialTheme.typography.labelMedium, color = TrailText)
                        Text(
                            if (periodType == "month") "${monthName(periodStart)} in the field" else "${periodStart.take(4)} in the field",
                            style = MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.Normal), color = Ink,
                        )
                        if (current.coverNote.isNotBlank()) Text(current.coverNote, style = MaterialTheme.typography.bodyLarge, color = InkMuted, modifier = Modifier.padding(top = 10.dp))
                        Text(
                            "${current.summary.outingCount} outings · ${current.summary.miles} miles · ${current.summary.speciesCount} species photographed",
                            style = MaterialTheme.typography.bodyLarge, color = Ink, modifier = Modifier.padding(top = 10.dp),
                        )
                        if (!current.isComplete) Text("This period is still in progress.", style = MaterialTheme.typography.bodySmall, color = TrailText, modifier = Modifier.padding(top = 6.dp))
                        Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(onClick = { showEditor = true }) { Text("Edit cover and note") }
                            OutlinedButton(onClick = { shareYearbookSummary(context, current) }) {
                                Icon(Icons.Rounded.IosShare, null, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Share")
                            }
                            OutlinedButton(onClick = { shareYearbookPDF(context, current) }) {
                                Icon(Icons.Rounded.PictureAsPdf, null, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("PDF")
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        YearbookMetric(current.summary.outingCount.toString(), "OUTINGS")
                        YearbookMetric(current.summary.miles.toString(), "MILES")
                        YearbookMetric(current.summary.placeCount.toString(), "PLACES")
                        YearbookMetric(current.summary.speciesCount.toString(), "SPECIES")
                    }
                }
                if (current.outings.isNotEmpty()) {
                    item { YearbookSectionTitle("On the trail", "Outings in this edition") }
                    items(current.outings, key = { "outing:${it.id}" }) { outing ->
                        YearbookPlainRow(outing.title, "${outing.date.take(10)} · ${outing.locationName.ifBlank { "Recorded outing" }} · ${outing.distanceMiles} mi")
                    }
                }
                if (current.firstRecords.isNotEmpty()) {
                    item { YearbookSectionTitle("New to your guide", "First confirmed records across your full journal") }
                    items(current.firstRecords, key = { "first:${it.id}" }) { record -> YearbookRecordRow(record) }
                }
                if (current.firstAtPlace.isNotEmpty()) {
                    item { YearbookSectionTitle("First at a place", "New ground in a familiar field guide") }
                    items(current.firstAtPlace, key = { "place:${it.id}" }) { record -> YearbookRecordRow(record) }
                }
                if (current.rediscoveries.isNotEmpty()) {
                    item { YearbookSectionTitle("Rediscovered", "A dated return after a long gap") }
                    items(current.rediscoveries, key = { "return:${it.id}" }) { record -> YearbookRecordRow(record) }
                }
                if (current.phenophaseCounts.isNotEmpty()) {
                    item {
                        YearbookSectionTitle("The season", "Stages you explicitly tagged")
                        Text(current.phenophaseCounts.entries.sortedBy { it.key }.joinToString(" · ") { "${it.key.replace('_', ' ')} ${it.value}" },
                            style = MaterialTheme.typography.bodyMedium, color = Ink, modifier = Modifier.padding(horizontal = 22.dp, vertical = 8.dp))
                    }
                }
                if (current.milestones.isNotEmpty()) {
                    item { YearbookSectionTitle("Milestones", "Dated medals and completed field work") }
                    items(current.milestones, key = { "milestone:${it.id}" }) { record -> YearbookRecordRow(record) }
                }
                if (current.openQuestions.isNotEmpty()) {
                    item { YearbookSectionTitle("Next time", "Questions and evidence to bring back outside") }
                    items(current.openQuestions, key = { "question:${it.id}" }) { record -> YearbookPlainRow(record.title, record.date) }
                }
                if (current.monthlySequence.size > 1) {
                    item { YearbookSectionTitle("A year in visits", "Distinct totals by month") }
                    items(current.monthlySequence, key = { "month:${it.year}:${it.month}" }) { month ->
                        YearbookPlainRow(
                            YearMonth.of(month.year, month.month).format(DateTimeFormatter.ofPattern("MMMM", Locale.US)),
                            "${month.outingCount} outings · ${month.miles} mi · ${month.speciesCount} species · ${month.photoCount} photos",
                        )
                    }
                }
                if (editionPhotos.isNotEmpty()) {
                    item { YearbookSectionTitle("Photographs", "Choose the cover or keep selected photos out of this edition") }
                    items(editionPhotos, key = { "photo:" + it.photoId }) { photo ->
                        Row(
                            Modifier.fillMaxWidth().clickable { if (photo.photoId !in hiddenIds) selectedCover = photo.photoId }.padding(horizontal = 22.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AsyncImage(photo.url, photo.caption.ifBlank { "Journal photograph" }, Modifier.size(68.dp).clip(RoundedCornerShape(4.dp)).background(Line), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                Text(photo.commonName.ifBlank { photo.caption.ifBlank { "Field photograph" } }, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(photo.date, color = InkMuted, style = MaterialTheme.typography.bodySmall)
                            }
                            TextButton(onClick = {
                                val nextHidden = if (photo.photoId in hiddenIds) hiddenIds - photo.photoId else hiddenIds + photo.photoId
                                hiddenIds = nextHidden
                                if (photo.photoId !in nextHidden) selectedCover = photo.photoId
                                else if (selectedCover == photo.photoId) {
                                    selectedCover = editionPhotos.firstOrNull { it.photoId !in nextHidden }?.photoId
                                }
                            }) { Text(if (photo.photoId in hiddenIds) "Restore" else "Hide", color = Moss) }
                        }
                    }
                }
                item { Text(current.guidance, style = MaterialTheme.typography.bodySmall, color = InkMuted, modifier = Modifier.padding(horizontal = 22.dp, vertical = 24.dp)) }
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
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
