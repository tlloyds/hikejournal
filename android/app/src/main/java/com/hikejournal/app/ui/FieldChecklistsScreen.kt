@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.hikejournal.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hikejournal.app.data.FieldChecklist
import com.hikejournal.app.data.FieldChecklistEntry
import com.hikejournal.app.data.FieldChecklistKind
import com.hikejournal.app.data.FieldChecklistSpeciesResult
import com.hikejournal.app.data.Hike
import com.hikejournal.app.data.HikeLocation
import com.hikejournal.app.data.SpeciesRecord
import com.hikejournal.app.data.isComplete
import com.hikejournal.app.ui.theme.Ink
import com.hikejournal.app.ui.theme.InkMuted
import com.hikejournal.app.ui.theme.Line
import com.hikejournal.app.ui.theme.Moss
import com.hikejournal.app.ui.theme.Paper
import com.hikejournal.app.ui.theme.Parchment
import com.hikejournal.app.ui.theme.TrailText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.util.Locale

@Composable
internal fun FieldChecklistsContent(
    checklists: List<FieldChecklist>,
    unassignedChecklists: List<FieldChecklist>,
    unassignedNeedsReview: Boolean,
    locations: List<HikeLocation>,
    species: List<SpeciesRecord>,
    hikes: List<Hike>,
    locationsLoading: Boolean,
    onLoadLocations: () -> Unit,
    onCreate: (String, FieldChecklistKind) -> FieldChecklist?,
    onUpdate: (FieldChecklist) -> Unit,
    onDelete: (String) -> Unit,
    onAdoptUnassigned: () -> Unit,
    onSearchSpecies: suspend (String) -> List<FieldChecklistSpeciesResult>,
) {
    var selectedId by remember { mutableStateOf<String?>(null) }
    var showCreate by remember { mutableStateOf(false) }
    var showAddItems by remember { mutableStateOf(false) }
    var renameChecklist by remember { mutableStateOf<FieldChecklist?>(null) }
    var pendingDelete by remember { mutableStateOf<FieldChecklist?>(null) }
    var reviewingUnassigned by remember { mutableStateOf(false) }
    val selected = checklists.firstOrNull { it.id == selectedId }
    val progress = selected?.let { checklistProgress(it, hikes, species) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp)) {
        if (selected == null) {
            if (unassignedChecklists.isNotEmpty() || unassignedNeedsReview) {
                TextButton(onClick = { reviewingUnassigned = true }) {
                    Text(if (unassignedNeedsReview) "Review older local checklist data" else "Review checklists saved before sign-in")
                }
            }
            Text(
                "Keep a few field goals together. Visits and finds check themselves off as you log them.",
                style = MaterialTheme.typography.bodyMedium,
                color = InkMuted,
                modifier = Modifier.padding(bottom = 14.dp),
            )
            Button(
                onClick = { showCreate = true },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(5.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Moss, contentColor = Paper),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 13.dp),
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(19.dp))
                Text("New checklist", modifier = Modifier.padding(start = 8.dp))
            }
            if (checklists.isEmpty()) {
                Column(
                    Modifier.fillMaxWidth().padding(top = 34.dp, bottom = 30.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(Icons.Rounded.Place, contentDescription = null, tint = Moss, modifier = Modifier.size(34.dp))
                    Text(
                        "A place to start",
                        style = MaterialTheme.typography.headlineSmall,
                        color = Ink,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    Text(
                        "Make a list of trails to visit or species to find.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = InkMuted,
                        modifier = Modifier.padding(top = 3.dp),
                    )
                }
            } else {
                Text(
                    "YOUR CHECKLISTS",
                    style = MaterialTheme.typography.labelSmall,
                    color = TrailText,
                    modifier = Modifier.padding(top = 21.dp, bottom = 7.dp),
                )
                checklists.forEach { checklist ->
                    ChecklistCard(
                        checklist = checklist,
                        progress = checklistProgress(checklist, hikes, species),
                        onClick = { selectedId = checklist.id },
                    )
                }
            }
        } else {
            TextButton(
                onClick = { selectedId = null },
                contentPadding = PaddingValues(start = 0.dp, end = 10.dp, top = 0.dp, bottom = 8.dp),
            ) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = null, modifier = Modifier.size(18.dp))
                Text("All checklists", modifier = Modifier.padding(start = 5.dp))
            }
            ChecklistProgressPanel(selected, requireNotNull(progress))
            Text(
                if (selected.kind == FieldChecklistKind.Places) {
                    "A saved hike at one of these places completes it."
                } else {
                    "A confirmed observation completes a species."
                },
                style = MaterialTheme.typography.bodySmall,
                color = InkMuted,
                modifier = Modifier.padding(top = 10.dp, bottom = 7.dp),
            )
            Row(
                Modifier.fillMaxWidth().padding(bottom = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("${selected.entries.size} ${if (selected.entries.size == 1) "item" else "items"}",
                    style = MaterialTheme.typography.labelMedium, color = TrailText)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { showAddItems = true; if (selected.kind == FieldChecklistKind.Places) onLoadLocations() }) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text("Add", modifier = Modifier.padding(start = 4.dp))
                    }
                    IconButton(onClick = { renameChecklist = selected }) {
                        Icon(Icons.Rounded.Edit, "Rename checklist", tint = InkMuted, modifier = Modifier.size(19.dp))
                    }
                    IconButton(onClick = { pendingDelete = selected }) {
                        Icon(Icons.Rounded.DeleteOutline, "Delete checklist", tint = TrailText, modifier = Modifier.size(19.dp))
                    }
                }
            }
            if (selected.entries.isEmpty()) {
                Text(
                    "Add ${if (selected.kind == FieldChecklistKind.Places) "places from your place library" else "species from your Field Guide"} to get started.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = InkMuted,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 22.dp),
                )
            } else {
                selected.entries.forEach { entry ->
                    ChecklistEntryRow(
                        entry = entry,
                        complete = entry.isComplete(selected.kind, hikes, species),
                        onRemove = {
                            onUpdate(selected.copy(entries = selected.entries.filterNot { it == entry }))
                        },
                    )
                }
            }
        }
    }
    if (reviewingUnassigned) {
        AlertDialog(
            onDismissRequest = { reviewingUnassigned = false },
            title = { Text("Checklists saved on this phone", color = Ink) },
            text = {
                Column {
                    if (unassignedNeedsReview) {
                        Text("Some original checklist data could not be read. It is still preserved on this phone. Add no lists until that copy has been reviewed.", color = InkMuted)
                    }
                    if (unassignedChecklists.isNotEmpty()) {
                        Text(
                            unassignedChecklists.joinToString("\n") { "• ${it.title} · ${it.entries.size} ${if (it.entries.size == 1) "item" else "items"}" },
                            color = InkMuted,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                        Text(
                            "These lists have no verified account owner. Attach them only if they belong to the account currently signed in. The phone keeps a recovery copy until the server confirms the import.",
                            color = InkMuted,
                            modifier = Modifier.padding(top = 10.dp),
                        )
                    }
                }
            },
            confirmButton = {
                if (unassignedChecklists.isNotEmpty() && !unassignedNeedsReview) {
                    TextButton(onClick = {
                        reviewingUnassigned = false
                        onAdoptUnassigned()
                    }) { Text("Attach to this account") }
                }
            },
            dismissButton = { TextButton(onClick = { reviewingUnassigned = false }) { Text("Keep separate") } },
            containerColor = Paper,
        )
    }

    if (showCreate) {
        NewChecklistDialog(
            onDismiss = { showCreate = false },
            onCreate = { title, kind ->
                onCreate(title, kind)?.let { created -> selectedId = created.id }
                showCreate = false
            },
        )
    }
    renameChecklist?.let { checklist ->
        RenameChecklistDialog(
            checklist = checklist,
            onDismiss = { renameChecklist = null },
            onSave = { title ->
                onUpdate(checklist.copy(title = title))
                renameChecklist = null
            },
        )
    }
    pendingDelete?.let { checklist ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete checklist?", color = Ink) },
            text = { Text("${checklist.title} and its ${checklist.entries.size} ${if (checklist.entries.size == 1) "item" else "items"} will be removed.", color = InkMuted) },
            confirmButton = {
                TextButton(onClick = {
                    onDelete(checklist.id)
                    selectedId = null
                    pendingDelete = null
                }) { Text("Delete", color = TrailText) }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("Keep") } },
            containerColor = Paper,
        )
    }
    if (showAddItems && selected != null) {
        AddChecklistItemsSheet(
            checklist = selected,
            locations = locations,
            locationsLoading = locationsLoading,
            onDismiss = { showAddItems = false },
            onAdd = { entry -> onUpdate(selected.copy(entries = selected.entries + entry)) },
            onSearchSpecies = onSearchSpecies,
        )
    }
}

