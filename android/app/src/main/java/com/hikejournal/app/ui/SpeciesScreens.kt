@file:OptIn(
    androidx.compose.foundation.ExperimentalFoundationApi::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
    androidx.compose.material3.ExperimentalMaterial3Api::class,
)

package com.hikejournal.app.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.core.content.ContextCompat
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.hikejournal.app.data.Encounter
import com.hikejournal.app.data.DiscoveryArea
import com.hikejournal.app.data.DiscoveryTaxon
import com.hikejournal.app.data.FieldQuest
import com.hikejournal.app.data.BlindSpotSuggestion
import com.hikejournal.app.data.BlindSpotsSnapshot
import com.hikejournal.app.data.FieldChecklist
import com.hikejournal.app.data.InatUpdateItem
import com.hikejournal.app.data.InatUpdateJob
import com.hikejournal.app.data.FieldChecklistKind
import com.hikejournal.app.data.FieldChecklistSpeciesResult
import com.hikejournal.app.data.Hike
import com.hikejournal.app.data.HikeLocation
import com.hikejournal.app.data.NearbySpecies
import com.hikejournal.app.data.ObservationTypeFilter
import com.hikejournal.app.data.Photo
import com.hikejournal.app.data.QuestSightingsMap
import com.hikejournal.app.data.SpeciesRecord
import com.hikejournal.app.data.currentEdibility
import com.hikejournal.app.data.currentEdibilityReferences
import com.hikejournal.app.data.EdibilityReference
import com.hikejournal.app.data.FoodUseIndicator
import com.hikejournal.app.data.filterSpeciesByFoodUse
import com.hikejournal.app.data.showsEdibilityReference
import com.hikejournal.app.data.currentEdibilityByTaxon
import com.hikejournal.app.data.hasExpiredEdibility
import com.hikejournal.app.data.SpeciesJumpTarget
import com.hikejournal.app.data.SpeciesSort
import com.hikejournal.app.data.filterDiscoveryAreas
import com.hikejournal.app.data.filterSpeciesBySearch
import com.hikejournal.app.data.filterSpeciesByObservationType
import com.hikejournal.app.data.sortSpeciesRecords
import com.hikejournal.app.data.speciesJumpTargets
import com.hikejournal.app.ui.theme.Ink
import com.hikejournal.app.ui.theme.InkMuted
import com.hikejournal.app.ui.theme.Line
import com.hikejournal.app.ui.theme.Moss
import com.hikejournal.app.ui.theme.Paper
import com.hikejournal.app.ui.theme.Parchment
import com.hikejournal.app.ui.theme.Trail
import com.hikejournal.app.ui.theme.TrailText
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.launch

private enum class SpeciesMode(val label: String) {
    Collection("Collection"),
    Nearby("Nearby"),
    Quests("Field Quests"),
    Checklists("Checklists"),
}

private const val QuestFocusLimit = 10
private const val StandardNearbyLimit = 50
private const val ExpandedNearbyLimit = 100
// Header, tabs, outing filter, life filter, search, and index title precede the rows.
private const val CollectionFirstSpeciesItem = 6

data class SpeciesCollectionPreferences(
    val query: String = "",
    val sort: SpeciesSort = SpeciesSort.Alphabetical,
    val selectedHikeId: String? = null,
    val observationType: ObservationTypeFilter = ObservationTypeFilter.All,
)

