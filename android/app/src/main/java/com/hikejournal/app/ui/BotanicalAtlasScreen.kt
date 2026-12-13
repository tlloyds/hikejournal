package com.hikejournal.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.hikejournal.app.data.BotanicalAtlasCell
import com.hikejournal.app.data.BotanicalAtlasSpecies
import com.hikejournal.app.data.BotanicalAtlasSnapshot
import com.hikejournal.app.data.PersonalCoverage
import com.hikejournal.app.data.PersonalCoverageSegment
import com.hikejournal.app.data.RoutePoint
import com.hikejournal.app.ui.theme.Ink
import com.hikejournal.app.ui.theme.InkMuted
import com.hikejournal.app.ui.theme.Line
import com.hikejournal.app.ui.theme.Moss
import com.hikejournal.app.ui.theme.Paper
import com.hikejournal.app.ui.theme.Parchment
import com.hikejournal.app.ui.theme.TrailText
import java.time.LocalDate
import java.time.Month
import java.util.Locale
import kotlin.math.max

@Composable
internal fun BotanicalAtlasScreen(
    placeName: String,
    snapshot: BotanicalAtlasSnapshot?,
    loading: Boolean,
    offline: Boolean,
    errorMessage: String?,
    onBack: () -> Unit,
    onFilter: (Int?, Int?, Long?, String?, String?, Int) -> Unit,
) {
    var selectedYear by remember(snapshot?.year) { mutableStateOf(snapshot?.year ?: LocalDate.now().year) }
    var selectedMonth by remember(snapshot?.month) { mutableStateOf(snapshot?.month) }
    var selectedTaxon by remember(snapshot?.taxonId) { mutableStateOf(snapshot?.taxonId) }
    var selectedPhase by remember(snapshot?.phenophase) { mutableStateOf(snapshot?.phenophase) }
    var selectedEcologyStatus by remember(snapshot?.ecologyStatus) { mutableStateOf(snapshot?.ecologyStatus) }
    var selectedOffset by remember(snapshot?.offset) { mutableStateOf(snapshot?.offset ?: 0) }
    var monthMenu by remember { mutableStateOf(false) }
    var speciesMenu by remember { mutableStateOf(false) }
    var phaseMenu by remember { mutableStateOf(false) }
    var ecologyMenu by remember { mutableStateOf(false) }
    var comparisonCellIds by remember(snapshot?.offset) { mutableStateOf(emptyList<String>()) }
    var photoPreview by remember { mutableStateOf<com.hikejournal.app.data.BotanicalAtlasPhoto?>(null) }
    val uriHandler = LocalUriHandler.current
    val speciesChoices = remember(snapshot?.cells) {
        snapshot?.cells.orEmpty().flatMap { it.species }.distinctBy { it.speciesKey }
            .filter { it.taxonId != null }.sortedBy { it.commonName.lowercase(Locale.ROOT) }
    }
    BackHandler(onBack = onBack)
    LazyColumn(Modifier.fillMaxSize().background(Parchment)) {
        item {
            Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 20.dp)) {
                Text("PERSONAL BOTANICAL ATLAS", style = MaterialTheme.typography.labelMedium, color = TrailText)
                Text(placeName, style = MaterialTheme.typography.headlineLarge, color = Ink, modifier = Modifier.padding(top = 5.dp))
                Text(
                    "Confirmed plant photos on a fixed 100 m grid. Cell centers are approximate; sparse samples remain unknown.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = InkMuted,
                    modifier = Modifier.padding(top = 7.dp),
                )
            }
        }
        item {
            Column(Modifier.fillMaxWidth().background(Paper).padding(horizontal = 18.dp, vertical = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    Text("YEAR", style = MaterialTheme.typography.labelMedium, color = InkMuted)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { selectedYear = (selectedYear - 1).coerceAtLeast(1800); selectedOffset = 0; onFilter(selectedYear, selectedMonth, selectedTaxon, selectedPhase, selectedEcologyStatus, 0) }) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Previous year")
                        }
                        Text(selectedYear.toString(), style = MaterialTheme.typography.titleMedium, color = Ink)
                        TextButton(onClick = { selectedYear = (selectedYear + 1).coerceAtMost(2200); selectedOffset = 0; onFilter(selectedYear, selectedMonth, selectedTaxon, selectedPhase, selectedEcologyStatus, 0) }) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = "Next year")
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                    Box {
                        TextButton(onClick = { monthMenu = true }) {
                            Text(selectedMonth?.let { Month.of(it).name.lowercase().replaceFirstChar(Char::uppercase) } ?: "All months")
                            Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null)
                        }
                        DropdownMenu(expanded = monthMenu, onDismissRequest = { monthMenu = false }) {
                            DropdownMenuItem(text = { Text("All months") }, onClick = { selectedMonth = null; monthMenu = false; selectedOffset = 0; onFilter(selectedYear, null, selectedTaxon, selectedPhase, selectedEcologyStatus, 0) })
                            (1..12).forEach { value ->
                                DropdownMenuItem(text = { Text(Month.of(value).name.lowercase().replaceFirstChar(Char::uppercase)) }, onClick = { selectedMonth = value; monthMenu = false; selectedOffset = 0; onFilter(selectedYear, value, selectedTaxon, selectedPhase, selectedEcologyStatus, 0) })
                            }
                        }
                    }
                    Box {
                        TextButton(onClick = { speciesMenu = true }) {
                            Text(speciesChoices.firstOrNull { it.taxonId == selectedTaxon }?.commonName ?: "Every plant", maxLines = 1)
                            Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null)
                        }
                        DropdownMenu(expanded = speciesMenu, onDismissRequest = { speciesMenu = false }) {
                            DropdownMenuItem(text = { Text("Every plant") }, onClick = { selectedTaxon = null; speciesMenu = false; selectedOffset = 0; onFilter(selectedYear, selectedMonth, null, selectedPhase, selectedEcologyStatus, 0) })
                            speciesChoices.forEach { species ->
                                DropdownMenuItem(text = { Text(species.commonName) }, onClick = {
                                    selectedTaxon = species.taxonId
                                    speciesMenu = false
                                    selectedOffset = 0
                                    onFilter(selectedYear, selectedMonth, selectedTaxon, selectedPhase, selectedEcologyStatus, 0)
                                })
                            }
                        }
                    }
                    Box {
                        TextButton(onClick = { phaseMenu = true }) {
                            Text(selectedPhase?.replaceFirstChar(Char::uppercase) ?: "Any stage")
                            Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null)
                        }
                        DropdownMenu(expanded = phaseMenu, onDismissRequest = { phaseMenu = false }) {
                            DropdownMenuItem(text = { Text("Any stage") }, onClick = { selectedPhase = null; phaseMenu = false; selectedOffset = 0; onFilter(selectedYear, selectedMonth, selectedTaxon, null, selectedEcologyStatus, 0) })
                            listOf("budding", "flowering", "fruiting").forEach { value ->
                                DropdownMenuItem(text = { Text(value.replaceFirstChar(Char::uppercase)) }, onClick = { selectedPhase = value; phaseMenu = false; selectedOffset = 0; onFilter(selectedYear, selectedMonth, selectedTaxon, value, selectedEcologyStatus, 0) })
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
                    Box {
                        TextButton(onClick = { ecologyMenu = true }) {
                            Text(selectedEcologyStatus?.let(::ecologyFilterLabel) ?: "Any native status")
                            Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null)
                        }
                        DropdownMenu(expanded = ecologyMenu, onDismissRequest = { ecologyMenu = false }) {
                            (listOf(null, "native", "non_native", "invasive", "unknown")).forEach { value ->
                                DropdownMenuItem(
                                    text = { Text(value?.let(::ecologyFilterLabel) ?: "Any native status") },
                                    onClick = {
                                        selectedEcologyStatus = value
                                        ecologyMenu = false
                                        selectedOffset = 0
                                        onFilter(selectedYear, selectedMonth, selectedTaxon, selectedPhase, value, 0)
                                    },
                                )
                            }
                        }
                    }
                }
            }
            if (loading) androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth(), color = Moss, trackColor = Line)
        }
        if (offline) item { Text("Saved atlas available offline", style = MaterialTheme.typography.bodySmall, color = InkMuted, modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)) }
        if (!errorMessage.isNullOrBlank()) item { Text(errorMessage, style = MaterialTheme.typography.bodyMedium, color = InkMuted, modifier = Modifier.padding(20.dp)) }
        snapshot?.let { value ->
            item {
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 18.dp)) {
                    Text("${value.totalCellCount} grid cells · ${value.assignedPhotoObservations} located records", style = MaterialTheme.typography.titleLarge, color = Ink)
                    Text("${value.uncertainPhotoObservations} uncertain assignments · ${value.unlocatedPhotoObservations} unlocated", style = MaterialTheme.typography.bodySmall, color = InkMuted)
                    if (!value.routeCoverageComplete) Text("Route coverage is partial for this large journal.", style = MaterialTheme.typography.bodySmall, color = InkMuted)
                }
            }
            if (value.cells.isNotEmpty()) {
                item { AtlasGrid(value.cells) }
                item {
                    Text("Select two sections on this page to compare recorded plants and visits.", style = MaterialTheme.typography.bodySmall, color = InkMuted, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
                }
                items(value.cells, key = BotanicalAtlasCell::cellId) { cell ->
                    AtlasCellDetail(
                        cell,
                        selectedForComparison = cell.cellId in comparisonCellIds,
                        onToggleComparison = {
                            comparisonCellIds = when {
                                cell.cellId in comparisonCellIds -> comparisonCellIds - cell.cellId
                                comparisonCellIds.size < 2 -> comparisonCellIds + cell.cellId
                                else -> listOf(comparisonCellIds.last(), cell.cellId)
                            }
                        },
                        onOpenPhoto = { photoPreview = it },
                        onOpenEcologySource = { uriHandler.openUri(it) },
                    )
                }
                val comparisonCells = value.cells.filter { it.cellId in comparisonCellIds }
                if (comparisonCells.size == 2) item { AtlasSectionComparison(comparisonCells[0], comparisonCells[1]) }
                if (value.offset > 0 || value.offset + value.cells.size < value.totalCellCount) {
                    item {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            TextButton(onClick = {
                                selectedOffset = (value.offset - value.limit).coerceAtLeast(0)
                                onFilter(selectedYear, selectedMonth, selectedTaxon, selectedPhase, selectedEcologyStatus, selectedOffset)
                            }, enabled = value.offset > 0) { Text("Previous cells") }
                            Text("${value.offset + 1}–${value.offset + value.cells.size} of ${value.totalCellCount}", style = MaterialTheme.typography.labelSmall, color = InkMuted, modifier = Modifier.align(Alignment.CenterVertically))
                            TextButton(onClick = {
                                selectedOffset = value.offset + value.limit
                                onFilter(selectedYear, selectedMonth, selectedTaxon, selectedPhase, selectedEcologyStatus, selectedOffset)
                            }, enabled = value.offset + value.cells.size < value.totalCellCount) { Text("Next cells") }
                        }
                    }
                }
            } else {
                item { Text("No located confirmed plant photos match these filters yet.", style = MaterialTheme.typography.bodyMedium, color = InkMuted, modifier = Modifier.padding(20.dp)) }
            }
            if (value.unlocatedEvidence.isNotEmpty()) {
                item {
                    Text("EVIDENCE WITHOUT A CELL", style = MaterialTheme.typography.labelMedium, color = TrailText, modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
                    Text("Place tags add to place totals without locating a plant along a trail.", style = MaterialTheme.typography.bodySmall, color = InkMuted, modifier = Modifier.padding(horizontal = 20.dp))
                }
                items(value.unlocatedEvidence, key = { "unlocated:${it.photo?.id ?: it.speciesKey + it.date}" }) { item ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        item.photo?.url?.takeIf(String::isNotBlank)?.let { url ->
                            AsyncImage(url, contentDescription = "Open unlocated plant evidence photo", modifier = Modifier.size(56.dp).clickable { photoPreview = item.photo }, contentScale = ContentScale.Crop)
                        }
                        Column(Modifier.padding(start = 10.dp)) {
                            Text(item.commonName, style = MaterialTheme.typography.bodyMedium, color = Ink)
                            Text(listOf(item.placeName, item.date.orEmpty()).filter(String::isNotBlank).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = InkMuted)
                        }
                    }
                    HorizontalDivider(color = Line, modifier = Modifier.padding(horizontal = 20.dp))
                }
            }
            if (value.placesWithoutCoordinates.isNotEmpty()) {
                item {
                    Text("PLACE TAGS WITHOUT A MAP CELL", style = MaterialTheme.typography.labelMedium, color = TrailText, modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp))
                    Text("These place totals are useful context, but the photos have no coordinates for trail placement.", style = MaterialTheme.typography.bodySmall, color = InkMuted, modifier = Modifier.padding(horizontal = 20.dp))
                }
                items(value.placesWithoutCoordinates, key = { "place:${it.id}" }) { place ->
                    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 9.dp)) {
                        Text(place.name, style = MaterialTheme.typography.bodyMedium, color = Ink)
                        Text("${place.speciesCount} species · ${place.photoObservationCount} photo records · ${place.visitCount} visits", style = MaterialTheme.typography.bodySmall, color = InkMuted)
                    }
                }
            }
            item { Text(value.guidance, style = MaterialTheme.typography.bodySmall, color = InkMuted, modifier = Modifier.padding(horizontal = 20.dp, vertical = 20.dp)) }
        }
        item { Spacer(Modifier.height(40.dp)) }
    }
    photoPreview?.let { photo ->
        Dialog(onDismissRequest = { photoPreview = null }) {
            Column(Modifier.fillMaxWidth().background(Paper, RoundedCornerShape(6.dp)).padding(12.dp)) {
                AsyncImage(photo.url, contentDescription = photo.caption.ifBlank { "Plant evidence photo" }, modifier = Modifier.fillMaxWidth().heightIn(min = 220.dp, max = 520.dp), contentScale = ContentScale.Fit)
                Text(photo.caption.ifBlank { "Journal photo" }, style = MaterialTheme.typography.bodyMedium, color = Ink, modifier = Modifier.padding(top = 10.dp))
                Text(listOf(photo.takenAt.orEmpty(), photo.hikeId.orEmpty()).filter(String::isNotBlank).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = InkMuted)
            }
        }
    }
}