private data class ChecklistProgress(val complete: Int, val total: Int)

private val FieldChecklistSpeciesRanks = setOf("species", "subspecies", "variety", "form", "hybrid")

private fun checklistProgress(checklist: FieldChecklist, hikes: List<Hike>, species: List<SpeciesRecord>) =
    ChecklistProgress(
        complete = checklist.entries.count { it.isComplete(checklist.kind, hikes, species) },
        total = checklist.entries.size,
    )

@Composable
private fun ChecklistCard(
    checklist: FieldChecklist,
    progress: ChecklistProgress,
    onClick: () -> Unit,
) {
    val fraction = if (progress.total == 0) 0f else progress.complete.toFloat() / progress.total
    Column(
        Modifier.fillMaxWidth()
            .padding(vertical = 5.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(Paper)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    if (checklist.kind == FieldChecklistKind.Places) "PLACES" else "SPECIES",
                    style = MaterialTheme.typography.labelSmall,
                    color = TrailText,
                )
                Text(checklist.title, style = MaterialTheme.typography.titleLarge, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    when {
                        progress.total == 0 -> "Ready for your first item"
                        else -> "${progress.complete} of ${progress.total} checked off"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = InkMuted,
                )
            }
            Text(
                "${progress.complete}/${progress.total}",
                style = MaterialTheme.typography.titleMedium,
                color = Moss,
                modifier = Modifier.padding(start = 12.dp),
            )
        }
        LinearProgressIndicator(
            progress = { fraction },
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp).height(4.dp),
            color = Moss,
            trackColor = Line,
        )
    }
}