@Composable
fun SpeciesIndexScreen(
    species: List<SpeciesRecord>,
    hikes: List<Hike>,
    locations: List<HikeLocation>,
    locationsLoading: Boolean,
    fieldChecklists: List<FieldChecklist>,
    unassignedFieldChecklists: List<FieldChecklist>,
    unassignedChecklistNeedsReview: Boolean,
    discoveryAreas: List<DiscoveryArea>,
    nearbySpecies: NearbySpecies?,
    quests: List<FieldQuest>,
    questMapQuest: FieldQuest?,
    questMapTaxon: DiscoveryTaxon?,
    questSightingsMap: QuestSightingsMap?,
    initialNearbyAreaName: String?,
    loading: Boolean,
    refreshing: Boolean = false,
    discoveryLoading: Boolean,
    savingQuest: Boolean,
    offline: Boolean,
    discoveryNotice: String?,
    questMapLoading: Boolean,
    questMapNotice: String?,
    onRefresh: () -> Unit,
    onRefreshDiscovery: () -> Unit,
    onOpenDiscovery: () -> Unit,
    onOpenChecklists: () -> Unit,
    onCreateChecklist: (String, FieldChecklistKind) -> FieldChecklist?,
    onUpdateChecklist: (FieldChecklist) -> Unit,
    onDeleteChecklist: (String) -> Unit,
    onAdoptUnassignedChecklists: () -> Unit,
    searchChecklistSpecies: suspend (String) -> List<FieldChecklistSpeciesResult>,
    onLoadNearby: (String?, String, Int, List<String>, Double?, Double?, Int) -> Unit,
    onSaveQuest: (String, String?, List<Long>, (FieldQuest) -> Unit) -> Unit,
    onSaveQuestFocus: (FieldQuest, List<Long>) -> Unit,
    onRenameQuest: (FieldQuest, String) -> Unit,
    onArchiveQuest: (FieldQuest) -> Unit,
    onDeleteQuest: (FieldQuest) -> Unit,
    onOpenNearbyMap: (NearbySpecies, DiscoveryTaxon) -> Unit,
    onOpenQuestMap: (FieldQuest, DiscoveryTaxon) -> Unit,
    onRefreshQuestMap: () -> Unit,
    onCloseQuestMap: () -> Unit,
    onInitialAreaConsumed: () -> Unit,
    collectionPreferences: SpeciesCollectionPreferences,
    onCollectionPreferencesChange: (SpeciesCollectionPreferences) -> Unit,
    loadSpeciesForComparison: suspend (String, Boolean) -> SpeciesRecord,
    onOpenSpecies: (String, List<SpeciesRecord>, String) -> Unit,
    inatUpdateJob: InatUpdateJob? = null,
    inatUpdateLoading: Boolean = false,
    pendingInatDecisionCount: Int = 0,
    onStartInatUpdateCheck: () -> Unit = {},
    onContinueInatUpdateCheck: () -> Unit = {},
    onDecideInatUpdate: (InatUpdateItem, String) -> Unit = { _, _ -> },
    onDecideInatUpdateBatch: (List<InatUpdateItem>) -> Unit = {},
    onConnectInat: () -> Unit = {},
    blindSpotsSnapshot: BlindSpotsSnapshot = BlindSpotsSnapshot(),
    blindSpotsLoading: Boolean = false,
    pendingBlindSpotOperationCount: Int = 0,
    onLoadBlindSpots: () -> Unit = {},
    onRefreshBlindSpots: () -> Unit = {},
    onBlindSpotAction: (BlindSpotSuggestion, String, String?) -> Unit = { _, _, _ -> },
    onPhotoViewReview: (String, Boolean, List<String>) -> Unit = { _, _, _ -> },
    onCreateResearchQuestion: (String, String) -> Unit = { _, _ -> },
) {
    var mode by remember { mutableStateOf(SpeciesMode.Collection) }
    var speciesSortOpen by remember { mutableStateOf(false) }
    var speciesJumpOpen by remember { mutableStateOf(false) }
    var filterOpen by remember { mutableStateOf(false) }
    var observationTypeFilterOpen by remember { mutableStateOf(false) }
    var filterFoodUse by rememberSaveable { mutableStateOf(false) }
    val edibilityDataset = rememberEdibilityDatasetVersion()
    val foodReferenceEnabled = species.any { it.showsEdibilityReference(edibilityDataset) }
    val documentedFoodUsesOnly = foodReferenceEnabled && filterFoodUse
    var areaSearch by remember { mutableStateOf("") }
    var selectedAreaId by remember { mutableStateOf<String?>(null) }
    var targetDate by remember { mutableStateOf(LocalDate.now().toString()) }
    var radiusKm by remember { mutableIntStateOf(10) }
    var iconicTaxa by remember { mutableStateOf(emptyList<String>()) }
    var nearbyLifeFilterOpen by remember { mutableStateOf(false) }
    var focusTaxonIds by remember { mutableStateOf(emptyList<Long>()) }
    var linkedQuestHikeId by remember { mutableStateOf<String?>(null) }
    var selectedQuestId by remember { mutableStateOf<String?>(null) }
    var showArchivedQuests by remember { mutableStateOf(false) }
    var locationNotice by remember { mutableStateOf<String?>(null) }
    var editingQuestId by remember { mutableStateOf<String?>(null) }
    var previewTaxon by remember { mutableStateOf<DiscoveryTaxon?>(null) }
    var pendingDeleteQuest by remember { mutableStateOf<FieldQuest?>(null) }
    var renamingQuest by remember { mutableStateOf<FieldQuest?>(null) }
    var questNameDraft by remember { mutableStateOf("") }
    var nearbyResultLimit by remember { mutableIntStateOf(StandardNearbyLimit) }
    var comparisonKeys by rememberSaveable { mutableStateOf<List<String>?>(null) }
    var comparisonOpen by rememberSaveable { mutableStateOf(false) }
    var inatUpdatesOpen by rememberSaveable { mutableStateOf(false) }
    var blindSpotsOpen by rememberSaveable { mutableStateOf(false) }
    val query = collectionPreferences.query
    val speciesSort = collectionPreferences.sort
    val selectedHikeId = collectionPreferences.selectedHikeId
    val observationType = collectionPreferences.observationType
    val context = LocalContext.current
    val selectedArea = discoveryAreas.firstOrNull { it.id == selectedAreaId }
    val visibleAreas = filterDiscoveryAreas(discoveryAreas, areaSearch)
    val visibleQuests = quests.filter { (it.status == "archived") == showArchivedQuests }
    val selectedQuest = visibleQuests.firstOrNull { it.id == selectedQuestId }
        ?: visibleQuests.singleOrNull()
    if (questMapQuest != null && questMapTaxon != null) {
        QuestSightingsMapScreen(
            quest = questMapQuest,
            taxon = questMapTaxon,
            mapData = questSightingsMap,
            loading = questMapLoading,
            notice = questMapNotice,
            onBack = onCloseQuestMap,
            onRefresh = onRefreshQuestMap,
        )
        return
    }
    if (inatUpdatesOpen) {
        InatUpdatesDialog(
            job = inatUpdateJob,
            loading = inatUpdateLoading,
            pendingDecisionCount = pendingInatDecisionCount,
            onStart = onStartInatUpdateCheck,
            onContinue = onContinueInatUpdateCheck,
            onDecision = onDecideInatUpdate,
            onDecisionBatch = onDecideInatUpdateBatch,
            onConnect = onConnectInat,
            onDismiss = { inatUpdatesOpen = false },
        )
    }
    if (blindSpotsOpen) {
        BlindSpotsDialog(
            snapshot = blindSpotsSnapshot,
            loading = blindSpotsLoading,
            pendingCount = pendingBlindSpotOperationCount,
            onRefresh = onRefreshBlindSpots,
            onAction = onBlindSpotAction,
            onPhotoReview = onPhotoViewReview,
            onCreateQuestion = onCreateResearchQuestion,
            onDismiss = { blindSpotsOpen = false },
        )
    }
    LaunchedEffect(nearbySpecies) {
        val availableIds = nearbySpecies?.taxa?.mapTo(mutableSetOf()) { it.taxonId }.orEmpty()
        focusTaxonIds = focusTaxonIds.filter { it in availableIds }
        nearbyResultLimit = nearbySpecies?.resultLimit ?: StandardNearbyLimit
    }
    LaunchedEffect(mode) {
        if (mode == SpeciesMode.Nearby || mode == SpeciesMode.Quests) onOpenDiscovery()
    }
    LaunchedEffect(initialNearbyAreaName, discoveryAreas) {
        if (initialNearbyAreaName != null) {
            mode = SpeciesMode.Nearby
            areaSearch = initialNearbyAreaName
            selectedAreaId = discoveryAreas.firstOrNull {
                it.name.equals(initialNearbyAreaName, ignoreCase = true)
            }?.id
            if (initialNearbyAreaName.isBlank() || discoveryAreas.isNotEmpty()) {
                onInitialAreaConsumed()
            }
        }
    }
    val locationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        if (result.values.any { it }) {
            requestOneShotLocation(
                context = context,
                onLocation = { location ->
                    locationNotice = null
                    onLoadNearby(
                        null,
                        targetDate,
                        radiusKm,
                        iconicTaxa,
                        location.latitude,
                        location.longitude,
                        nearbyResultLimit,
                    )
                },
                onUnavailable = { locationNotice = "A current location was not available. Choose a saved trail instead." },
            )
        } else {
            locationNotice = "Location access was declined. You can still choose any saved trail."
        }
    }
    val scopedSpecies = species.mapNotNull { record ->
        if (selectedHikeId == null) {
            record
        } else {
            record.hikeEncounterCounts[selectedHikeId]?.let { encounterCount ->
                record.copy(
                    encounterCount = encounterCount,
                    hikeCount = 1,
                    coverUrl = record.hikeCoverUrls[selectedHikeId] ?: record.coverUrl,
                    latestSeen = record.hikeLatestSeen[selectedHikeId] ?: record.latestSeen,
                )
            }
        }
    }
    val typeScopedSpecies = filterSpeciesByFoodUse(
        filterSpeciesByObservationType(scopedSpecies, observationType),
        documentedFoodUsesOnly,
        edibilityDataset,
    )
    val filtered = filterSpeciesBySearch(typeScopedSpecies, query)
        .let { items -> sortSpeciesRecords(items, speciesSort) }
    val jumpTargets = speciesJumpTargets(filtered, speciesSort)
    val jumpTopInset = WindowInsets.statusBars.getTop(LocalDensity.current)
    val browseContext = buildList {
        hikes.firstOrNull { it.id == selectedHikeId }?.title?.let(::add)
        if (observationType != ObservationTypeFilter.All) add(observationType.label)
        if (documentedFoodUsesOnly) add("Edible")
        if (query.isNotBlank()) add("\u201c$query\u201d")
        add(speciesSort.label)
    }.joinToString(" \u00b7 ")
    val encounterCount = typeScopedSpecies.sumOf { it.encounterCount }
    val headerCount = when (mode) {
        SpeciesMode.Collection -> String.format(
            Locale.US,
            "%,d species · %,d encounters",
            typeScopedSpecies.size,
            encounterCount,
        )
        SpeciesMode.Nearby -> nearbySpecies?.let {
            "${it.progress.collectedCount} of ${it.progress.totalCount} collected"
        } ?: "Seasonal field list"
        SpeciesMode.Quests -> "${visibleQuests.size} ${if (showArchivedQuests) "archived" else "active"} quests"
        SpeciesMode.Checklists -> "${fieldChecklists.size} saved ${if (fieldChecklists.size == 1) "checklist" else "checklists"}"
    }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val selecting = mode == SpeciesMode.Collection && comparisonKeys != null
    val comparisonSpecies = comparisonKeys.orEmpty().mapNotNull { key -> species.firstOrNull { it.key == key } }
    val selectedKeys = comparisonSpecies.map(SpeciesRecord::key)
    val keyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    fun cancelComparison() {
        comparisonKeys = null
        comparisonOpen = false
    }
    BackHandler(enabled = selecting, onBack = ::cancelComparison)
    if (selecting && comparisonOpen && comparisonSpecies.size == 2) {
        SpeciesComparisonDialog(
            first = comparisonSpecies[0],
            second = comparisonSpecies[1],
            edibilityDataset = edibilityDataset,
            loadSpecies = loadSpeciesForComparison,
            onBack = { comparisonOpen = false },
        )
    }
    LaunchedEffect(comparisonSpecies.size) {
        if (comparisonSpecies.size < 2) comparisonOpen = false
    }

    Column(Modifier.fillMaxSize().background(Parchment).then(if (selecting) Modifier.imePadding() else Modifier)) {
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            state = listState,
            contentPadding = PaddingValues(bottom = if (selecting) 12.dp else 104.dp),
        ) {
        item {
            BrandScreenHeader(
                title = when (mode) {
                    SpeciesMode.Collection -> "Field Guide"
                    SpeciesMode.Nearby -> "Nearby Field List"
                    SpeciesMode.Quests -> "Field Quests"
                    SpeciesMode.Checklists -> "Field Checklists"
                },
                detail = headerCount + if (offline) " · offline" else "",
                actions = {
                    if (mode != SpeciesMode.Checklists) {
                        IconButton(
                            onClick = { if (mode == SpeciesMode.Collection) onRefresh() else onRefreshDiscovery() },
                            enabled = !loading && !refreshing && !discoveryLoading,
                        ) {
                            if (loading || refreshing || discoveryLoading) CircularProgressIndicator(Modifier.size(20.dp), color = Paper, strokeWidth = 2.dp)
                            else Icon(Icons.Rounded.Refresh, "Refresh species", tint = Paper)
                        }
                    }
                },
            )
        }
        item {
            SpeciesModeTabs(
                mode = mode,
                onMode = {
                    if (it == SpeciesMode.Quests && mode != SpeciesMode.Quests) selectedQuestId = null
                    if (it == SpeciesMode.Checklists && mode != SpeciesMode.Checklists) onOpenChecklists()
                    mode = it
                },
            )
        }
        if (mode == SpeciesMode.Collection) {
            item {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(onClick = { inatUpdatesOpen = true }, modifier = Modifier.weight(1.2f)) {
                            Icon(Icons.Rounded.CloudSync, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                if (pendingInatDecisionCount > 0) "iNaturalist · $pendingInatDecisionCount pending" else "iNaturalist updates",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        TextButton(
                            onClick = {
                                blindSpotsOpen = true
                                onLoadBlindSpots()
                            },
                            modifier = Modifier.weight(0.8f),
                        ) {
                            Text("Blind spots", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    inatUpdateJob
                        ?.takeIf { it.status == "complete" }
                        ?.lastSuccessfulCheckAt
                        ?.takeIf { it.isNotBlank() && it != "null" }
                        ?.let { checkedAt ->
                            Text(
                                "Checked ${checkedAt.take(10)}",
                                modifier = Modifier.fillMaxWidth().padding(start = 12.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = InkMuted,
                            )
                    }
                }
            }
        }
        if (!discoveryNotice.isNullOrBlank() && mode != SpeciesMode.Collection && mode != SpeciesMode.Checklists) {
            item {
                Text(
                    discoveryNotice,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TrailText,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
                )
            }
        }
        when (mode) {
        SpeciesMode.Collection -> {
        item {
            HikeFilterControl(
                hikes = hikes,
                selectedHikeId = selectedHikeId,
                onClick = { filterOpen = true },
            )
        }
        item {
            ObservationTypeFilterControl(
                selectedType = observationType,
                matchingCount = typeScopedSpecies.size,
                onClick = { observationTypeFilterOpen = true },
            )
        }
        if (foodReferenceEnabled) {
            item {
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp)) {
                    FilterChip(
                        selected = documentedFoodUsesOnly,
                        onClick = { filterFoodUse = !filterFoodUse },
                        label = { Text("Edible") },
                        leadingIcon = {
                            Icon(
                                if (documentedFoodUsesOnly) Icons.Rounded.Check else Icons.AutoMirrored.Rounded.MenuBook,
                                contentDescription = null,
                                modifier = Modifier.size(17.dp),
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            labelColor = Moss,
                            iconColor = Moss,
                            selectedContainerColor = Moss,
                            selectedLabelColor = Paper,
                            selectedLeadingIconColor = Paper,
                        ),
                    )
                    AnimatedVisibility(documentedFoodUsesOnly) {
                        Text(
                            "Includes documented food use and plants with toxic parts.",
                            color = InkMuted,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
        item {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 15.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = {
                        onCollectionPreferencesChange(collectionPreferences.copy(query = it))
                    },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("Search name or description") },
                    colors = OutlinedTextFieldDefaults.colors(unfocusedBorderColor = Moss),
                    singleLine = true,
                    shape = RoundedCornerShape(4.dp),
                )
                if (!selecting && species.size >= 2) {
                    TextButton(onClick = {
                        focusManager.clearFocus()
                        comparisonKeys = emptyList()
                    }) {
                        Text("Compare", color = Moss)
                    }
                }
            }
        }
        item {
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (jumpTargets.size > 1) {
                    TextButton(
                        onClick = { speciesJumpOpen = true },
                        contentPadding = PaddingValues(0.dp),
                    ) {
                        Text("Jump to…", style = MaterialTheme.typography.labelMedium, color = TrailText)
                        Icon(Icons.Rounded.KeyboardArrowDown, null, Modifier.size(18.dp), tint = TrailText)
                    }
                } else {
                    Text("SPECIES INDEX", style = MaterialTheme.typography.labelMedium, color = TrailText)
                }
                TextButton(onClick = { speciesSortOpen = true }) {
                    Text(speciesSort.label)
                    Spacer(Modifier.width(2.dp))
                    Icon(
                        Icons.Rounded.KeyboardArrowDown,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
        if (loading && species.isEmpty()) {
            item {
                Column(Modifier.fillMaxWidth().padding(vertical = 90.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = Moss, strokeWidth = 2.dp)
                    Text("Pressing the field guide…", style = MaterialTheme.typography.bodyMedium, color = InkMuted, modifier = Modifier.padding(top = 14.dp))
                }
            }
        } else if (filtered.isEmpty()) {
            item {
                Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        when {
                            documentedFoodUsesOnly -> "No matching food-use records"
                            query.isNotBlank() -> "No species match"
                            observationType != ObservationTypeFilter.All -> "No ${observationType.label.lowercase()} yet"
                            else -> "No confirmed species"
                        },
                        style = MaterialTheme.typography.headlineMedium,
                        color = Ink,
                    )
                    Text(
                        when {
                            documentedFoodUsesOnly -> "Turn off Edible to see other species."
                            query.isNotBlank() -> "Try a common name, scientific name, or Wikipedia description."
                            observationType != ObservationTypeFilter.All -> "Choose another observation type to widen the field guide."
                            selectedHikeId != null -> "This outing has no confirmed encounters yet."
                            else -> "Confirmed observations will appear here after review."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = InkMuted,
                    )
                }
            }
        } else {
            items(filtered, key = { it.key }) { record ->
                val selected = record.key in selectedKeys
                SpeciesIndexRow(
                    record = record,
                    references = if (record.showsEdibilityReference(edibilityDataset)) {
                        record.currentEdibilityReferences(edibilityDataset)
                    } else {
                        emptyList()
                    },
                    selectedForComparison = selected.takeIf { selecting },
                    comparisonSelectionEnabled = selectedKeys.size < 2 || selected,
                    onClick = {
                        if (selecting) {
                            comparisonKeys = if (selected) {
                                selectedKeys - record.key
                            } else {
                                (selectedKeys + record.key).take(2)
                            }
                        } else {
                            onOpenSpecies(record.key, filtered, browseContext)
                        }
                    },
                )
            }
            item(key = "collection-back-to-top") {
                FieldBackToTop {
                    scope.launch { listState.animateScrollToItem(0) }
                }
            }
        }
        }
        SpeciesMode.Nearby -> {
            item {
                NearbyControls(
                    areas = visibleAreas,
                    areaSearch = areaSearch,
                    selectedArea = selectedArea,
                    targetDate = targetDate,
                    radiusKm = radiusKm,
                    iconicTaxa = iconicTaxa,
                    locationNotice = locationNotice,
                    loading = discoveryLoading,
                    onAreaSearch = {
                        areaSearch = it
                        if (selectedArea?.name != it) selectedAreaId = null
                    },
                    onArea = {
                        selectedAreaId = it.id
                        areaSearch = it.name
                    },
                    onDate = { targetDate = it },
                    onRadius = { radiusKm = when (radiusKm) { 5 -> 10; 10 -> 25; else -> 5 } },
                    onGroup = { nearbyLifeFilterOpen = true },
                    onExplore = {
                        selectedArea?.let {
                            nearbyResultLimit = StandardNearbyLimit
                            onLoadNearby(
                                it.id,
                                targetDate,
                                radiusKm,
                                iconicTaxa,
                                null,
                                null,
                                StandardNearbyLimit,
                            )
                        }
                    },
                    onUseLocation = {
                        val hasPermission = ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.ACCESS_COARSE_LOCATION,
                        ) == PackageManager.PERMISSION_GRANTED
                        if (hasPermission) {
                            requestOneShotLocation(
                                context,
                                onLocation = { location ->
                                    locationNotice = null
                                    nearbyResultLimit = StandardNearbyLimit
                                    onLoadNearby(
                                        null,
                                        targetDate,
                                        radiusKm,
                                        iconicTaxa,
                                        location.latitude,
                                        location.longitude,
                                        StandardNearbyLimit,
                                    )
                                },
                                onUnavailable = { locationNotice = "A current location was not available. Choose a saved trail instead." },
                            )
                        } else {
                            locationPermission.launch(
                                arrayOf(
                                    Manifest.permission.ACCESS_COARSE_LOCATION,
                                    Manifest.permission.ACCESS_FINE_LOCATION,
                                ),
                            )
                        }
                    },
                )
            }
            nearbySpecies?.let { nearby ->
                item {
                    DiscoveryProgressHeader(
                        progress = nearby.progress.collectedCount,
                        total = nearby.progress.totalCount,
                        label = "${nearby.areaName} · ${nearby.periodLabel}",
                        detail = nearby.sourceGuidance,
                    )
                }
                if (nearby.dataDensity == "sparse" && nearby.dataDensityMessage.isNotBlank()) {
                    item {
                        Text(
                            nearby.dataDensityMessage,
                            style = MaterialTheme.typography.bodyMedium,
                            color = TrailText,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                        )
                    }
                }
                if (
                    nearby.resultLimit == StandardNearbyLimit &&
                    nearby.progress.totalCount == StandardNearbyLimit &&
                    nearby.progress.collectedCount == StandardNearbyLimit
                ) {
                    item {
                        Column(
                            Modifier.fillMaxWidth().background(Color(0xFFE4DDC5))
                                .padding(horizontal = 20.dp, vertical = 14.dp),
                        ) {
                            Text(
                                "FIELD LIST COMPLETE",
                                style = MaterialTheme.typography.labelSmall,
                                color = TrailText,
                            )
                            Text(
                                "You found all 50. Open the next 50 nearby species?",
                                style = MaterialTheme.typography.titleLarge,
                                color = Ink,
                            )
                            TextButton(
                                onClick = {
                                    nearbyResultLimit = ExpandedNearbyLimit
                                    onLoadNearby(
                                        nearby.areaId.takeIf { it.isNotBlank() },
                                        nearby.targetDate,
                                        nearby.radiusKm,
                                        iconicTaxaForFilter(nearby.iconicTaxon),
                                        nearby.latitude,
                                        nearby.longitude,
                                        ExpandedNearbyLimit,
                                    )
                                },
                                enabled = !discoveryLoading,
                            ) {
                                Text("Expand to 100 species")
                            }
                        }
                    }
                }
                item {
                    QuestTargetStrip(
                        selectedCount = focusTaxonIds.size,
                        pending = false,
                    )
                }
                item {
                    val linkedHike = hikes.firstOrNull { it.id == linkedQuestHikeId }
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(
                            onClick = {
                                val choices = listOf<String?>(null) + hikes.map { it.id }
                                linkedQuestHikeId = choices[(choices.indexOf(linkedQuestHikeId) + 1).mod(choices.size)]
                            },
                        ) {
                            Text(linkedHike?.let { "Linked to ${it.title}" } ?: "Link an outing")
                        }
                    }
                }
                item {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "${focusTaxonIds.size} OF $QuestFocusLimit QUEST TARGETS",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (focusTaxonIds.isNotEmpty()) Trail else TrailText,
                        )
                        Button(
                            onClick = {
                                onSaveQuest(
                                    "${nearby.areaName} · ${nearby.periodLabel}",
                                    linkedQuestHikeId,
                                    focusTaxonIds,
                                    { quest ->
                                        mode = SpeciesMode.Quests
                                        selectedQuestId = quest.id
                                        editingQuestId = null
                                        focusTaxonIds = emptyList()
                                    },
                                )
                            },
                            enabled = !savingQuest && nearby.areaId.isNotBlank() && focusTaxonIds.isNotEmpty(),
                            shape = RoundedCornerShape(4.dp),
                        ) {
                            Text(
                                when {
                                    savingQuest -> "Saving…"
                                    focusTaxonIds.isEmpty() -> questTargetPrompt(focusTaxonIds.size)
                                    else -> "Save quest"
                                },
                            )
                        }
                    }
                }
                items(nearby.taxa, key = { "nearby-${it.taxonId}" }) { taxon ->
                    DiscoverySpeciesRow(
                        taxon = taxon,
                        focusOrder = focusTaxonIds.indexOf(taxon.taxonId)
                            .takeIf { it >= 0 }
                            ?.plus(1),
                        onToggleFocus = {
                            focusTaxonIds = toggleFocus(focusTaxonIds, taxon.taxonId)
                        },
                        onPreview = { previewTaxon = taxon },
                        selectionEnabled = focusTaxonIds.size < QuestFocusLimit || taxon.taxonId in focusTaxonIds,
                    )
                }
            } ?: item {
                DiscoveryEmpty(
                    if (discoveryLoading) "Gathering the local field list…"
                    else "Choose a saved trail or use your current area to begin.",
                )
            }
        }
        SpeciesMode.Quests -> {
            item {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (selectedQuest == null) "CHOOSE A FIELD QUEST" else selectedQuest.title.uppercase(Locale.US),
                        style = MaterialTheme.typography.labelSmall,
                        color = TrailText,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = {
                            showArchivedQuests = !showArchivedQuests
                            selectedQuestId = null
                        },
                    ) {
                        Text(if (showArchivedQuests) "Show active" else "Show archive")
                    }
                }
            }
            if (visibleQuests.size > 1 && selectedQuest == null) {
                items(visibleQuests, key = { "quest-tile-${it.id}" }) { quest ->
                    QuestTile(
                        quest = quest,
                        onOpen = {
                            editingQuestId = null
                            selectedQuestId = quest.id
                        },
                    )
                }
            } else if (selectedQuest != null) {
                val quest = selectedQuest
                val focusedTaxa = quest.taxa.filter { it.focusOrder != null }.sortedBy { it.focusOrder }
                val foundTargets = focusedTaxa.count { it.collected }
                val editingTargets = editingQuestId == quest.id
                if (visibleQuests.size > 1) {
                    item {
                        TextButton(
                            onClick = {
                                editingQuestId = null
                                selectedQuestId = null
                            },
                            modifier = Modifier.padding(horizontal = 8.dp),
                        ) {
                            Icon(
                                Icons.AutoMirrored.Rounded.ArrowBack,
                                null,
                                modifier = Modifier.size(17.dp),
                            )
                            Text("All quests", modifier = Modifier.padding(start = 5.dp))
                        }
                    }
                }
                item {
                    DiscoveryProgressHeader(
                        progress = foundTargets,
                        total = focusedTaxa.size,
                        label = "${quest.areaName} · ${quest.periodLabel}",
                        detail = if (quest.pendingFocusSync) {
                            "Target changes are queued for sync."
                        } else {
                            "This quest follows your chosen species."
                        },
                        noun = "found",
                    )
                }
                item {
                    QuestTargetStrip(
                        selectedCount = focusedTaxa.size,
                        pending = quest.pendingFocusSync,
                    )
                }
                item {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                if (editingTargets) "CHOOSE 1–10 TARGETS" else "YOUR QUEST TARGETS",
                                style = MaterialTheme.typography.labelSmall,
                                color = TrailText,
                            )
                            TextButton(onClick = {
                                editingQuestId = if (editingTargets) null else quest.id
                            }, enabled = !editingTargets || focusedTaxa.isNotEmpty()) {
                                Text(
                                    when {
                                        !editingTargets -> "Change targets"
                                        focusedTaxa.isNotEmpty() -> "Done"
                                        else -> questTargetPrompt(focusedTaxa.size)
                                    },
                                )
                            }
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            TextButton(onClick = {
                                renamingQuest = quest
                                questNameDraft = quest.title
                            }) {
                                Icon(Icons.Rounded.Edit, null, modifier = Modifier.size(16.dp))
                                Text("Rename", modifier = Modifier.padding(start = 4.dp))
                            }
                            TextButton(onClick = { onArchiveQuest(quest) }) {
                                Text(if (quest.status == "archived") "Restore" else "Archive")
                            }
                            TextButton(onClick = { pendingDeleteQuest = quest }) {
                                Text("Delete", color = Color(0xFF8F3D32))
                            }
                        }
                    }
                }
                val displayedTaxa = if (editingTargets) quest.taxa else focusedTaxa
                items(displayedTaxa, key = { "quest-${quest.id}-${it.taxonId}" }) { taxon ->
                    val focusOrder = focusedTaxa.indexOfFirst { it.taxonId == taxon.taxonId }
                        .takeIf { it >= 0 }
                        ?.plus(1)
                    DiscoverySpeciesRow(
                        taxon = taxon,
                        focusOrder = focusOrder,
                        onToggleFocus = if (editingTargets) {
                            {
                                val updated = toggleFocus(
                                    focusedTaxa.map { it.taxonId },
                                    taxon.taxonId,
                                )
                                if (updated.isNotEmpty()) onSaveQuestFocus(quest, updated)
                            }
                        } else {
                            null
                        },
                        onPreview = { previewTaxon = taxon },
                        selectionEnabled = when {
                            focusOrder != null && focusedTaxa.size == 1 -> false
                            focusOrder != null -> true
                            else -> focusedTaxa.size < QuestFocusLimit
                        },
                    )
                }
                if (focusedTaxa.isEmpty() && !editingTargets) {
                    item {
                        DiscoveryEmpty("Choose at least one target to make this Field Quest actionable.")
                    }
                }
            } else {
                item {
                DiscoveryEmpty(
                    if (discoveryLoading) "Opening saved field quests…"
                    else if (showArchivedQuests) "No archived quests." else "Save a nearby field list to make your first quest.",
                )
                }
            }
        }
        SpeciesMode.Checklists -> {
            item {
                FieldChecklistsContent(
                    checklists = fieldChecklists,
                    unassignedChecklists = unassignedFieldChecklists,
                    unassignedNeedsReview = unassignedChecklistNeedsReview,
                    locations = locations,
                    species = species,
                    hikes = hikes,
                    locationsLoading = locationsLoading,
                    onLoadLocations = onOpenChecklists,
                    onCreate = onCreateChecklist,
                    onUpdate = onUpdateChecklist,
                    onDelete = onDeleteChecklist,
                    onAdoptUnassigned = onAdoptUnassignedChecklists,
                    onSearchSpecies = searchChecklistSpecies,
                )
            }
        }
        }
        }
        AnimatedVisibility(visible = selecting) {
            SpeciesComparisonControls(
                selected = comparisonSpecies,
                onRemove = { comparisonKeys = selectedKeys - it },
                onCancel = ::cancelComparison,
                onCompare = {
                    focusManager.clearFocus()
                    comparisonOpen = true
                },
                modifier = Modifier.navigationBarsPadding()
                    .padding(bottom = if (keyboardOpen) 0.dp else FixedTopNavigationHeight),
            )
        }
    }

    if (speciesJumpOpen && jumpTargets.size > 1) {
        SpeciesJumpSheet(
            targets = jumpTargets,
            sort = speciesSort,
            onJump = { speciesIndex ->
                speciesJumpOpen = false
                scope.launch {
                    listState.scrollToItem(CollectionFirstSpeciesItem + speciesIndex, -jumpTopInset)
                }
            },
            onDismiss = { speciesJumpOpen = false },
        )
    }

    if (filterOpen) {
        HikeFilterSheet(
            hikes = hikes,
            selectedHikeId = selectedHikeId,
            onSelect = {
                onCollectionPreferencesChange(collectionPreferences.copy(selectedHikeId = it))
                filterOpen = false
            },
            onDismiss = { filterOpen = false },
        )
    }
    if (observationTypeFilterOpen) {
        ObservationTypeFilterSheet(
            selectedType = observationType,
            onSelect = {
                onCollectionPreferencesChange(collectionPreferences.copy(observationType = it))
                observationTypeFilterOpen = false
            },
            onDismiss = { observationTypeFilterOpen = false },
        )
    }
    if (speciesSortOpen) {
        SpeciesSortSheet(
            selectedSort = speciesSort,
            onSelect = {
                onCollectionPreferencesChange(collectionPreferences.copy(sort = it))
                speciesSortOpen = false
            },
            onDismiss = { speciesSortOpen = false },
        )
    }
    if (nearbyLifeFilterOpen) {
        NearbyLifeFilterSheet(
            selectedGroups = iconicTaxa,
            onApply = {
                iconicTaxa = it
                nearbyLifeFilterOpen = false
            },
            onDismiss = { nearbyLifeFilterOpen = false },
        )
    }
    previewTaxon?.let { taxon ->
        val mapQuest = selectedQuest?.takeIf { quest ->
            mode == SpeciesMode.Quests && quest.taxa.any { it.taxonId == taxon.taxonId }
        }
        val mapNearby = nearbySpecies?.takeIf { nearby ->
            mode == SpeciesMode.Nearby && nearby.taxa.any { it.taxonId == taxon.taxonId }
        }
        DiscoveryTaxonPreviewDialog(
            taxon = taxon,
            onMap = when {
                mapQuest != null -> ({ onOpenQuestMap(mapQuest, taxon) })
                mapNearby != null -> ({ onOpenNearbyMap(mapNearby, taxon) })
                else -> null
            },
            onDismiss = { previewTaxon = null },
        )
    }
    pendingDeleteQuest?.let { quest ->
        AlertDialog(
            onDismissRequest = { pendingDeleteQuest = null },
            title = { Text("Delete Field Quest?", color = Ink) },
            text = {
                Text(
                    "“${quest.title}” and its saved target list will be removed permanently. Your species observations will not be affected.",
                    color = InkMuted,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteQuest(quest)
                        pendingDeleteQuest = null
                    },
                ) {
                    Text("Delete permanently", color = Color(0xFF8F3D32))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteQuest = null }) { Text("Cancel") }
            },
            containerColor = Paper,
        )
    }
    renamingQuest?.let { quest ->
        AlertDialog(
            onDismissRequest = { renamingQuest = null },
            title = { Text("Name this Field Quest", color = Ink) },
            text = {
                OutlinedTextField(
                    value = questNameDraft,
                    onValueChange = { questNameDraft = it },
                    singleLine = true,
                    label = { Text("Quest name") },
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onRenameQuest(quest, questNameDraft.trim())
                        renamingQuest = null
                    },
                    enabled = questNameDraft.trim().isNotEmpty() && questNameDraft.trim() != quest.title,
                ) { Text("Save name") }
            },
            dismissButton = {
                TextButton(onClick = { renamingQuest = null }) { Text("Cancel") }
            },
            containerColor = Paper,
        )
    }
}