@Composable
private fun AtlasGrid(cells: List<BotanicalAtlasCell>) {
    val minX = cells.minOfOrNull { it.gridX } ?: 0
    val maxX = cells.maxOfOrNull { it.gridX } ?: minX
    val minY = cells.minOfOrNull { it.gridY } ?: 0
    val maxY = cells.maxOfOrNull { it.gridY } ?: minY
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)) {
        Text("YOUR RECORDED GROUND", style = MaterialTheme.typography.labelMedium, color = TrailText)
        Canvas(Modifier.fillMaxWidth().height(160.dp).semantics { contentDescription = "Approximate map grid of ${cells.size} cells. The list below provides accessible cell details." }) {
            val columns = max(1, maxX - minX + 1)
            val rows = max(1, maxY - minY + 1)
            val cellSide = minOf(size.width / columns, size.height / rows)
            cells.forEach { cell ->
                val rect = androidx.compose.ui.geometry.Offset(
                    (cell.gridX - minX) * cellSide,
                    (maxY - cell.gridY) * cellSide,
                )
                drawRect(
                    color = if (cell.uncertainCount > 0) Color(0xFFB46C27) else Color(0xFF176B54),
                    topLeft = rect,
                    size = Size(max(3f, cellSide - 2), max(3f, cellSide - 2)),
                )
            }
        }
        Text("Each square represents an approximate 100 m cell. Exact photo coordinates stay private.", style = MaterialTheme.typography.bodySmall, color = InkMuted, modifier = Modifier.padding(top = 5.dp))
    }
}