@Composable
private fun ChecklistProgressPanel(checklist: FieldChecklist, progress: ChecklistProgress) {
    val fraction = if (progress.total == 0) 0f else progress.complete.toFloat() / progress.total
    Column(Modifier.fillMaxWidth().background(Color(0xFFE4DDC5), RoundedCornerShape(6.dp)).padding(14.dp)) {
        Text(
            if (checklist.kind == FieldChecklistKind.Places) "PLACES TO VISIT" else "SPECIES TO FIND",
            style = MaterialTheme.typography.labelSmall,
            color = TrailText,
        )
        Text(checklist.title, style = MaterialTheme.typography.headlineSmall, color = Ink, modifier = Modifier.padding(top = 1.dp))
        Row(Modifier.fillMaxWidth().padding(top = 5.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("${progress.complete} of ${progress.total} complete", style = MaterialTheme.typography.titleSmall, color = Ink)
            Text("${(fraction * 100).toInt()}%", style = MaterialTheme.typography.labelMedium, color = Moss)
        }
        LinearProgressIndicator(
            progress = { fraction },
            modifier = Modifier.fillMaxWidth().padding(top = 9.dp).height(5.dp),
            color = Moss,
            trackColor = Line,
        )
    }
}

@Composable
private fun ChecklistEntryRow(
    entry: FieldChecklistEntry,
    complete: Boolean,
    onRemove: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 3.dp).background(Paper, RoundedCornerShape(4.dp)).padding(start = 12.dp, end = 4.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (complete) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
            contentDescription = if (complete) "Completed" else "Not completed",
            tint = if (complete) Moss else Line,
            modifier = Modifier.size(22.dp),
        )
        Column(Modifier.weight(1f).padding(start = 10.dp, end = 4.dp)) {
            Text(entry.name, style = MaterialTheme.typography.titleMedium, color = Ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (entry.scientificName.isNotBlank()) {
                Text(
                    entry.scientificName,
                    style = MaterialTheme.typography.bodySmall.copy(fontStyle = FontStyle.Italic),
                    color = InkMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        IconButton(onClick = onRemove, modifier = Modifier.size(38.dp)) {
            Icon(Icons.Rounded.DeleteOutline, "Remove ${entry.name}", tint = InkMuted, modifier = Modifier.size(19.dp))
        }
    }
}

@Composable
private fun NewChecklistDialog(
    onDismiss: () -> Unit,
    onCreate: (String, FieldChecklistKind) -> Unit,
) {
    var title by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf(FieldChecklistKind.Places) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New checklist", color = Ink) },
        text = {
            Column {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Name") },
                    placeholder = { Text(if (kind == FieldChecklistKind.Places) "Favorite trails" else "Snakes") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(4.dp),
                )
                Row(Modifier.fillMaxWidth().padding(top = 13.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FieldChecklistKind.entries.forEach { option ->
                        FilterChip(
                            selected = kind == option,
                            onClick = { kind = option },
                            label = { Text(option.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                labelColor = Moss,
                                selectedContainerColor = Moss,
                                selectedLabelColor = Paper,
                            ),
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onCreate(title, kind) }, enabled = title.isNotBlank()) { Text("Create") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        containerColor = Paper,
    )
}

@Composable
private fun RenameChecklistDialog(
    checklist: FieldChecklist,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var title by remember(checklist.id) { mutableStateOf(checklist.title) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename checklist", color = Ink) },
        text = {
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text("Name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(4.dp),
            )
        },
        confirmButton = { TextButton(onClick = { onSave(title) }, enabled = title.isNotBlank()) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        containerColor = Paper,
    )
}

@Composable
private fun AddChecklistItemsSheet(
    checklist: FieldChecklist,
    locations: List<HikeLocation>,
    locationsLoading: Boolean,
    onDismiss: () -> Unit,
    onAdd: (FieldChecklistEntry) -> Unit,
    onSearchSpecies: suspend (String) -> List<FieldChecklistSpeciesResult>,
) {
    var query by remember(checklist.id) { mutableStateOf("") }
    var speciesSearchResults by remember(checklist.id) { mutableStateOf(emptyList<FieldChecklistSpeciesResult>()) }
    var speciesSearchLoading by remember(checklist.id) { mutableStateOf(false) }
    var speciesSearchError by remember(checklist.id) { mutableStateOf<String?>(null) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val normalizedQuery = query.trim().lowercase(Locale.ROOT)
    val alreadyAdded = checklist.entries
    LaunchedEffect(checklist.id, checklist.kind, normalizedQuery) {
        speciesSearchResults = emptyList()
        speciesSearchError = null
        if (checklist.kind != FieldChecklistKind.Species || normalizedQuery.length < 2) {
            speciesSearchLoading = false
            return@LaunchedEffect
        }
        speciesSearchLoading = true
        try {
            delay(450)
            speciesSearchResults = onSearchSpecies(query.trim())
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            speciesSearchError = "Species search is unavailable. Check your connection and try again."
        } finally {
            speciesSearchLoading = false
        }
    }
    val placeResults = if (checklist.kind == FieldChecklistKind.Places) {
        locations.filter { place ->
            alreadyAdded.none { it.referenceId == place.id } &&
                (normalizedQuery.isBlank() || place.name.lowercase(Locale.ROOT).contains(normalizedQuery))
        }.sortedBy { it.name.lowercase(Locale.ROOT) }.take(80)
    } else {
        emptyList()
    }
    val availableTaxa = speciesSearchResults
        .filter { it.rank in FieldChecklistSpeciesRanks }
        .filterNot { result -> alreadyAdded.any { it.taxonId == result.taxonId } }
        .take(80)

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState, containerColor = Parchment) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            Text("Add ${checklist.kind.label.lowercase(Locale.ROOT)}", style = MaterialTheme.typography.headlineSmall, color = Ink)
            Text(
                if (checklist.kind == FieldChecklistKind.Places) "Choose places from your place library." else "Search iNaturalist taxa, including species you have not logged yet.",
                style = MaterialTheme.typography.bodySmall,
                color = InkMuted,
                modifier = Modifier.padding(top = 2.dp, bottom = 12.dp),
            )
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = Moss) },
                placeholder = { Text(if (checklist.kind == FieldChecklistKind.Places) "Search places" else "Search common or scientific name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(4.dp),
                colors = OutlinedTextFieldDefaults.colors(unfocusedBorderColor = Moss),
            )
            when {
                locationsLoading && checklist.kind == FieldChecklistKind.Places && locations.isEmpty() -> {
                    Row(Modifier.fillMaxWidth().padding(22.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), color = Moss, strokeWidth = 2.dp)
                        Text("Loading your place library…", color = InkMuted, modifier = Modifier.padding(start = 10.dp))
                    }
                }
                speciesSearchLoading && checklist.kind == FieldChecklistKind.Species -> {
                    Row(Modifier.fillMaxWidth().padding(22.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), color = Moss, strokeWidth = 2.dp)
                        Text("Searching species…", color = InkMuted, modifier = Modifier.padding(start = 10.dp))
                    }
                }
                checklist.kind == FieldChecklistKind.Places && placeResults.isEmpty() -> {
                    Text(
                        if (locations.isEmpty()) "No places loaded yet. Choose a state in your place library, then try again." else "No places match that search.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = InkMuted,
                        modifier = Modifier.padding(vertical = 20.dp),
                    )
                }
                checklist.kind == FieldChecklistKind.Species && normalizedQuery.isBlank() -> {
                    Text("Type at least 2 letters to search iNaturalist.", style = MaterialTheme.typography.bodyMedium, color = InkMuted, modifier = Modifier.padding(vertical = 20.dp))
                }
                checklist.kind == FieldChecklistKind.Species && normalizedQuery.length < 2 -> {
                    Text("Add one more letter to search.", style = MaterialTheme.typography.bodyMedium, color = InkMuted, modifier = Modifier.padding(vertical = 20.dp))
                }
                checklist.kind == FieldChecklistKind.Species && speciesSearchError != null -> {
                    Text(speciesSearchError.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = InkMuted, modifier = Modifier.padding(vertical = 20.dp))
                }
                checklist.kind == FieldChecklistKind.Species && availableTaxa.isEmpty() -> {
                    Text("No taxa match that search.", style = MaterialTheme.typography.bodyMedium, color = InkMuted, modifier = Modifier.padding(vertical = 20.dp))
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().height(390.dp),
                        contentPadding = PaddingValues(top = 8.dp, bottom = 18.dp),
                    ) {
                        if (checklist.kind == FieldChecklistKind.Places) {
                            items(placeResults, key = { "place-${it.id}" }) { place ->
                                AddableChecklistRow(
                                    name = place.name,
                                    detail = place.stateCode.orEmpty(),
                                    onAdd = {
                                        onAdd(FieldChecklistEntry(referenceId = place.id, name = place.name))
                                    },
                                )
                            }
                        } else {
                            items(availableTaxa, key = { "taxon-${it.taxonId}" }) { result ->
                                AddableChecklistRow(
                                    name = result.commonName,
                                    detail = result.scientificName,
                                    scientific = true,
                                    onAdd = {
                                        onAdd(
                                            FieldChecklistEntry(
                                                referenceId = "inat:${result.taxonId}",
                                                name = result.commonName,
                                                scientificName = result.scientificName,
                                                taxonId = result.taxonId,
                                            ),
                                        )
                                    },
                                )
                            }
                        }
                    }
                }
            }
            TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End).padding(bottom = 18.dp)) { Text("Done") }
        }
    }
}

@Composable
private fun AddableChecklistRow(
    name: String,
    detail: String,
    scientific: Boolean = false,
    onAdd: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 3.dp).background(Paper, RoundedCornerShape(4.dp)).padding(start = 12.dp, end = 4.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.titleSmall, color = Ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (detail.isNotBlank()) {
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall.copy(fontStyle = if (scientific) FontStyle.Italic else FontStyle.Normal),
                    color = InkMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        IconButton(onClick = onAdd) {
            Icon(Icons.Rounded.Add, "Add $name", tint = Moss)
        }
    }
}