@Composable
internal fun DiscoveryTaxonPreviewDialog(
    taxon: DiscoveryTaxon,
    onMap: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    val previewImageUrl = taxon.collectionPhotoUrl
        .takeIf { taxon.collected && !it.isNullOrBlank() }
        ?: taxon.referencePhoto?.url.orEmpty()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(
                    if (taxon.collected && !taxon.collectionPhotoUrl.isNullOrBlank()) {
                        "YOUR OBSERVATION"
                    } else {
                        "REFERENCE SPECIMEN"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = TrailText,
                )
                Text(taxon.commonName, style = MaterialTheme.typography.headlineMedium, color = Ink)
                Text(
                    taxon.scientificName,
                    style = MaterialTheme.typography.bodyMedium.copy(fontStyle = FontStyle.Italic),
                    color = InkMuted,
                )
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (previewImageUrl.isNotBlank()) {
                    AsyncImage(
                        model = ImageRequest.Builder(LocalContext.current)
                            .data(previewImageUrl)
                            .crossfade(true)
                            .build(),
                        contentDescription = "${taxon.commonName} in color",
                        modifier = Modifier.fillMaxWidth().height(320.dp),
                        contentScale = ContentScale.Crop,
                    )
                }
                if (taxon.collected && !taxon.collectionPhotoUrl.isNullOrBlank()) {
                    Text(
                        listOf(
                            "Your HikeJournal observation",
                            taxon.collectedAt?.take(10).orEmpty(),
                        )
                            .filter { it.isNotBlank() }
                            .joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall,
                        color = InkMuted,
                        modifier = Modifier.padding(top = 9.dp),
                    )
                } else {
                    taxon.referencePhoto?.let { photo ->
                        Text(
                            listOf(photo.attribution, photo.licenseCode)
                                .filter { it.isNotBlank() }
                                .joinToString(" · "),
                            style = MaterialTheme.typography.labelSmall,
                            color = InkMuted,
                            modifier = Modifier.padding(top = 9.dp),
                        )
                    }
                }
                Text(
                    "WHY IT’S HERE",
                    style = MaterialTheme.typography.labelSmall,
                    color = TrailText,
                    modifier = Modifier.padding(top = 18.dp),
                )
                Text(
                    taxon.matchReason.ifBlank {
                        "This species matched both the selected location and seasonal date window."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = Ink,
                    modifier = Modifier.padding(top = 4.dp),
                )
                if (taxon.wikipediaSummary.isNotBlank()) {
                    Text(
                        "FROM WIKIPEDIA",
                        style = MaterialTheme.typography.labelSmall,
                        color = TrailText,
                        modifier = Modifier.padding(top = 18.dp),
                    )
                    Text(
                        taxon.wikipediaSummary,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Ink,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                if (taxon.wikipediaUrl.isNotBlank()) {
                    TextButton(
                        onClick = { uriHandler.openUri(taxon.wikipediaUrl) },
                        modifier = Modifier.padding(top = 2.dp),
                    ) {
                        Text("Read on Wikipedia")
                    }
                }
            }
        },
        confirmButton = {
            Row {
                if (onMap != null) {
                    Button(
                        onClick = {
                            onDismiss()
                            onMap()
                        },
                    ) {
                        Text("iNaturalist map")
                    }
                }
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        },
        containerColor = Paper,
    )
}

@Composable
private fun InatUpdatesDialog(
    job: InatUpdateJob?,
    loading: Boolean,
    pendingDecisionCount: Int,
    onStart: () -> Unit,
    onContinue: () -> Unit,
    onDecision: (InatUpdateItem, String) -> Unit,
    onDecisionBatch: (List<InatUpdateItem>) -> Unit,
    onConnect: () -> Unit,
    onDismiss: () -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    val currentStatus = job?.status
    var selectedIDs by remember(job?.id) { mutableStateOf(emptySet<String>()) }
    var batchPreviewOpen by remember { mutableStateOf(false) }
    val selectedItems = job?.results.orEmpty().filter {
        it.observationId in selectedIDs && it.inat != null && it.state != "unavailable"
    }
    if (batchPreviewOpen) {
        AlertDialog(
            onDismissRequest = { batchPreviewOpen = false },
            title = { Text("Review selected changes") },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    Text("Accept ${selectedItems.size} journal identification changes after server verification?")
                    selectedItems.forEach { item ->
                        Text("${item.local.commonName} → ${item.inat?.commonName}", modifier = Modifier.padding(top = 8.dp))
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    onDecisionBatch(selectedItems)
                    selectedIDs = emptySet()
                    batchPreviewOpen = false
                }, enabled = selectedItems.isNotEmpty() && !loading) { Text("Accept selected") }
            },
            dismissButton = { TextButton(onClick = { batchPreviewOpen = false }) { Text("Back") } },
        )
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("iNaturalist updates") },
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 560.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Check linked observations for community ID or rank changes. HikeJournal only reads iNaturalist here.")
                if (job == null) {
                    Text("No check has run on this account yet.", color = InkMuted)
                } else {
                    Text(
                        when (job.status) {
                            "complete" -> "Checked ${job.checkedCount} of ${job.totalCount} posts${job.lastSuccessfulCheckAt?.takeIf { it.isNotBlank() && it != "null" }?.let { " · ${it.take(10)}" } ?: ""}"
                            "reconnect_required" -> "Reconnect iNaturalist to resume this check."
                            "paused" -> "Paused after ${job.checkedCount} of ${job.totalCount}. Continue when ready."
                            else -> "Checking ${job.checkedCount} of ${job.totalCount} linked posts."
                        },
                        color = InkMuted,
                    )
                }
                if (pendingDecisionCount > 0) {
                    Text("$pendingDecisionCount decision${if (pendingDecisionCount == 1) "" else "s"} saved on this phone for sync.", color = TrailText)
                }
                job?.error?.let { Text(it, color = TrailText) }
                if (currentStatus in setOf("running", "paused", "reconnect_required")) {
                    Button(onClick = if (currentStatus == "reconnect_required") onConnect else onContinue, enabled = !loading) {
                        if (loading) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                Text("Checking…")
                            }
                        } else {
                            Text(if (currentStatus == "reconnect_required") "Connect iNaturalist" else "Continue check")
                        }
                    }
                }
                val availableItems = job?.results.orEmpty().filter { it.inat != null && it.state != "unavailable" }
                if (availableItems.size > 1) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { selectedIDs = availableItems.mapTo(mutableSetOf()) { it.observationId } }) { Text("Select all") }
                        Button(onClick = { batchPreviewOpen = true }, enabled = selectedItems.isNotEmpty() && !loading) {
                            Text("Preview ${selectedItems.size} selected")
                        }
                    }
                }
                job?.results.orEmpty().forEach { item ->
                    HorizontalDivider(color = Line)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                        if (item.photoUrl.isNotBlank()) {
                            AsyncImage(
                                model = item.photoUrl,
                                contentDescription = "Journal photo from ${item.outingTitle}",
                                modifier = Modifier.size(84.dp).clip(RoundedCornerShape(8.dp)),
                                contentScale = ContentScale.Crop,
                            )
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(item.outingTitle, style = MaterialTheme.typography.labelMedium, color = InkMuted)
                            item.outingDate.takeIf(String::isNotBlank)?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = InkMuted) }
                            Text("Journal · ${item.local.commonName.ifBlank { item.local.scientificName }} (${item.local.rank.ifBlank { "rank unknown" }})", style = MaterialTheme.typography.bodySmall)
                            val remote = item.inat
                            if (item.state == "unavailable" || remote == null) {
                                Text("This iNaturalist post could not be fetched. The saved ID was kept.", color = InkMuted, style = MaterialTheme.typography.bodySmall)
                            } else {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(
                                        checked = item.observationId in selectedIDs,
                                        onCheckedChange = { checked ->
                                            selectedIDs = if (checked) selectedIDs + item.observationId else selectedIDs - item.observationId
                                        },
                                        enabled = !loading,
                                    )
                                    Text("Select for batch preview", style = MaterialTheme.typography.labelSmall)
                                }
                                Text("iNaturalist #${item.inatObservationId} · taxon ${remote.taxonId}", style = MaterialTheme.typography.labelSmall, color = InkMuted)
                                Text("iNaturalist · ${remote.commonName} (${remote.rank})", style = MaterialTheme.typography.bodySmall)
                                Text("${item.changeKind.replace('_', ' ')} · ${remote.qualityGrade.ifBlank { "quality grade unavailable" }}", color = TrailText, style = MaterialTheme.typography.labelSmall)
                                if (remote.communityTaxonId != null && remote.communityTaxonId != remote.taxonId) {
                                    Text("Community ID ${remote.communityTaxonId}", style = MaterialTheme.typography.labelSmall, color = InkMuted)
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(onClick = {
                                        runCatching { uriHandler.openUri(remote.uri) }
                                    }, enabled = remote.uri.isNotBlank()) { Text("Source") }
                                    TextButton(onClick = { onDecision(item, "review_later") }, enabled = !loading) { Text("Review later") }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(onClick = { onDecision(item, "keep_mine") }, enabled = !loading) { Text("Keep mine") }
                                    Button(onClick = { onDecision(item, "accept") }, enabled = !loading) { Text("Accept") }
                                }
                                if (item.groupedPhotoIds.size > 1) {
                                    Text("This post is linked to ${item.groupedPhotoIds.size} journal photos.", style = MaterialTheme.typography.labelSmall, color = InkMuted)
                                }
                            }
                        }
                    }
                    if (item.groupedPhotos.size > 1) {
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            item.groupedPhotos.forEach { photo ->
                                AsyncImage(
                                    model = photo.photoUrl,
                                    contentDescription = "Linked journal photo ${photo.photoId}",
                                    modifier = Modifier.size(72.dp).clip(RoundedCornerShape(6.dp)),
                                    contentScale = ContentScale.Crop,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onDismiss) { Text("Done") }
                Button(onClick = onStart, enabled = !loading) { Text("Check for changes") }
            }
        },
    )
}

