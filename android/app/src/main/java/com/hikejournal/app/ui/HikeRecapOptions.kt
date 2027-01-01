package com.hikejournal.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.hikejournal.app.ui.theme.InkMuted
import com.hikejournal.app.ui.theme.Parchment

internal data class RecapOptions(val photos: RecapPhotos, val showMap: Boolean, val showWeather: Boolean)

@Composable
internal fun RecapOptionsDialog(
    story: HikeRecap,
    initial: RecapOptions,
    assets: HikeRecapAssets,
    bounds: Modifier,
    onCancel: () -> Unit,
    onDone: (RecapOptions) -> Unit,
) {
    var showMap by remember { mutableStateOf(initial.showMap) }
    var showWeather by remember { mutableStateOf(initial.showWeather) }
    var photos by remember { mutableStateOf(initial.photos) }
    var choosing by remember { mutableStateOf(false) }
    val scroll = rememberScrollState()
    if (choosing) {
        RecapPhotoPicker(photos, bounds, onCancel = { choosing = false }) {
            photos = photos.choose(it)
            choosing = false
        }
        return
    }

    AlertDialog(onDismissRequest = onCancel, title = { Text("Hike Recap options") },
        text = {
            Column(Modifier.verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Your video is a silent portrait MP4. Maps and photos can reveal where you hiked.",
                    style = MaterialTheme.typography.bodySmall)
                RecapSwitch(if (story.mapped) "Include route and hike title" else "Include hike title", showMap) { showMap = it }
                if (story.weather != null) {
                    RecapSwitch("Include trail weather", showWeather) { showWeather = it }
                } else if (!story.hike.isStandalone) {
                    Text("To include weather, add historical weather to the hike first.", style = MaterialTheme.typography.bodySmall)
                }
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
                val count = photos.ids.size
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Photos", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    IconButton({ photos = photos.resize(count - 1) }, enabled = count > 0) {
                        Icon(Icons.Rounded.Remove, "Fewer photos")
                    }
                    Text("$count / $MAX_RECAP_PHOTOS", Modifier.semantics {
                        contentDescription = "$count of $MAX_RECAP_PHOTOS photos selected"
                    }, style = MaterialTheme.typography.labelLarge)
                    IconButton({ photos = photos.resize(count + 1) }, enabled = count < photos.limit) {
                        Icon(Icons.Rounded.Add, "More photos")
                    }
                }
                RecapSwitch("Allow photos without IDs", photos.allowUnidentified) {
                    photos = photos.allowWithoutIds(it)
                }
                if (photos.eligible.isEmpty()) {
                    Text(if (photos.hasUnidentified) "Turn on photos without IDs to choose from this hike."
                        else "No photos available for this hike.", style = MaterialTheme.typography.bodySmall)
                } else {
                    if (count > 0) {
                        Column(Modifier.fillMaxWidth().clickable { choosing = true },
                            verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            photos.selected.chunked(4).forEach { row ->
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    for (stop in row) {
                                        val photo = stop.photo
                                        AsyncImage(
                                            model = assets.photos[photo.id] ?: photo.thumbnailUrl.ifBlank { photo.url },
                                            contentDescription = stop.displayName,
                                            modifier = Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(5.dp)),
                                            contentScale = ContentScale.Crop,
                                        )
                                    }
                                    repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                                }
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton({ photos = photos.shuffle() }, enabled = photos.canShuffle) {
                            Icon(Icons.Rounded.Shuffle, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("Shuffle")
                        }
                        TextButton({ choosing = true }) { Text("Choose photos") }
                    }
                    val total = photos.eligible.size
                    Text(when {
                        count == 0 -> "No photos will play. Add one or choose your own."
                        total == 1 -> "The only available photo is selected."
                        total == count -> "All $count available photos are selected."
                        else -> "Shuffle picks $count at random from $total photos."
                    }, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        dismissButton = { TextButton(onCancel) { Text("Cancel") } },
        confirmButton = { TextButton({ onDone(RecapOptions(photos, showMap, showWeather)) }) { Text("Done") } })
}

@Composable
private fun RecapPhotoPicker(photos: RecapPhotos, bounds: Modifier, onCancel: () -> Unit, onDone: (List<String>) -> Unit) {
    var ids by remember { mutableStateOf(photos.ids) }
    val ordered = remember(ids) { photos.eligible.filter { it.photo.id in ids }.map { it.photo.id } }
    Dialog(onDismissRequest = onCancel, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(bounds, color = Parchment) {
            Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Choose photos", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium)
                    TextButton({ ids = emptyList() }, enabled = ids.isNotEmpty()) { Text("Clear") }
                }
                Text(if (ids.size == MAX_RECAP_PHOTOS) "Remove a photo to choose another."
                    else "Photos play in route order. Unmapped photos play last.",
                    Modifier.padding(bottom = 12.dp), color = InkMuted, style = MaterialTheme.typography.bodySmall)
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(100.dp), modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(vertical = 4.dp),
                ) {
                    itemsIndexed(photos.eligible, key = { _, stop -> stop.photo.id }) { index, stop ->
                        val photo = stop.photo
                        val selected = ordered.indexOf(photo.id).takeIf { it >= 0 }
                        val label = stop.name.ifBlank { "Photo ${index + 1}" }
                        Column {
                            SharePhotoTile(
                                photo = photo,
                                selectionIndex = selected,
                                enabled = selected != null || ids.size < MAX_RECAP_PHOTOS,
                                label = "$label, photo ${index + 1} of ${photos.eligible.size}",
                                imageUrl = photo.thumbnailUrl.ifBlank { photo.url },
                                onClick = { ids = if (selected != null) ids - photo.id else ids + photo.id },
                            )
                            Text(label, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelMedium,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                HorizontalDivider()
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onCancel) { Text("Cancel") }
                    Spacer(Modifier.weight(1f))
                    Button({ onDone(ids) }) { Text("Use ${ids.size} ${plural(ids.size, "photo")}") }
                }
            }
        }
    }
}

@Composable
private fun RecapSwitch(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = change),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked, onCheckedChange = null)
    }
}