@Composable
private fun AtlasCellDetail(
    cell: BotanicalAtlasCell,
    selectedForComparison: Boolean,
    onToggleComparison: () -> Unit,
    onOpenPhoto: (com.hikejournal.app.data.BotanicalAtlasPhoto) -> Unit,
    onOpenEcologySource: (String) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${cell.speciesCount} plants", style = MaterialTheme.typography.titleLarge, color = Ink)
            Spacer(Modifier.weight(1f))
            Text("${cell.visitCount} visits", style = MaterialTheme.typography.labelMedium, color = InkMuted)
        }
        Text("Approx. ${"%.3f".format(Locale.US, cell.centerLatitude)}, ${"%.3f".format(Locale.US, cell.centerLongitude)} · ${"%.2f".format(Locale.US, cell.routeMeters / 1609.344)} route mi", style = MaterialTheme.typography.labelSmall, color = InkMuted)
        TextButton(onClick = onToggleComparison) {
            Text(if (selectedForComparison) "Remove from section comparison" else "Compare this section")
        }
        cell.species.forEach { species ->
            Text(species.commonName, style = MaterialTheme.typography.titleMedium, color = Ink, modifier = Modifier.padding(top = 12.dp))
            Text("${species.scientificName} · ${species.visitCount} visits · ${species.firstDate ?: "date unknown"} to ${species.latestDate ?: "date unknown"}", style = MaterialTheme.typography.bodySmall, color = InkMuted)
            val statusLabel = when (species.ecologyLabel) {
                "native" -> "Native"
                "non_native" -> "Non-native"
                "invasive" -> "Invasive"
                else -> "Status unknown"
            }
            Text("$statusLabel${species.ecologyRegionCode.takeIf(String::isNotBlank)?.let { " · $it" }.orEmpty()}${species.ecologyPlaceName.takeIf(String::isNotBlank)?.let { " · $it" }.orEmpty()}", style = MaterialTheme.typography.bodySmall, color = InkMuted)
            if (species.ecologySourceUrl.startsWith("https://", ignoreCase = true)) {
                TextButton(onClick = { onOpenEcologySource(species.ecologySourceUrl) }) {
                    Text("Source: ${species.ecologySource.ifBlank { "regional ecology reference" }}")
                }
            }
            if (species.phenophases.isNotEmpty()) Text(species.phenophases.joinToString(" · ").replaceFirstChar(Char::uppercase), style = MaterialTheme.typography.labelSmall, color = TrailText)
            if (species.photos.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp), modifier = Modifier.padding(top = 7.dp)) {
                    species.photos.forEach { photo ->
                        AsyncImage(photo.url, contentDescription = "Open ${photo.caption.ifBlank { "plant evidence" }} photo", modifier = Modifier.size(64.dp).clickable { onOpenPhoto(photo) }, contentScale = ContentScale.Crop)
                    }
                }
            }
            if (species.uncertainPhotos.isNotEmpty()) Text("${species.uncertainPhotos.size} photo location match${if (species.uncertainPhotos.size == 1) "" else "es"} are uncertain.", style = MaterialTheme.typography.bodySmall, color = InkMuted)
        }
        val namesByKey = cell.species.associate { it.speciesKey to it.commonName }
        cell.cooccurrences.forEach { pair ->
            val names = pair.speciesKeys.mapNotNull(namesByKey::get)
            Text("${names.joinToString(" and ").ifBlank { "Plants" }} were documented together on ${pair.jointVisitCount} recorded visits.", style = MaterialTheme.typography.bodySmall, color = InkMuted, modifier = Modifier.padding(top = 7.dp))
        }
        if (cell.everydayCount > 0) Text("${cell.everydayCount} Everyday records without a route visit.", style = MaterialTheme.typography.bodySmall, color = InkMuted)
    }
    HorizontalDivider(color = Line, modifier = Modifier.padding(horizontal = 20.dp))
}