@Composable
private fun SpeciesModeTabs(mode: SpeciesMode, onMode: (SpeciesMode) -> Unit) {
    BrandSectionTabs(
        labels = SpeciesMode.entries.map { it.label },
        selectedIndex = mode.ordinal,
        onSelect = { onMode(SpeciesMode.entries[it]) },
    )
}

@Composable
private fun NearbyControls(
    areas: List<DiscoveryArea>,
    areaSearch: String,
    selectedArea: DiscoveryArea?,
    targetDate: String,
    radiusKm: Int,
    iconicTaxa: List<String>,
    locationNotice: String?,
    loading: Boolean,
    onAreaSearch: (String) -> Unit,
    onArea: (DiscoveryArea) -> Unit,
    onDate: (String) -> Unit,
    onRadius: () -> Unit,
    onGroup: () -> Unit,
    onExplore: () -> Unit,
    onUseLocation: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 18.dp)) {
        Text("Choose the ground you will walk", style = MaterialTheme.typography.headlineMedium, color = Ink)
        Text(
            "Explore your seasonal sightings alongside nearby iNaturalist reports.",
            style = MaterialTheme.typography.bodyMedium,
            color = InkMuted,
            modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
        )
        OutlinedTextField(
            value = areaSearch,
            onValueChange = onAreaSearch,
            label = { Text("Search saved trails") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(4.dp),
        )
        if (shouldShowSavedTrailResults(areaSearch, selectedArea != null)) {
            when {
                areas.isNotEmpty() -> {
                    Text(
                        "SAVED TRAILS",
                        style = MaterialTheme.typography.labelSmall,
                        color = TrailText,
                        modifier = Modifier.padding(top = 10.dp, bottom = 2.dp),
                    )
                    areas.forEach { area ->
                        TextButton(onClick = { onArea(area) }, modifier = Modifier.fillMaxWidth()) {
                            Text(area.name, modifier = Modifier.fillMaxWidth(), color = Ink)
                        }
                    }
                }
                else -> {
                    Text(
                        "No saved trails match “$areaSearch”.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = InkMuted,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                }
            }
        }
        OutlinedTextField(
            value = targetDate,
            onValueChange = onDate,
            label = { Text("Outing date · YYYY-MM-DD") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            shape = RoundedCornerShape(4.dp),
        )
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onRadius) { Text("$radiusKm km radius") }
            TextButton(onClick = onGroup) {
                Text(iconicTaxonLabel(iconicTaxa))
                Spacer(Modifier.width(2.dp))
                Icon(
                    Icons.Rounded.KeyboardArrowDown,
                    contentDescription = "Choose a life group",
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onExplore,
                enabled = selectedArea != null && !loading,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(4.dp),
            ) {
                Text(if (loading) "Looking…" else "Explore nearby")
            }
            TextButton(onClick = onUseLocation, enabled = !loading) {
                Text("Use my location")
            }
        }
        Text(
            "Your location is used once for this iNaturalist search and rounded to about 1 km for privacy.",
            style = MaterialTheme.typography.labelSmall,
            color = InkMuted,
            modifier = Modifier.padding(top = 6.dp),
        )
        if (!locationNotice.isNullOrBlank()) {
            Text(
                locationNotice,
                style = MaterialTheme.typography.bodyMedium,
                color = TrailText,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

@Composable
private fun QuestTile(quest: FieldQuest, onOpen: () -> Unit) {
    val focusedTaxa = quest.taxa.filter { it.focusOrder != null }.sortedBy { it.focusOrder }
    val found = focusedTaxa.count { it.collected }
    val progress = if (focusedTaxa.isEmpty()) 0f else found.toFloat() / focusedTaxa.size.toFloat()
    val leadTaxon = focusedTaxa.firstOrNull() ?: quest.taxa.firstOrNull()
    val leadImage = leadTaxon?.collectionPhotoUrl?.takeIf { leadTaxon.collected && it.isNotBlank() }
        ?: leadTaxon?.referencePhoto?.url
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 7.dp)
            .background(Paper, RoundedCornerShape(6.dp))
            .clickable(onClick = onOpen)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(86.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(Color(0xFFDBE1D2)),
            contentAlignment = Alignment.Center,
        ) {
            if (!leadImage.isNullOrBlank()) {
                AsyncImage(
                    model = ImageRequest.Builder(LocalContext.current).data(leadImage).crossfade(true).build(),
                    contentDescription = leadTaxon?.commonName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Text("FIELD\nQUEST", style = MaterialTheme.typography.labelSmall, color = TrailText)
            }
        }
        Column(Modifier.weight(1f).padding(start = 14.dp, end = 4.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(Modifier.weight(1f)) {
                Text(
                    quest.title,
                    style = MaterialTheme.typography.titleLarge,
                    color = Ink,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${quest.areaName} · ${quest.periodLabel}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = InkMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                }
                Text("$found/${focusedTaxa.size}", style = MaterialTheme.typography.labelMedium, color = Moss)
            }
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp).height(4.dp),
                color = Moss,
                trackColor = Line,
            )
            Text(
                leadTaxon?.commonName?.let { "Lead target · $it" } ?: "Open quest",
                style = MaterialTheme.typography.labelSmall,
                color = TrailText,
                modifier = Modifier.padding(top = 6.dp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun DiscoveryProgressHeader(
    progress: Int,
    total: Int,
    label: String,
    detail: String,
    noun: String = "collected",
) {
    val target = if (total <= 0) 0f else progress.toFloat() / total.toFloat()
    val animated by animateFloatAsState(target, label = "quest-progress")
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.labelMedium, color = TrailText)
                Text("$progress of $total $noun", style = MaterialTheme.typography.headlineMedium, color = Ink)
            }
            Text("${total - progress} left", style = MaterialTheme.typography.bodyMedium, color = InkMuted)
        }
        LinearProgressIndicator(
            progress = { animated },
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp).height(5.dp),
            color = Moss,
            trackColor = Line,
        )
        Text(detail, style = MaterialTheme.typography.labelSmall, color = InkMuted, modifier = Modifier.padding(top = 7.dp))
    }
}

@Composable
private fun QuestTargetStrip(selectedCount: Int, pending: Boolean) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(Color(0xFFE4DDC5))
            .padding(horizontal = 20.dp, vertical = 10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "QUEST TARGETS",
                style = MaterialTheme.typography.labelSmall,
                color = TrailText,
            )
            Spacer(Modifier.weight(1f))
            Text(
                "$selectedCount/$QuestFocusLimit",
                style = MaterialTheme.typography.labelMedium,
                color = if (selectedCount > 0) Trail else Ink,
            )
            if (pending) {
                Icon(
                    Icons.Rounded.CloudOff,
                    "Quest target sync pending",
                    tint = TrailText,
                    modifier = Modifier.padding(start = 6.dp).size(15.dp),
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            repeat(QuestFocusLimit) { index ->
                val isSelected = index < selectedCount
                val markerColor by animateColorAsState(
                    if (isSelected) Trail else Color(0xFFC7C0AA),
                    label = "quest-target-${index + 1}",
                )
                Box(
                    Modifier
                        .size(22.dp)
                        .background(markerColor, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "${index + 1}",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isSelected) Paper else InkMuted,
                    )
                }
            }
        }
    }
}

internal fun shouldShowSavedTrailResults(searchText: String, hasSelectedArea: Boolean): Boolean =
    searchText.isNotBlank() && !hasSelectedArea

internal fun questTargetPrompt(selectedCount: Int): String {
    return if (selectedCount <= 0) "Pick at least 1" else "Save quest"
}

internal fun discoveryStatusLabel(collected: Boolean, frequencyBand: String, personalDays: Int = 0): String {
    if (personalDays > 0) {
        return "YOUR JOURNAL · $personalDays ${if (personalDays == 1) "DAY" else "DAYS"} NEARBY"
    }
    val band = frequencyBand.ifBlank { "Nearby record" }.uppercase(Locale.US)
    return if (collected) "COLLECTED · $band" else band
}

@Composable
private fun DiscoverySpeciesRow(
    taxon: DiscoveryTaxon,
    focusOrder: Int?,
    onToggleFocus: (() -> Unit)?,
    onPreview: () -> Unit,
    selectionEnabled: Boolean = true,
) {
    val saturation by animateFloatAsState(if (taxon.collected) 1f else 0f, label = "species-reveal")
    val imageUrl = taxon.collectionPhotoUrl.takeIf { taxon.collected && !it.isNullOrBlank() }
        ?: taxon.referencePhoto?.url.orEmpty()
    val matrix = ColorMatrix().apply { setToSaturation(saturation) }
    Column(
        Modifier.fillMaxWidth().background(
            if (focusOrder != null) Color(0x1FB2673A) else Color.Transparent,
        ),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(86.dp)
                    .background(Color(0xFFD0CFBD))
                    .clickable(
                        enabled = imageUrl.isNotBlank(),
                        onClick = onPreview,
                    ),
            ) {
                AsyncImage(
                    model = ImageRequest.Builder(LocalContext.current).data(imageUrl).crossfade(true).build(),
                    contentDescription = taxon.commonName,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                    colorFilter = ColorFilter.colorMatrix(matrix),
                )
                if (imageUrl.isNotBlank()) {
                    Text(
                        if (taxon.collected && !taxon.collectionPhotoUrl.isNullOrBlank()) {
                            "OPEN PHOTO"
                        } else {
                            "VIEW IN COLOR"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = Paper,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .background(Color(0xB81A2A20))
                            .padding(horizontal = 4.dp, vertical = 3.dp),
                    )
                }
            }
            Column(Modifier.weight(1f).padding(start = 14.dp).clickable(onClick = onPreview)) {
                Text(
                    discoveryStatusLabel(taxon.collected, taxon.frequencyBand, taxon.personalDays),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (taxon.collected) Moss else TrailText,
                )
                Text(taxon.commonName, style = MaterialTheme.typography.titleLarge, color = Ink, maxLines = 2)
                Text(
                    taxon.scientificName,
                    style = MaterialTheme.typography.bodyMedium.copy(fontStyle = FontStyle.Italic),
                    color = InkMuted,
                    maxLines = 1,
                )
                if (taxon.personalDays > 0 && taxon.observationCount > 0) {
                    Text(
                        "${taxon.frequencyBand} on iNaturalist",
                        style = MaterialTheme.typography.bodySmall,
                        color = Moss,
                    )
                } else if (taxon.pendingCredit) {
                    Text("PENDING CREDIT", style = MaterialTheme.typography.labelSmall, color = Trail)
                } else if (!taxon.collected && taxon.referencePhoto?.attribution?.isNotBlank() == true) {
                    Text(
                        "${taxon.referencePhoto.attribution} · ${taxon.referencePhoto.licenseCode}",
                        style = MaterialTheme.typography.labelSmall,
                        color = InkMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (onToggleFocus != null) {
                TextButton(onClick = onToggleFocus, enabled = selectionEnabled) {
                    Text(if (focusOrder != null) "Selected $focusOrder/$QuestFocusLimit" else "Select")
                }
            }
        }
        HorizontalDivider(color = Line, thickness = 1.dp)
    }
}

@Composable
private fun DiscoveryEmpty(message: String) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 70.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (message.endsWith("…")) CircularProgressIndicator(color = Moss, strokeWidth = 2.dp)
        Text(message, style = MaterialTheme.typography.bodyLarge, color = InkMuted, modifier = Modifier.padding(top = 12.dp))
    }
}

private fun toggleFocus(current: List<Long>, taxonId: Long): List<Long> =
    if (taxonId in current) current.filterNot { it == taxonId }
    else if (current.size >= QuestFocusLimit) current else current + taxonId

private val NearbyLifeGroups = listOf<String?>(
    null,
    "Plantae",
    "Aves",
    "Mammalia",
    "Reptilia",
    "Amphibia",
    "Insecta",
    "Arachnida",
    "Fungi",
    "Actinopterygii",
    "Mollusca",
)

@Composable
internal fun NearbyLifeFilterSheet(
    selectedGroups: List<String>,
    onApply: (List<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    var draftSelectedGroups by remember(selectedGroups) { mutableStateOf(selectedGroups) }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Paper) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            Column(Modifier.padding(horizontal = 20.dp)) {
                Text("NEARBY SPECIES", style = MaterialTheme.typography.labelSmall, color = TrailText)
                Text("Choose life groups", style = MaterialTheme.typography.headlineLarge, color = Ink)
                Text(
                    "Select as many branches of life as you want.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = InkMuted,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 520.dp).padding(top = 10.dp)) {
                items(NearbyLifeGroups, key = { it ?: "all-life" }) { group ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                draftSelectedGroups = if (group == null) {
                                    emptyList()
                                } else if (group in draftSelectedGroups) {
                                    draftSelectedGroups.filterNot { it == group }
                                } else {
                                    draftSelectedGroups + group
                                }
                            }
                            .padding(horizontal = 20.dp, vertical = 15.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            iconicTaxonLabel(group),
                            style = MaterialTheme.typography.titleMedium,
                            color = Ink,
                            modifier = Modifier.weight(1f),
                        )
                        androidx.compose.animation.AnimatedVisibility(
                            visible = (group == null && draftSelectedGroups.isEmpty()) ||
                                (group != null && group in draftSelectedGroups),
                        ) {
                            Icon(Icons.Rounded.Check, "Selected", tint = Moss, modifier = Modifier.size(22.dp))
                        }
                    }
                    HorizontalDivider(color = Line, modifier = Modifier.padding(start = 20.dp))
                }
                item { Spacer(Modifier.height(14.dp)) }
            }
            Button(
                onClick = { onApply(draftSelectedGroups) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
                shape = RoundedCornerShape(4.dp),
            ) {
                Text("Apply filters")
            }
        }
    }
}

internal fun iconicTaxonLabel(value: String?): String = iconicTaxonLabel(iconicTaxaForFilter(value))

internal fun iconicTaxonLabel(values: List<String>): String = when (values.size) {
    0 -> "All life"
    1 -> iconicTaxonNameLabel(values.first())
    else -> "${values.size} life groups"
}

private fun iconicTaxonNameLabel(value: String): String = when (value) {
    "Plantae" -> "Plants"
    "Aves" -> "Birds"
    "Mammalia" -> "Mammals"
    "Reptilia" -> "Reptiles"
    "Amphibia" -> "Amphibians"
    "Insecta" -> "Insects"
    "Arachnida" -> "Arachnids"
    "Fungi" -> "Fungi"
    "Actinopterygii" -> "Fish"
    "Mollusca" -> "Mollusks"
    else -> value
}

private fun iconicTaxaForFilter(value: String?): List<String> = value
    ?.split(",")
    ?.map(String::trim)
    ?.filter(String::isNotBlank)
    .orEmpty()

@Suppress("MissingPermission")
internal fun requestOneShotLocation(
    context: Context,
    onLocation: (Location) -> Unit,
    onUnavailable: () -> Unit,
) {
    val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        ?: return onUnavailable()
    val hasFineLocation = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.ACCESS_FINE_LOCATION,
    ) == PackageManager.PERMISSION_GRANTED
    val hasCoarseLocation = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.ACCESS_COARSE_LOCATION,
    ) == PackageManager.PERMISSION_GRANTED
    val provider = when {
        hasFineLocation && manager.isProviderEnabled(LocationManager.GPS_PROVIDER) ->
            LocationManager.GPS_PROVIDER
        (hasFineLocation || hasCoarseLocation) &&
            manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER) ->
            LocationManager.NETWORK_PROVIDER
        else -> return onUnavailable()
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        manager.getCurrentLocation(provider, null, context.mainExecutor) { location ->
            if (location == null) onUnavailable() else onLocation(location)
        }
    } else {
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                manager.removeUpdates(this)
                onLocation(location)
            }
            override fun onProviderDisabled(provider: String) = onUnavailable()
            override fun onProviderEnabled(provider: String) = Unit
            @Deprecated("Deprecated in Android")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        }
        manager.requestSingleUpdate(provider, listener, null)
    }
}