@Composable
private fun AtlasSectionComparison(first: BotanicalAtlasCell, second: BotanicalAtlasCell) {
    val firstSpecies = first.species.associateBy(BotanicalAtlasSpecies::speciesKey)
    val secondKeys = second.species.mapTo(mutableSetOf(), BotanicalAtlasSpecies::speciesKey)
    val sharedNames = firstSpecies.values.filter { it.speciesKey in secondKeys }.map(BotanicalAtlasSpecies::commonName)
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp)) {
        Text("SECTION COMPARISON", style = MaterialTheme.typography.labelMedium, color = TrailText)
        Text("Section 1 · approx. ${"%.3f".format(Locale.US, first.centerLatitude)}, ${"%.3f".format(Locale.US, first.centerLongitude)} · ${first.speciesCount} plants · ${first.visitCount} visits", style = MaterialTheme.typography.bodySmall, color = Ink)
        Text("Section 2 · approx. ${"%.3f".format(Locale.US, second.centerLatitude)}, ${"%.3f".format(Locale.US, second.centerLongitude)} · ${second.speciesCount} plants · ${second.visitCount} visits", style = MaterialTheme.typography.bodySmall, color = Ink)
        Text("Shared confirmed plants: ${sharedNames.joinToString().ifBlank { "none in the recorded sample" }}", style = MaterialTheme.typography.bodySmall, color = InkMuted)
    }
    HorizontalDivider(color = Line, modifier = Modifier.padding(horizontal = 20.dp))
}

private fun ecologyFilterLabel(value: String): String = when (value) {
    "native" -> "Native"
    "non_native" -> "Non-native"
    "invasive" -> "Invasive"
    else -> "Unknown"
}

@Composable
internal fun PersonalCoverageScreen(
    placeName: String,
    coverage: PersonalCoverage?,
    loading: Boolean,
    offline: Boolean,
    errorMessage: String?,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    LazyColumn(Modifier.fillMaxSize().background(Parchment)) {
        item {
            Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 20.dp)) {
                Text("PERSONAL ROUTE COVERAGE", style = MaterialTheme.typography.labelMedium, color = TrailText)
                Text(placeName, style = MaterialTheme.typography.headlineLarge, color = Ink, modifier = Modifier.padding(top = 5.dp))
                Text("Your recorded route compared with earlier walks in your journal.", style = MaterialTheme.typography.bodyMedium, color = InkMuted, modifier = Modifier.padding(top = 6.dp))
            }
        }
        if (offline) item { Text("Saved coverage available offline", style = MaterialTheme.typography.bodySmall, color = InkMuted, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) }
        if (loading) item { androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth(), color = Moss, trackColor = Line) }
        if (!errorMessage.isNullOrBlank()) item { Text(errorMessage, style = MaterialTheme.typography.bodyMedium, color = InkMuted, modifier = Modifier.padding(20.dp)) }
        coverage?.let { value ->
            item {
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        CoverageMetric("${"%.2f".format(Locale.US, value.newGroundMiles)} mi", "NEW THIS OUTING")
                        CoverageMetric("${"%.2f".format(Locale.US, value.currentTraveledMiles)} mi", "TRAVELED")
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        CoverageMetric("${"%.2f".format(Locale.US, value.uniqueRecordedMilesNearby)} mi", "UNIQUE NEARBY")
                        CoverageMetric("${"%.2f".format(Locale.US, value.traveledMilesNearby)} mi", "ALL RECORDED WALKS")
                    }
                    Text("PERSONAL RECORDS ONLY", style = MaterialTheme.typography.labelMedium, color = TrailText, modifier = Modifier.padding(top = 6.dp))
                    Text(if (value.mappedTrailGapAvailable) "A verified mapped trail total is available." else "No verified trail network is available here, so this view does not estimate unrecorded trail miles.", style = MaterialTheme.typography.bodyMedium, color = InkMuted)
                }
            }
            item { CoverageSketch(value.segments) }
            items(value.segments, key = PersonalCoverageSegment::id) { segment ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(segment.state.replace('_', ' ').replaceFirstChar(Char::uppercase), style = MaterialTheme.typography.bodyMedium, color = Ink)
                    Text("${"%.2f".format(Locale.US, segment.distanceMeters / 1609.344)} mi", style = MaterialTheme.typography.labelMedium, color = InkMuted)
                }
                HorizontalDivider(color = Line, modifier = Modifier.padding(horizontal = 20.dp))
            }
            item { Text(value.guidance, style = MaterialTheme.typography.bodySmall, color = InkMuted, modifier = Modifier.padding(20.dp)) }
        }
    }
}