@Composable
private fun SpeciesJumpSheet(
    targets: List<SpeciesJumpTarget>,
    sort: SpeciesSort,
    onJump: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val alphabetical = sort == SpeciesSort.Alphabetical || sort == SpeciesSort.ScientificName
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Parchment,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            Column(Modifier.padding(horizontal = 20.dp)) {
                Text("Jump to species", style = MaterialTheme.typography.titleLarge, color = Ink)
                Text(sort.label, style = MaterialTheme.typography.bodyMedium, color = InkMuted)
            }
            LazyVerticalGrid(
                columns = GridCells.Adaptive(48.dp),
                modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp)
                    .semantics { contentDescription = "Species jump choices" },
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                gridItems(targets, key = { it.label }) { target ->
                    TextButton(
                        onClick = { onJump(target.speciesIndex) },
                        modifier = Modifier.fillMaxWidth().height(48.dp).semantics {
                            contentDescription = if (alphabetical) "Jump to ${target.label}" else "Jump to item ${target.label}"
                        },
                        contentPadding = PaddingValues(0.dp),
                    ) {
                        Text(target.label, style = MaterialTheme.typography.titleMedium, color = Moss)
                    }
                }
            }
        }
    }
}

@Composable
private fun SpeciesIndexRow(
    record: SpeciesRecord,
    references: List<EdibilityReference>,
    selectedForComparison: Boolean?,
    comparisonSelectionEnabled: Boolean,
    onClick: () -> Unit,
) {
    val selectionModifier = if (selectedForComparison == null) {
        Modifier.clickable(onClick = onClick)
    } else {
        Modifier.toggleable(
            value = selectedForComparison,
            enabled = comparisonSelectionEnabled,
            role = Role.Checkbox,
            onValueChange = { onClick() },
        )
    }
    Column(Modifier.fillMaxWidth().then(selectionModifier)) {
        Row(
            Modifier.fillMaxWidth().padding(
                start = 20.dp,
                end = 20.dp,
                top = 13.dp,
                bottom = 13.dp,
            ),
            verticalAlignment = Alignment.Top,
        ) {
            Box(Modifier.size(92.dp).background(Moss)) {
                AsyncImage(
                    model = ImageRequest.Builder(LocalContext.current)
                        .data(record.coverThumbnailUrl.ifBlank { record.coverUrl })
                        .crossfade(true)
                        .build(),
                    contentDescription = record.commonName,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }
            Column(Modifier.weight(1f).padding(start = 15.dp)) {
                Text(record.commonName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (record.scientificName.isNotBlank()) {
                    Text(
                        record.scientificName,
                        style = MaterialTheme.typography.bodySmall.copy(fontStyle = FontStyle.Italic),
                        color = InkMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    "${record.encounterCount} ${if (record.encounterCount == 1) "ENCOUNTER" else "ENCOUNTERS"} · ${record.hikeCount} ${if (record.hikeCount == 1) "OUTING" else "OUTINGS"}",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium, letterSpacing = 0.2.sp),
                    color = Trail,
                    modifier = Modifier.padding(top = 5.dp),
                )
                Text(
                    record.ecology.displayLabel,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                    color = ecologyStatusColor(record.ecology.label),
                    modifier = Modifier.padding(top = 3.dp),
                )
                SpeciesIndexFoodLabels(references)
            }
            if (selectedForComparison == null) {
                Text(
                    record.encounterCount.toString().padStart(2, '0'),
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp, fontWeight = FontWeight.Bold),
                    color = Moss,
                )
            } else {
                Checkbox(
                    checked = selectedForComparison,
                    onCheckedChange = null,
                    enabled = comparisonSelectionEnabled,
                    modifier = Modifier.align(Alignment.CenterVertically).padding(start = 8.dp),
                )
            }
        }
        HorizontalDivider(color = Line, modifier = Modifier.padding(start = 127.dp))
    }
}

@Composable
private fun SpeciesIndexFoodLabels(references: List<EdibilityReference>) {
    val foodStatuses = references.filterNot { it.foodUseDisputed }.mapNotNull { it.fieldGuideFoodStatus }
    val food = listOf(FoodUseIndicator.Edible, FoodUseIndicator.Conditional, FoodUseIndicator.FoodUses)
        .firstOrNull { it in foodStatuses }
    val cautions = references.mapNotNull { reference ->
        reference.indicator?.takeUnless { it == reference.fieldGuideFoodStatus }
    }
    val caution = listOf(FoodUseIndicator.Toxicity, FoodUseIndicator.ToxicParts, FoodUseIndicator.NotEdible,
        FoodUseIndicator.Caution, FoodUseIndicator.Conflict).firstOrNull { it in cautions }
    if (food == null && caution == null) return
    FlowRow(
        modifier = Modifier.padding(top = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        food?.let {
            val label = when (it) {
                FoodUseIndicator.Edible -> "Edible parts"
                FoodUseIndicator.FoodUses -> "Food use reported"
                else -> it.label
            }
            FoodUseIndicatorLabel(it, it.fieldGuideColor(), label = label)
        }
        caution?.let {
            val label = if (references.size > 1 && food != null && it == FoodUseIndicator.Toxicity) {
                "Toxicity reported"
            } else {
                it.label
            }
            FoodUseIndicatorLabel(it, it.fieldGuideColor(), label = label)
        }
    }
}

@Composable
fun SpeciesDetailScreen(
    species: SpeciesRecord,
    allSpecies: List<SpeciesRecord>,
    browseContext: String?,
    loading: Boolean,
    onBack: () -> Unit,
    onOpenSpecies: (String) -> Unit,
    onOpenPhoto: (Photo) -> Unit,
    onRetry: (() -> Unit)? = null,
) {
    val currentIndex = allSpecies.indexOfFirst { it.key == species.key }
    var sharing by remember(species.key) { mutableStateOf(false) }
    if (sharing) SpeciesShareDialog(species = species, onDismiss = { sharing = false })
    var horizontalDragDistance by remember(species.key) { mutableFloatStateOf(0f) }
    val edibilityDataset = rememberEdibilityDatasetVersion()
    val listState = key(species.key) { rememberLazyListState() }
    LazyColumn(
        Modifier.fillMaxSize().background(Parchment).pointerInput(species.key, currentIndex) {
            detectHorizontalDragGestures(
                onHorizontalDrag = { _, dragAmount -> horizontalDragDistance += dragAmount },
                onDragEnd = {
                    when {
                        horizontalDragDistance > 72f && currentIndex > 0 -> onOpenSpecies(allSpecies[currentIndex - 1].key)
                        horizontalDragDistance < -72f && currentIndex >= 0 && currentIndex < allSpecies.lastIndex -> onOpenSpecies(allSpecies[currentIndex + 1].key)
                    }
                    horizontalDragDistance = 0f
                },
                onDragCancel = { horizontalDragDistance = 0f },
            )
        },
        state = listState,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 54.dp),
    ) {
        item {
            SpeciesHero(
                species,
                onBack,
                onShare = { sharing = true },
                preferThumbnail = loading && species.encounters.isEmpty(),
                shareEnabled = !loading && (onRetry == null || species.encounters.isNotEmpty()),
            )
        }
        item {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 20.dp)) {
                Text(
                    browseContext?.let { "FIELD GUIDE · $it" } ?: "FIELD GUIDE",
                    style = MaterialTheme.typography.labelSmall,
                    color = TrailText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    species.commonName,
                    style = MaterialTheme.typography.headlineLarge,
                    color = Ink,
                    modifier = Modifier.padding(top = 3.dp).semantics { heading() },
                )
                if (species.scientificName.isNotBlank()) {
                    Text(
                        species.scientificName,
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 16.sp, fontStyle = FontStyle.Italic),
                        color = InkMuted,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                Text(
                    species.ecology.displayLabel,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = FontWeight.Medium,
                        letterSpacing = 0.35.sp,
                    ),
                    color = ecologyStatusColor(species.ecology.label),
                    modifier = Modifier.padding(top = 9.dp),
                )
            }
        }
        if (species.hasPlantReferenceSection(edibilityDataset)) {
            item(key = "food-use-${species.key}") {
                Column(Modifier.padding(horizontal = 20.dp)) {
                    HorizontalDivider(color = Line)
                    EdibilitySection(
                        species.currentEdibility(),
                        Modifier.padding(top = 16.dp),
                        taxonRank = species.rank.lowercase(),
                        referencesByTaxon = species.currentEdibilityByTaxon(),
                        expired = species.hasExpiredEdibility(),
                    )
                }
            }
        }
        if (species.wikipediaSummary.isNotBlank()) {
            item(key = "species-about") {
                Column(
                    Modifier.padding(horizontal = 20.dp, vertical = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        "About this species",
                        style = MaterialTheme.typography.titleLarge,
                        color = Ink,
                        modifier = Modifier.semantics { heading() },
                    )
                    Text(species.wikipediaSummary, style = MaterialTheme.typography.bodyMedium, color = Ink)
                }
            }
        }
        if (species.seasonalHistory.observationCount > 0) {
            item {
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 24.dp)) {
                    Text("YOUR SEASONAL HISTORY", style = MaterialTheme.typography.labelSmall, color = TrailText)
                    Text(
                        "When this species appears in your journal",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Normal),
                        color = Ink,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    SeasonalBand(species.seasonalHistory, Modifier.padding(top = 20.dp))
                    Text(
                        species.seasonalHistory.guidance,
                        style = MaterialTheme.typography.bodySmall.copy(fontStyle = FontStyle.Italic),
                        color = InkMuted,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
                HorizontalDivider(color = Line)
            }
        }
        item {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom,
            ) {
                Column {
                    Text(
                        "Field records",
                        style = MaterialTheme.typography.headlineSmall,
                        color = Ink,
                        modifier = Modifier.semantics { heading() },
                    )
                    Text(
                        "${species.encounterCount} encounter${if (species.encounterCount == 1) "" else "s"} " +
                            "across ${species.hikeCount} outing${if (species.hikeCount == 1) "" else "s"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = InkMuted,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                if (loading) CircularProgressIndicator(Modifier.size(20.dp), color = Moss, strokeWidth = 2.dp)
            }
        }
        if (onRetry != null) {
            item {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Couldn’t load field records.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = InkMuted,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onRetry) { Text("Retry") }
                }
            }
        }
        items(species.encounters, key = { it.photo.id }) { encounter ->
            EncounterRow(encounter, onOpenPhoto)
        }
    }
}

internal fun ecologyStatusColor(label: String): Color = when (label) {
    "invasive" -> Color(0xFF8A2F27)
    "non_native" -> Color(0xFF8A4F16)
    "native" -> Color(0xFF2F6B45)
    else -> InkMuted
}

@Composable
private fun SpeciesHero(
    species: SpeciesRecord, onBack: () -> Unit, onShare: () -> Unit, preferThumbnail: Boolean, shareEnabled: Boolean,
) {
    val cover = if (preferThumbnail) {
        species.coverThumbnailUrl.ifBlank { species.coverUrl }
    } else {
        species.coverUrl.ifBlank { species.coverThumbnailUrl }
    }
    Box(Modifier.fillMaxWidth().height(280.dp).background(Moss)) {
        AsyncImage(
            cover,
            "Field photo of ${species.commonName}",
            Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(listOf(Color(0x88000000), Color.Transparent, Color(0x99101B15))),
            ),
        )
        FilledIconButton(
            onClick = onBack,
            modifier = Modifier.statusBarsPadding().padding(10.dp),
            colors = androidx.compose.material3.IconButtonDefaults.filledIconButtonColors(containerColor = Color(0x99172820)),
        ) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = Paper)
        }
        FilledIconButton(
            onClick = onShare,
            enabled = shareEnabled,
            modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(10.dp),
            colors = androidx.compose.material3.IconButtonDefaults.filledIconButtonColors(containerColor = Color(0x99172820)),
        ) {
            Icon(Icons.Rounded.IosShare, "Share species", tint = Paper)
        }
        BrandWordmark(
            Modifier.align(Alignment.BottomStart).padding(horizontal = 20.dp, vertical = 12.dp)
                .width(160.dp).height(52.dp),
        )
    }
}