@Composable
private fun CoverageMetric(value: String, label: String) {
    Column(horizontalAlignment = Alignment.Start) {
        Text(value, style = MaterialTheme.typography.headlineMedium, color = Ink)
        Text(label, style = MaterialTheme.typography.labelSmall, color = InkMuted)
    }
}

@Composable
private fun CoverageSketch(segments: List<PersonalCoverageSegment>) {
    val points = segments.flatMap(PersonalCoverageSegment::coordinates)
    if (points.isEmpty()) return
    val minLat = points.minOf(RoutePoint::latitude)
    val maxLat = points.maxOf(RoutePoint::latitude)
    val minLng = points.minOf(RoutePoint::longitude)
    val maxLng = points.maxOf(RoutePoint::longitude)
    Canvas(Modifier.fillMaxWidth().height(180.dp).padding(horizontal = 20.dp, vertical = 8.dp)) {
        segments.forEach { segment ->
            if (segment.coordinates.size < 2) return@forEach
            val path = Path()
            segment.coordinates.forEachIndexed { index, point ->
                val x = ((point.longitude - minLng) / (max(0.00001, maxLng - minLng))).toFloat() * size.width
                val y = size.height - ((point.latitude - minLat) / max(0.00001, maxLat - minLat)).toFloat() * size.height
                if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            val color = when (segment.state) {
                "recorded_before" -> Color(0xFF176B54)
                "uncertain" -> Color(0xFF8D7254)
                else -> Color(0xFFB46C27)
            }
            drawPath(path, color, style = Stroke(width = 5f))
        }
    }
}