@Composable
private fun EncounterRow(encounter: Encounter, onOpenPhoto: (Photo) -> Unit) {
    Column(
        Modifier.fillMaxWidth().clickable { onOpenPhoto(encounter.photo) },
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
            AsyncImage(
                encounter.photo.thumbnailUrl.ifBlank { encounter.photo.url },
                encounter.photo.caption.ifBlank { encounter.hikeTitle },
                Modifier.width(136.dp).height(104.dp).background(Moss),
                contentScale = ContentScale.Crop,
            )
            Column(Modifier.weight(1f).padding(start = 15.dp)) {
                Text(formatSpeciesDate(encounter.observedOn), style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium), color = TrailText)
                Text(encounter.hikeTitle, style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.Normal), color = Ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (encounter.locationName.isNotBlank()) {
                    Text(encounter.locationName, style = MaterialTheme.typography.bodySmall, color = InkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (encounter.photo.caption.isNotBlank()) {
                    Text(encounter.photo.caption, style = MaterialTheme.typography.bodySmall, color = InkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text("View this species photo", style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium), color = TrailText, modifier = Modifier.padding(top = 5.dp))
            }
        }
        HorizontalDivider(color = Line, modifier = Modifier.padding(start = 171.dp))
    }
}

private fun formatSpeciesDate(raw: String?): String {
    if (raw.isNullOrBlank()) return "Field record"
    return try {
        LocalDate.parse(raw.take(10)).format(DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US))
    } catch (_: Exception) {
        raw.take(10)
    }
}

@Composable
private fun BlindSpotsDialog(
    snapshot: BlindSpotsSnapshot,
    loading: Boolean,
    pendingCount: Int,
    onRefresh: () -> Unit,
    onAction: (BlindSpotSuggestion, String, String?) -> Unit,
    onPhotoReview: (String, Boolean, List<String>) -> Unit,
    onCreateQuestion: (String, String) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Paper) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.9f)) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("FIELD GUIDE", style = MaterialTheme.typography.labelMedium, color = Moss)
                    Text("Evidence gaps", style = MaterialTheme.typography.headlineSmall, color = Ink)
                }
                IconButton(onClick = onRefresh, enabled = !loading) {
                    if (loading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Rounded.Refresh, "Refresh evidence gaps")
                }
            }
            if (pendingCount > 0) {
                Text("$pendingCount changes saved on this device. They will retry when connected.",
                    style = MaterialTheme.typography.bodySmall, color = InkMuted, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
            }
            Text(snapshot.guidance, style = MaterialTheme.typography.bodySmall, color = InkMuted,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
            if (snapshot.suggestions.isEmpty() && loading) {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp), color = Moss)
            }
            if (snapshot.suggestions.isEmpty() && !loading) {
                Text("No evidence gaps are suggested from the available records.",
                    style = MaterialTheme.typography.bodyMedium, color = InkMuted, modifier = Modifier.padding(20.dp))
            }
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = 34.dp),
            ) {
                items(snapshot.suggestions, key = { "${it.subjectKey}:${it.gapType}" }) { suggestion ->
                    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(suggestion.title, style = MaterialTheme.typography.titleMedium, color = Ink)
                        Text(suggestion.reason, style = MaterialTheme.typography.bodySmall, color = InkMuted)
                        Text("${suggestion.photoCount} photos · ${suggestion.visitCount} outings",
                            style = MaterialTheme.typography.labelSmall, color = TrailText)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            suggestion.photos.take(8).forEach { photo ->
                                Column(Modifier.width(142.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    AsyncImage(
                                        model = photo.thumbnailUrl.ifBlank { photo.url },
                                        contentDescription = "Evidence photo",
                                        modifier = Modifier.fillMaxWidth().height(110.dp).clip(RoundedCornerShape(10.dp)).background(Line),
                                        contentScale = ContentScale.Crop,
                                    )
                                    Text(if (photo.checked) "Checked" else "Not reviewed", style = MaterialTheme.typography.labelSmall, color = InkMuted)
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        listOf(
                                            "whole_plant" to "Whole plant", "leaf" to "Leaf", "flower" to "Flower",
                                            "fruit" to "Fruit", "bark" to "Bark", "habitat" to "Habitat", "detail" to "Detail",
                                        ).forEach { (tag, label) ->
                                            FilterChip(
                                                selected = tag in photo.viewTags,
                                                onClick = { onPhotoReview(photo.id, true, (photo.viewTags + tag).distinct()) },
                                                label = { Text(label, maxLines = 1) },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            suggestion.photos.firstOrNull()?.let { photo ->
                                TextButton(onClick = { onCreateQuestion(photo.id, suggestion.nextAction) }) { Text("Add to next visit") }
                            }
                            TextButton(onClick = {
                                onAction(suggestion, "snoozed", LocalDate.now().plusDays(30).toString())
                            }) { Text("Snooze") }
                            TextButton(onClick = { onAction(suggestion, "not_applicable", null) }) { Text("Not applicable") }
                            TextButton(onClick = { onAction(suggestion, "dismissed", null) }) { Text("Dismiss") }
                        }
                    }
                    HorizontalDivider(color = Line)
                }
            }
        }
    }
}
