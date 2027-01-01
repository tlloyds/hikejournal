package com.hikejournal.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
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
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.FlutterDash
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.LocalFlorist
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.Park
import androidx.compose.material.icons.rounded.Pets
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.hikejournal.app.data.BriefingItem
import com.hikejournal.app.data.ComparisonHike
import com.hikejournal.app.data.ComparisonSpecies
import com.hikejournal.app.data.FieldBriefing
import com.hikejournal.app.data.HikeComparison
import com.hikejournal.app.data.PlaceProfile
import com.hikejournal.app.data.PlaceForecast
import com.hikejournal.app.data.PlaceTaxonGroup
import com.hikejournal.app.data.RiverGaugeSeries
import com.hikejournal.app.data.SeasonalHistory
import com.hikejournal.app.data.WeatherSnapshot
import com.hikejournal.app.data.toDiscoveryTaxon
import com.hikejournal.app.ui.theme.Fern
import com.hikejournal.app.ui.theme.FernText
import com.hikejournal.app.ui.theme.Ink
import com.hikejournal.app.ui.theme.InkMuted
import com.hikejournal.app.ui.theme.Line
import com.hikejournal.app.ui.theme.Lichen
import com.hikejournal.app.ui.theme.Moss
import com.hikejournal.app.ui.theme.Paper
import com.hikejournal.app.ui.theme.Parchment
import com.hikejournal.app.ui.theme.Trail
import com.hikejournal.app.ui.theme.TrailText
import java.util.Locale
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
internal fun PlaceProfileScreen(
    profile: PlaceProfile?,
    loading: Boolean,
    loadingPlaceName: String,
    loadingCoverUrl: String,
    loadingHasRecordedVisits: Boolean,
    placePositionLabel: String,
    riverPeriodDays: Int,
    riverLoading: Boolean,
    onBack: () -> Unit,
    onOpenBriefing: () -> Unit,
    onOpenBotanicalAtlas: () -> Unit,
    onOpenPersonalCoverage: (String) -> Unit,
    onRiverPeriodChange: (Int) -> Unit,
    onOpenHike: (String) -> Unit,
    onOpenSpecies: (String) -> Unit,
    onPreviousPlace: (() -> Unit)?,
    onNextPlace: (() -> Unit)?,
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val coverUrl = if (profile == null) {
        loadingCoverUrl
    } else {
        profile.visits.firstOrNull()?.coverUrl.orEmpty()
    }
    val planningOnly = profile?.outingCount == 0 || (profile == null && !loadingHasRecordedVisits)
    BackHandler(onBack = onBack)
    LazyColumn(
        Modifier.fillMaxSize().background(Parchment).pointerInput(
            profile?.locationId,
            loading,
            onPreviousPlace != null,
            onNextPlace != null,
        ) {
            if (!loading && profile != null && (onPreviousPlace != null || onNextPlace != null)) {
                val swipeThreshold = 72.dp.toPx()
                var horizontalDragDistance = 0f
                detectHorizontalDragGestures(
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        horizontalDragDistance += dragAmount
                    },
                    onDragEnd = {
                        when {
                            horizontalDragDistance <= -swipeThreshold -> onNextPlace?.invoke()
                            horizontalDragDistance >= swipeThreshold -> onPreviousPlace?.invoke()
                        }
                        horizontalDragDistance = 0f
                    },
                    onDragCancel = { horizontalDragDistance = 0f },
                )
            }
        },
        state = listState,
    ) {
        item {
            FieldPageHero(
                kicker = listOf("PLACE PROFILE", placePositionLabel).filter(String::isNotBlank).joinToString(" · "),
                title = profile?.name ?: loadingPlaceName.ifBlank { "Reading this place…" },
                subtitle = profile?.let {
                    if (it.outingCount == 0) "Live planning profile" else
                        "${it.outingCount} recorded visit${if (it.outingCount == 1) "" else "s"} · ${formatMiles(it.totalDistanceMiles)}"
                } ?: if (planningOnly) "Live planning profile" else "",
                imageUrl = coverUrl,
                imageDescription = profile?.let { "Most recent hike at ${it.name}" } ?: "Hike cover while the place profile loads",
                onBack = onBack,
            )
        }
        if (loading || profile == null) {
            item {
                FieldPageLoading(
                    title = if (planningOnly) "Checking trail conditions…" else "Gathering your field notes…",
                    detail = if (planningOnly) {
                        "Loading weather, nearby water heights, and today’s field briefing."
                    } else {
                        "Reviewing visits, seasons, and the life you recorded here."
                    },
                )
            }
        } else {
            item {
                PlaceWeatherSection(
                    placeName = profile.name,
                    forecast = profile.forecast,
                    notice = profile.liveConditionsNotice,
                    hasCoordinates = profile.latitude != null && profile.longitude != null,
                    onOpenBriefing = onOpenBriefing,
                )
            }
            item {
                RiverConditionsSection(
                    series = profile.riverGauges,
                    periodDays = riverPeriodDays,
                    loading = riverLoading,
                    hasCoordinates = profile.latitude != null && profile.longitude != null,
                    onPeriodChange = onRiverPeriodChange,
                )
            }
            if (profile.routes.isNotEmpty()) {
                item {
                    FieldSection(
                        "YOUR ROUTES HERE",
                        "Every saved GPS route from a recorded visit at this place.",
                    ) {
                        PlaceRoutePreview(
                            routes = profile.routes,
                            placeName = profile.name,
                        )
                    }
                }
            }
            if (profile.outingCount > 0) {
                item {
                    Column(Modifier.padding(horizontal = 20.dp, vertical = 28.dp)) {
                        Text("YOUR RECORD HERE", style = MaterialTheme.typography.labelMedium, color = TrailText)
                        Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            FieldNumber(profile.speciesCount.toString(), "SPECIES")
                            FieldNumber(profile.observationCount.toString(), "OBSERVATIONS")
                            FieldNumber(profile.firstVisit?.take(4).orEmpty().ifBlank { "—" }, "SINCE")
                        }
                        Text(
                            profile.guidance,
                            style = MaterialTheme.typography.bodyMedium,
                            color = Ink,
                            fontStyle = FontStyle.Italic,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(top = 18.dp),
                        )
                    }
                }
                item {
                    FieldSection("BOTANICAL ATLAS", "Explore confirmed plant photos by approximate 100 m cell, season, and supporting evidence.") {
                        TextButton(onClick = onOpenBotanicalAtlas) {
                            Text("Open botanical atlas")
                            Icon(Icons.Rounded.Explore, contentDescription = null, modifier = Modifier.padding(start = 5.dp).size(18.dp))
                        }
                    }
                }
                profile.visits.firstOrNull()?.let { latestVisit ->
                    item {
                        FieldSection("PERSONAL ROUTE COVERAGE", "Compare this outing with your earlier recorded routes. Verified mapped trail totals are unavailable here.") {
                            TextButton(onClick = { onOpenPersonalCoverage(latestVisit.hikeId) }) {
                                Text("View new ground from ${latestVisit.title}")
                                Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = null, modifier = Modifier.padding(start = 5.dp).size(18.dp))
                            }
                        }
                    }
                }
                item {
                    FieldSection("WHEN YOU VISIT", "Your recorded activity and observations by month.") {
                        SeasonalBand(profile.seasonalHistory)
                    }
                }
                if (profile.taxonCounts.isNotEmpty()) {
                    item {
                        FieldSection("LIFE RECORDED", "Open a life group to browse every distinct confirmed species recorded here.") {
                            if (profile.taxonGroups.isNotEmpty()) {
                                LifeRecordedGroups(profile.taxonGroups, onOpenSpecies)
                            } else {
                                profile.taxonCounts.forEach { (name, count) ->
                                    LifeGroupHeader(name = name, count = count, expanded = false, onClick = {})
                                }
                            }
                        }
                    }
                }
                item {
                    Text(
                        "VISIT HISTORY",
                        style = MaterialTheme.typography.labelMedium,
                        color = TrailText,
                        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 30.dp, bottom = 8.dp),
                    )
                }
                items(profile.visits, key = { it.hikeId }) { visit ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onOpenHike(visit.hikeId) }
                            .padding(horizontal = 20.dp, vertical = 15.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.width(92.dp).height(72.dp).background(Color(0xFFD0CFBD))) {
                            if (visit.coverUrl.isNotBlank()) {
                                AsyncImage(
                                    model = visit.coverUrl,
                                    contentDescription = "Cover photo for ${visit.title}",
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop,
                                )
                            } else {
                                Icon(
                                    Icons.Rounded.Park,
                                    contentDescription = null,
                                    tint = Moss.copy(alpha = 0.55f),
                                    modifier = Modifier.align(Alignment.Center).size(30.dp),
                                )
                            }
                        }
                        Column(Modifier.weight(1f).padding(start = 14.dp)) {
                            Text(visit.hikeDate, style = MaterialTheme.typography.labelMedium, color = TrailText)
                            Text(visit.title, style = MaterialTheme.typography.titleLarge, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${visit.speciesCount} species · ${visit.newSpeciesCount} new then · ${visit.cumulativeSpeciesCount} cumulative",
                                style = MaterialTheme.typography.bodyMedium,
                                color = InkMuted,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                        Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = "Open journal", tint = FernText)
                    }
                    HorizontalDivider(color = Line, modifier = Modifier.padding(start = 20.dp))
                }
                if (profile.visits.size > 5) {
                    item {
                        FieldBackToTop {
                            scope.launch { listState.animateScrollToItem(0) }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(112.dp)) }
        }
    }
}

@Composable
private fun PlaceWeatherSection(
    placeName: String,
    forecast: PlaceForecast?,
    notice: String?,
    hasCoordinates: Boolean,
    onOpenBriefing: () -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 24.dp)) {
        Text("TODAY AT $placeName", style = MaterialTheme.typography.labelMedium, color = TrailText)
        if (forecast == null) {
            Text(
                notice ?: "Live weather is temporarily unavailable.",
                style = MaterialTheme.typography.bodyMedium,
                color = InkMuted,
                modifier = Modifier.padding(top = 10.dp),
            )
        } else {
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (forecast.conditionLabel.contains("Clear", ignoreCase = true)) Icons.Rounded.WbSunny else Icons.Rounded.Cloud,
                    contentDescription = null,
                    tint = Trail,
                    modifier = Modifier.size(34.dp),
                )
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(
                        forecast.temperatureF?.let { "${it.roundToInt()}°F" } ?: "—",
                        style = MaterialTheme.typography.displayMedium,
                        color = Ink,
                    )
                    Text(forecast.conditionLabel, style = MaterialTheme.typography.titleMedium, color = FernText)
                }
                Column(horizontalAlignment = Alignment.End) {
                    forecast.days.firstOrNull()?.let { today ->
                        Text(
                            listOfNotNull(
                                today.temperatureMaxF?.let { "${it.roundToInt()}°" },
                                today.temperatureMinF?.let { "${it.roundToInt()}°" },
                            ).joinToString(" / "),
                            style = MaterialTheme.typography.titleLarge,
                            color = Ink,
                        )
                        Text("HIGH / LOW", style = MaterialTheme.typography.labelSmall, color = InkMuted)
                    }
                }
            }
            val currentDetails = buildList {
                forecast.apparentTemperatureF?.let { add("Feels ${it.roundToInt()}°F") }
                forecast.relativeHumidityPercent?.let { add("${it.roundToInt()}% humidity") }
                forecast.windSpeedMph?.let { wind ->
                    add("${wind.roundToInt()} mph wind${forecast.windGustMph?.let { ", ${it.roundToInt()} gusts" }.orEmpty()}")
                }
                forecast.cloudCoverPercent?.let { add("${it.roundToInt()}% cloud cover") }
            }
            Text(
                currentDetails.joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
                color = InkMuted,
                modifier = Modifier.padding(top = 8.dp),
            )
            forecast.observedAt?.let { observedAt ->
                Text(
                    "Updated ${formatForecastObservation(observedAt)} local",
                    style = MaterialTheme.typography.labelSmall,
                    color = InkMuted,
                    modifier = Modifier.padding(top = 5.dp),
                )
            }
            forecast.days.firstOrNull()?.let { today ->
                Row(
                    Modifier.fillMaxWidth().padding(top = 20.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    ForecastMetric(
                        value = today.precipitationProbabilityPercent?.let { "${it.roundToInt()}%" } ?: "—",
                        label = "RAIN",
                    )
                    ForecastMetric(
                        value = today.uvIndexMax?.let { String.format(Locale.US, "%.1f", it) } ?: "—",
                        label = "PEAK UV",
                    )
                    ForecastMetric(
                        value = today.sunrise?.let(::formatForecastClock) ?: "—",
                        label = "SUNRISE",
                    )
                    ForecastMetric(
                        value = today.sunset?.let(::formatForecastClock) ?: "—",
                        label = "SUNSET",
                    )
                }
            }
            Column(Modifier.fillMaxWidth().padding(top = 20.dp)) {
                forecast.planningNotes.forEach { note ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.Top) {
                        Box(Modifier.padding(top = 7.dp).size(6.dp).background(Trail, CircleShape))
                        Text(note, style = MaterialTheme.typography.bodyMedium, color = Ink, modifier = Modifier.padding(start = 10.dp))
                    }
                }
            }
            if (forecast.days.size > 1) {
                Text("NEXT FIVE DAYS", style = MaterialTheme.typography.labelSmall, color = TrailText, modifier = Modifier.padding(top = 22.dp, bottom = 6.dp))
                forecast.days.drop(1).take(5).forEach { day ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(formatForecastDay(day.date), style = MaterialTheme.typography.labelMedium, color = Ink, modifier = Modifier.width(44.dp))
                        Text(day.conditionLabel, style = MaterialTheme.typography.bodyMedium, color = Ink, modifier = Modifier.weight(1f))
                        day.precipitationProbabilityPercent?.let {
                            Text("${it.roundToInt()}% rain", style = MaterialTheme.typography.bodySmall, color = InkMuted, modifier = Modifier.padding(end = 12.dp))
                        }
                        Text(
                            listOfNotNull(
                                day.temperatureMaxF?.let { "${it.roundToInt()}°" },
                                day.temperatureMinF?.let { "${it.roundToInt()}°" },
                            ).joinToString(" / "),
                            style = MaterialTheme.typography.titleSmall,
                            color = Ink,
                        )
                    }
                    HorizontalDivider(color = Line)
                }
            }
            Text(
                "Open-Meteo forecast data · CC BY 4.0",
                style = MaterialTheme.typography.labelSmall,
                color = InkMuted,
                modifier = Modifier.padding(top = 14.dp).clickable { uriHandler.openUri("https://open-meteo.com/") },
            )
        }
        TextButton(
            onClick = onOpenBriefing,
            enabled = hasCoordinates,
            modifier = Modifier.padding(top = 12.dp),
        ) {
            Icon(Icons.Rounded.Explore, contentDescription = null, modifier = Modifier.size(18.dp))
            Text("What might I see today?", modifier = Modifier.padding(start = 7.dp))
        }
    }
    HorizontalDivider(color = Line)
}

@Composable
private fun ForecastMetric(value: String, label: String) {
    Column {
        Text(value, style = MaterialTheme.typography.titleMedium, color = FernText)
        Text(label, style = MaterialTheme.typography.labelSmall, color = InkMuted)
    }
}

@Composable
private fun RiverConditionsSection(
    series: List<RiverGaugeSeries>,
    periodDays: Int,
    loading: Boolean,
    hasCoordinates: Boolean,
    onPeriodChange: (Int) -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 24.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("WATER HEIGHT", style = MaterialTheme.typography.labelMedium, color = TrailText)
                Text("Closest active USGS water gauges, plus any you follow nearby.", style = MaterialTheme.typography.bodyMedium, color = Ink, modifier = Modifier.padding(top = 4.dp))
            }
            listOf(7, 30).forEach { days ->
                TextButton(
                    onClick = { onPeriodChange(days) },
                    enabled = !loading,
                    modifier = Modifier
                        .padding(start = 3.dp)
                        .background(if (periodDays == days) Lichen else Color.Transparent, CircleShape),
                ) {
                    Text("${days}D")
                }
            }
        }
        if (loading) {
            Row(Modifier.fillMaxWidth().padding(vertical = 28.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(22.dp), color = Trail, strokeWidth = 2.dp)
                Text("Reading the last $periodDays days from USGS…", style = MaterialTheme.typography.bodyMedium, color = InkMuted, modifier = Modifier.padding(start = 12.dp))
            }
        } else if (series.isEmpty()) {
            Text(
                if (hasCoordinates) {
                    "No active USGS water gauges were found within 30 miles of this place."
                } else {
                    "Add coordinates to this place to find nearby USGS water gauges."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = InkMuted,
                modifier = Modifier.padding(top = 18.dp),
            )
        } else {
            AnimatedContent(targetState = periodDays, label = "river-period") { animatedPeriod ->
                Column {
                    series.forEachIndexed { index, gaugeSeries ->
                        if (index > 0) HorizontalDivider(color = Line)
                        RiverGaugeSummary(
                            series = gaugeSeries,
                            onOpenSource = {
                                val usgsPeriod = if (animatedPeriod >= 30) "P30D" else "P7D"
                                uriHandler.openUri(
                                    "https://waterdata.usgs.gov/monitoring-location/${gaugeSeries.gauge.siteId}/" +
                                        "#dataTypeId=continuous-00065-0&period=$usgsPeriod",
                                )
                            },
                        )
                    }
                }
            }
            Text(
                "USGS water height (parameter 00065). Values may be provisional; a height at one site cannot be compared directly with another or treated as a crossing-safety rating.",
                style = MaterialTheme.typography.bodySmall,
                color = InkMuted,
                modifier = Modifier.padding(top = 14.dp),
            )
        }
    }
    HorizontalDivider(color = Line)
}

@Composable
private fun RiverGaugeSummary(series: RiverGaugeSeries, onOpenSource: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 18.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Icon(Icons.Rounded.WaterDrop, contentDescription = null, tint = Trail, modifier = Modifier.padding(top = 3.dp).size(22.dp))
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text(series.gauge.name, style = MaterialTheme.typography.titleMedium, color = Ink)
                Text(
                    listOfNotNull(
                        series.gauge.siteId,
                        series.distanceMiles?.let { String.format(Locale.US, "%.0f mi away", it) },
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = InkMuted,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            series.currentHeightFeet?.let {
                Column(horizontalAlignment = Alignment.End) {
                    Text(String.format(Locale.US, "%.2f ft", it), style = MaterialTheme.typography.headlineSmall, color = FernText)
                    Text("CURRENT", style = MaterialTheme.typography.labelSmall, color = InkMuted)
                }
            }
        }
        if (series.errorMessage != null) {
            Text(series.errorMessage, style = MaterialTheme.typography.bodyMedium, color = InkMuted, modifier = Modifier.padding(top = 12.dp, start = 32.dp))
        } else {
            RiverSparkline(series, Modifier.fillMaxWidth().height(82.dp).padding(top = 14.dp))
            val change = series.changeFeet
            val trend = riverPeriodTrendLabel(change, series.periodDays)
            Text(
                buildString {
                    append(trend)
                    if (series.minimumHeightFeet != null && series.maximumHeightFeet != null) {
                        append(" · ")
                        append(String.format(Locale.US, "%.2f–%.2f ft range", series.minimumHeightFeet, series.maximumHeightFeet))
                    }
                },
                style = MaterialTheme.typography.bodyMedium,
                color = Ink,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(top = 8.dp),
            )
            Text(
                "Latest ${series.observedAt?.let(::formatGaugeObservation).orEmpty()}${if (series.readings.lastOrNull()?.provisional == true) " · provisional" else ""}",
                style = MaterialTheme.typography.bodySmall,
                color = InkMuted,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        TextButton(onClick = onOpenSource, modifier = Modifier.padding(top = 4.dp)) {
            Text("Open USGS station")
            Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = null, modifier = Modifier.padding(start = 4.dp).size(16.dp))
        }
    }
}

@Composable
private fun RiverSparkline(series: RiverGaugeSeries, modifier: Modifier = Modifier) {
    val readings = series.readings
    Canvas(modifier) {
        if (readings.size < 2) return@Canvas
        val minimum = readings.minOf { it.heightFeet }
        val maximum = readings.maxOf { it.heightFeet }
        val spread = (maximum - minimum).takeIf { it > 0.001 } ?: 1.0
        val sampleStep = (readings.size / 220).coerceAtLeast(1)
        val sampled = readings.filterIndexed { index, _ -> index % sampleStep == 0 }.toMutableList()
        if (sampled.lastOrNull() != readings.last()) sampled += readings.last()
        val path = Path()
        sampled.forEachIndexed { index, reading ->
            val x = if (sampled.size == 1) 0f else size.width * index / (sampled.size - 1)
            val normalized = ((reading.heightFeet - minimum) / spread).toFloat()
            val y = size.height - normalized * (size.height - 6.dp.toPx()) - 3.dp.toPx()
            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawLine(Line, start = androidx.compose.ui.geometry.Offset(0f, size.height - 2.dp.toPx()), end = androidx.compose.ui.geometry.Offset(size.width, size.height - 2.dp.toPx()), strokeWidth = 1.dp.toPx())
        drawPath(path, color = Trail, style = Stroke(width = 2.5.dp.toPx()))
    }
}

private fun formatForecastDay(value: String): String = runCatching {
    LocalDate.parse(value).format(DateTimeFormatter.ofPattern("EEE", Locale.US)).uppercase(Locale.US)
}.getOrDefault(value.take(3).uppercase(Locale.US))

private fun formatBriefingDate(value: String): String = runCatching {
    LocalDate.parse(value).format(DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US)).uppercase(Locale.US)
}.getOrDefault(value)

private fun formatForecastClock(value: String): String = runCatching {
    LocalDateTime.parse(value).format(DateTimeFormatter.ofPattern("h:mm a", Locale.US))
}.getOrDefault(value.substringAfter('T', value))

private fun formatForecastObservation(value: String): String = runCatching {
    LocalDateTime.parse(value).format(DateTimeFormatter.ofPattern("MMM d, h:mm a", Locale.US))
}.getOrDefault(value.substringAfter('T', value))

internal fun riverPeriodTrendLabel(changeFeet: Double?, periodDays: Int): String = when {
    changeFeet == null -> "Net change over $periodDays days unavailable"
    changeFeet > 0.05 -> "Up ${String.format(Locale.US, "+%.2f ft", changeFeet)} over $periodDays days"
    changeFeet < -0.05 -> "Down ${String.format(Locale.US, "%.2f ft", changeFeet)} over $periodDays days"
    else -> "Little net change over $periodDays days"
}

private fun formatGaugeObservation(value: String): String = runCatching {
    OffsetDateTime.parse(value).atZoneSameInstant(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("MMM d, h:mm a", Locale.US))
}.getOrDefault(value)

@Composable
internal fun FieldBriefingScreen(
    briefing: FieldBriefing?,
    loading: Boolean,
    onBack: () -> Unit,
    onOpenSightings: (BriefingItem) -> Unit,
    onLifeGroupsChanged: (List<String>) -> Unit,
    onResearchQuestionAction: (String, String, String?) -> Unit = { _, _, _ -> },
) {
    var previewItem by remember { mutableStateOf<BriefingItem?>(null) }
    var selectedLifeGroups by rememberSaveable(briefing?.areaId, briefing?.targetDate) {
        mutableStateOf(emptyList<String>())
    }
    var lifeFilterOpen by remember { mutableStateOf(false) }
    val visibleSections = briefing?.sections.orEmpty().mapNotNull { section ->
        val visibleItems = section.items.filter { item ->
            selectedLifeGroups.isEmpty() || selectedLifeGroups.any {
                it.equals(item.iconicTaxonName, ignoreCase = true)
            }
        }
        section.copy(items = visibleItems).takeIf { visibleItems.isNotEmpty() }
    }
    val coverSpecies = briefing?.sections.orEmpty()
        .flatMap { it.items }
        .firstOrNull { it.referencePhotoUrl.isNotBlank() }
    BackHandler(onBack = onBack)
    LazyColumn(Modifier.fillMaxSize().background(Parchment)) {
        item {
            FieldPageHero(
                kicker = "FIELD BRIEFING · ${briefing?.targetDate?.let(::formatBriefingDate).orEmpty()}",
                title = "What might I see today?",
                subtitle = briefing?.areaName.orEmpty(),
                imageUrl = coverSpecies?.referencePhotoUrl.orEmpty(),
                imageDescription = coverSpecies?.let { "${it.commonName}, the first illustrated species in today's briefing" }
                    ?: "Field briefing cover",
                onBack = onBack,
            )
        }
        if (loading || briefing == null) {
            item {
                FieldPageLoading(
                    title = "Preparing today’s field briefing…",
                    detail = "Matching the season with nearby reports and your own field records.",
                )
            }
        } else {
            item {
                Column(Modifier.fillMaxWidth().padding(20.dp)) {
                    Text("BRIEFING SCOPE", style = MaterialTheme.typography.labelMedium, color = TrailText)
                    Text(
                        listOf(
                            briefing.sourceProvider.replace("HikeJournal", "Your journal"),
                            "within ${briefing.radiusKm} km",
                            briefing.periodLabel,
                        ).filter(String::isNotBlank).joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium,
                        color = InkMuted,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    Text(
                        briefing.guidance,
                        style = MaterialTheme.typography.bodyMedium,
                        fontStyle = FontStyle.Italic,
                        fontWeight = FontWeight.Medium,
                        color = Ink,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
            }
            item {
                Row(
                    Modifier.fillMaxWidth().background(Paper).padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("LIFE GROUP", style = MaterialTheme.typography.labelMedium, color = TrailText)
                        Text(
                            if (selectedLifeGroups.isEmpty()) "Every recommendation" else "Filtered briefing",
                            style = MaterialTheme.typography.bodyMedium,
                            color = InkMuted,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    TextButton(onClick = { lifeFilterOpen = true }) {
                        Text(iconicTaxonLabel(selectedLifeGroups))
                        Icon(
                            Icons.Rounded.KeyboardArrowDown,
                            contentDescription = "Choose a life group",
                            modifier = Modifier.padding(start = 3.dp).size(18.dp),
                        )
                    }
                }
                if (loading) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = Moss,
                        trackColor = Line,
                    )
                }
            }
            if (briefing.researchQuestions.isNotEmpty()) {
                item {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 24.dp)) {
                        Text("YOUR OPEN FIELD QUESTIONS", style = MaterialTheme.typography.labelMedium, color = TrailText)
                        Text("Bring these observations back outside", style = MaterialTheme.typography.headlineSmall, color = Ink, modifier = Modifier.padding(top = 4.dp))
                    }
                }
                items(briefing.researchQuestions, key = { "question:" + it.id }) { question ->
                    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        question.anchorPhotoThumbnailUrl.takeIf(String::isNotBlank)?.let { imageUrl ->
                            AsyncImage(
                                model = imageUrl,
                                contentDescription = "Previous evidence photo",
                                modifier = Modifier.fillMaxWidth().height(170.dp).clip(RoundedCornerShape(4.dp)).background(Line),
                                contentScale = ContentScale.Crop,
                            )
                        }
                        Text(question.question, style = MaterialTheme.typography.titleMedium, color = Ink)
                        if (question.tentativeName.isNotBlank()) {
                            Text(question.tentativeName, style = MaterialTheme.typography.bodySmall, color = TrailText)
                        }
                        if (question.evidence.isNotBlank()) {
                            Text(question.evidence, style = MaterialTheme.typography.bodySmall, color = InkMuted)
                        }
                        Text(
                            if (question.status == "snoozed") "Snoozed · reopen to bring this question back." else "This private question is linked to your records here.",
                            style = MaterialTheme.typography.labelSmall,
                            color = InkMuted,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (question.status == "snoozed") {
                                TextButton(onClick = { onResearchQuestionAction(question.id, "reopen", null) }) { Text("Reopen") }
                            } else {
                                TextButton(onClick = {
                                    onResearchQuestionAction(question.id, "snooze", java.time.LocalDate.now().plusDays(14).toString())
                                }) { Text("Snooze") }
                                TextButton(onClick = { onResearchQuestionAction(question.id, "resolve", null) }) { Text("Resolve") }
                            }
                            TextButton(onClick = { onResearchQuestionAction(question.id, "dismiss", null) }) { Text("Dismiss") }
                        }
                    }
                    HorizontalDivider(color = Line, modifier = Modifier.padding(horizontal = 20.dp))
                }
            }
            visibleSections.forEach { section ->
                item {
                    Text(
                        section.title,
                        style = MaterialTheme.typography.headlineSmall,
                        color = Ink,
                        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 28.dp, bottom = 4.dp),
                    )
                    Text(
                        "${section.items.size} field note${if (section.items.size == 1) "" else "s"}",
                        style = MaterialTheme.typography.labelMedium,
                        color = TrailText,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp),
                    )
                }
                items(section.items, key = { "${section.title}:${it.key}" }) { item ->
                    BriefingRow(
                        item = item,
                        onOpenSpecies = { previewItem = item },
                        onOpenSightings = { onOpenSightings(item) },
                    )
                }
            }
            if (visibleSections.isEmpty()) {
                item {
                    Text(
                        "No ${iconicTaxonLabel(selectedLifeGroups).lowercase(Locale.US)} appear in today’s briefing.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = InkMuted,
                        modifier = Modifier.padding(20.dp),
                    )
                }
            }
            item { Spacer(Modifier.height(112.dp)) }
        }
    }
    previewItem?.let { item ->
        DiscoveryTaxonPreviewDialog(
            taxon = item.toDiscoveryTaxon(),
            onMap = item.taxonId?.let { { onOpenSightings(item) } },
            onDismiss = { previewItem = null },
        )
    }
    if (lifeFilterOpen) {
        NearbyLifeFilterSheet(
            selectedGroups = selectedLifeGroups,
            onApply = {
                selectedLifeGroups = it
                lifeFilterOpen = false
                onLifeGroupsChanged(it)
            },
            onDismiss = { lifeFilterOpen = false },
        )
    }
}

@Composable
private fun BriefingRow(
    item: BriefingItem,
    onOpenSpecies: () -> Unit,
    onOpenSightings: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 15.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(94.dp).background(Color(0xFFD0CFBD)).clickable(
                    enabled = item.referencePhotoUrl.isNotBlank(),
                    onClick = onOpenSpecies,
                ),
            ) {
                if (item.referencePhotoUrl.isNotBlank()) {
                    AsyncImage(
                        model = item.referencePhotoUrl,
                        contentDescription = item.commonName,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                } else {
                    Icon(
                        lifeGroupIcon(item.iconicTaxonName),
                        contentDescription = null,
                        tint = Moss.copy(alpha = 0.55f),
                        modifier = Modifier.align(Alignment.Center).size(34.dp),
                    )
                }
            }
            Column(Modifier.weight(1f).padding(start = 14.dp).clickable(onClick = onOpenSpecies)) {
                Text(item.commonName, style = MaterialTheme.typography.titleLarge, color = Ink)
                if (item.scientificName.isNotBlank()) {
                    Text(item.scientificName, style = MaterialTheme.typography.bodyMedium, color = FernText, fontStyle = FontStyle.Italic)
                }
                val credit = listOf(item.referencePhotoAttribution, item.referencePhotoLicenseCode)
                    .filter(String::isNotBlank)
                    .joinToString(" · ")
                if (credit.isNotBlank()) {
                    Text(
                        credit,
                        style = MaterialTheme.typography.labelMedium,
                        color = InkMuted,
                        modifier = Modifier.padding(top = 4.dp),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        item.reasons.forEach { reason ->
            Text(
                "· $reason",
                style = MaterialTheme.typography.bodyMedium,
                color = Ink,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        Row(Modifier.fillMaxWidth().padding(top = 7.dp), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onOpenSpecies) { Text("Species details") }
            if (item.taxonId != null) {
                TextButton(onClick = onOpenSightings) {
                    Icon(Icons.Rounded.Map, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text("iNaturalist map", modifier = Modifier.padding(start = 6.dp))
                }
            }
        }
    }
    HorizontalDivider(color = Line, modifier = Modifier.padding(start = 20.dp))
}

@Composable
private fun LifeRecordedGroups(groups: List<PlaceTaxonGroup>, onOpenSpecies: (String) -> Unit) {
    var expanded by remember(groups) { mutableStateOf(setOf<String>()) }
    groups.forEach { group ->
        val isExpanded = group.name in expanded
        LifeGroupHeader(
            name = group.name,
            count = group.count,
            expanded = isExpanded,
            onClick = {
                expanded = if (isExpanded) expanded - group.name else expanded + group.name
            },
        )
        AnimatedVisibility(
            visible = isExpanded,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically(),
        ) {
            Column(Modifier.fillMaxWidth().padding(start = 50.dp, bottom = 10.dp)) {
                group.species.forEach { species ->
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable(enabled = species.key.isNotBlank()) { onOpenSpecies(species.key) }
                            .padding(vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(44.dp).clip(CircleShape).background(Color(0xFFD0CFBD))) {
                            if (species.referencePhotoUrl.isNotBlank()) {
                                AsyncImage(
                                    model = species.referencePhotoUrl,
                                    contentDescription = species.commonName,
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop,
                                )
                            } else {
                                Icon(
                                    lifeGroupIcon(group.name),
                                    contentDescription = null,
                                    tint = Moss.copy(alpha = 0.55f),
                                    modifier = Modifier.align(Alignment.Center).size(20.dp),
                                )
                            }
                        }
                        Column(Modifier.weight(1f).padding(start = 11.dp)) {
                            Text(species.commonName, style = MaterialTheme.typography.bodyLarge, color = Ink)
                            Text(
                                listOf(
                                    species.scientificName,
                                    "${species.encounterCount} encounter${if (species.encounterCount == 1) "" else "s"}",
                                ).filter(String::isNotBlank).joinToString(" · "),
                                style = MaterialTheme.typography.bodyMedium,
                                color = InkMuted,
                                fontStyle = FontStyle.Italic,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowForward,
                            contentDescription = "Open ${species.commonName} in the species log",
                            tint = FernText,
                            modifier = Modifier.padding(horizontal = 10.dp).size(18.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LifeGroupHeader(name: String, count: Int, expanded: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(38.dp).background(Color(0xFFE0E7D8), CircleShape), contentAlignment = Alignment.Center) {
            Icon(lifeGroupIcon(name), contentDescription = null, tint = Moss, modifier = Modifier.size(22.dp))
        }
        Text(friendlyTaxon(name), style = MaterialTheme.typography.bodyLarge, color = Ink, modifier = Modifier.weight(1f).padding(start = 12.dp))
        Text(count.toString(), style = MaterialTheme.typography.titleMedium, color = FernText)
        Icon(
            Icons.Rounded.KeyboardArrowDown,
            contentDescription = if (expanded) "Collapse" else "Expand",
            tint = InkMuted,
            modifier = Modifier.padding(start = 6.dp).rotate(if (expanded) 180f else 0f),
        )
    }
}

@Composable
internal fun HikeComparisonScreen(
    comparison: HikeComparison?,
    loading: Boolean,
    coverUrl: String,
    onBack: () -> Unit,
    onOpenSpecies: (String) -> Unit,
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val latestHike = comparison?.let {
        if (it.hikeA.hikeDate >= it.hikeB.hikeDate) it.hikeA else it.hikeB
    }
    BackHandler(onBack = onBack)
    LazyColumn(Modifier.fillMaxSize().background(Parchment), state = listState) {
        item {
            FieldPageHero(
                kicker = "FIELD JOURNAL COMPARISON",
                title = "What changed between these visits?",
                subtitle = comparison?.let { "${it.hikeA.hikeDate}  ↔  ${it.hikeB.hikeDate}" }.orEmpty(),
                imageUrl = coverUrl,
                imageDescription = latestHike?.let { "Cover photo from ${it.title}, the most recent compared hike" }
                    ?: "Field journal comparison cover",
                onBack = onBack,
            )
        }
        if (loading || comparison == null) {
            item {
                Box(Modifier.fillMaxWidth().padding(56.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Trail)
                }
            }
        } else {
            item {
                Row(Modifier.fillMaxWidth().padding(20.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    ComparisonColumn(comparison.hikeA, Modifier.weight(1f))
                    Box(Modifier.width(1.dp).height(150.dp).background(Line))
                    ComparisonColumn(comparison.hikeB, Modifier.weight(1f))
                }
            }
            item {
                Text(
                    comparison.guidance,
                    style = MaterialTheme.typography.bodySmall,
                    fontStyle = FontStyle.Italic,
                    color = InkMuted,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
            }
            comparison.routeOverlap?.let { overlap ->
                item { RouteOverlapSection(overlap, comparison.hikeA.title, comparison.hikeB.title) }
            }
            if (comparison.weatherA != null || comparison.weatherB != null) {
                item {
                    FieldSection("CONDITIONS", "Historical weather summarized over each recorded hike interval.") {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            ComparisonWeatherColumn(
                                label = comparison.hikeA.hikeDate,
                                weather = comparison.weatherA,
                                modifier = Modifier.weight(1f),
                            )
                            ComparisonWeatherColumn(
                                label = comparison.hikeB.hikeDate,
                                weather = comparison.weatherB,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Text(
                            "Open-Meteo weather data · CC BY 4.0",
                            style = MaterialTheme.typography.labelSmall,
                            color = InkMuted,
                            modifier = Modifier.padding(top = 14.dp),
                        )
                    }
                }
            }
            item { SpeciesDifference("RECORDED ON BOTH", comparison.shared, onOpenSpecies) }
            item { SpeciesDifference("ONLY ON ${comparison.hikeA.hikeDate}", comparison.onlyA, onOpenSpecies) }
            item { SpeciesDifference("ONLY ON ${comparison.hikeB.hikeDate}", comparison.onlyB, onOpenSpecies) }
            item {
                FieldBackToTop {
                    scope.launch { listState.animateScrollToItem(0) }
                }
            }
            item { Spacer(Modifier.height(60.dp)) }
        }
    }
}

@Composable
private fun RouteOverlapSection(overlap: com.hikejournal.app.data.RouteOverlap, titleA: String, titleB: String) {
    var selectedSectionId by remember(overlap.segments) {
        mutableStateOf(overlap.segments.firstOrNull()?.id)
    }
    FieldSection("ROUTE OVERLAP", "Recorded distance compared in both directions; repeated laps count as traveled distance.") {
        if (!overlap.reliable || overlap.headlinePercent == null) {
            Text(overlap.guidance, style = MaterialTheme.typography.bodyMedium, color = InkMuted)
            return@FieldSection
        }
        Text("${overlap.headlinePercent.toInt()}% route overlap", style = MaterialTheme.typography.titleLarge, color = Ink)
        Text(
            "${titleA}: ${overlap.routeAMatchedMeters.metersAsMiles()} of ${overlap.routeALengthMeters.metersAsMiles()} miles matched (${overlap.routeAPercent?.toInt() ?: 0}%).  " +
                "${titleB}: ${overlap.routeBMatchedMeters.metersAsMiles()} of ${overlap.routeBLengthMeters.metersAsMiles()} miles matched (${overlap.routeBPercent?.toInt() ?: 0}%).",
            style = MaterialTheme.typography.bodySmall,
            color = InkMuted,
            modifier = Modifier.padding(top = 6.dp),
        )
        RouteOverlapSketch(overlap)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
            Text("■ Shared", color = Color(0xFF176B54), style = MaterialTheme.typography.labelSmall)
            Text("■ ${titleA}", color = Color(0xFFB46C27), style = MaterialTheme.typography.labelSmall)
            Text("■ ${titleB}", color = Color(0xFF4379A8), style = MaterialTheme.typography.labelSmall)
            Text("┄ Unclear", color = Color(0xFF8D7254), style = MaterialTheme.typography.labelSmall)
        }
        if (overlap.segments.isNotEmpty()) {
            Text("ROUTE SECTIONS", style = MaterialTheme.typography.labelSmall, color = InkMuted, modifier = Modifier.padding(top = 12.dp))
            overlap.segments.forEach { segment ->
                val title = when (segment.state) {
                    "shared" -> "Shared section"
                    "unclear" -> "Unclear section"
                    else -> if (segment.route == "a") "$titleA only" else "$titleB only"
                }
                Row(
                    Modifier.fillMaxWidth().clickable { selectedSectionId = segment.id }.padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(title, style = MaterialTheme.typography.bodyMedium, color = if (selectedSectionId == segment.id) TrailText else Ink)
                    Text("${segment.distanceMeters.metersAsMiles()} mi", style = MaterialTheme.typography.labelMedium, color = InkMuted)
                }
                HorizontalDivider(color = Line)
            }
            overlap.segments.firstOrNull { it.id == selectedSectionId }?.let { segment ->
                Text(
                    "${segment.distanceMeters.metersAsMiles()} miles recorded along this ${segment.state} section.",
                    style = MaterialTheme.typography.bodySmall,
                    color = InkMuted,
                    modifier = Modifier.padding(top = 8.dp),
                )
                if (segment.nearbyPhotos.isEmpty()) {
                    Text("No geotagged photo evidence was recorded near this section.", style = MaterialTheme.typography.bodySmall, color = InkMuted)
                } else {
                    segment.nearbyPhotos.forEach { photo ->
                        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            AsyncImage(
                                model = photo.url,
                                contentDescription = "Photo near route section",
                                modifier = Modifier.size(54.dp).clip(RoundedCornerShape(4.dp)),
                            )
                            Column(Modifier.padding(start = 10.dp)) {
                                Text(photo.speciesNames.joinToString().ifBlank { photo.caption.ifBlank { "Journal photo" } }, style = MaterialTheme.typography.bodySmall, color = Ink)
                                Text("${photo.distanceMeters.toInt()} m from route", style = MaterialTheme.typography.labelSmall, color = InkMuted)
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun Double.metersAsMiles(): String = String.format(Locale.US, "%.1f", this / 1609.344)

@Composable
private fun RouteOverlapSketch(overlap: com.hikejournal.app.data.RouteOverlap) {
    val points = overlap.segments.flatMap { it.coordinates }
    if (points.isEmpty()) return
    val minLat = points.minOf { it.latitude }
    val maxLat = points.maxOf { it.latitude }
    val minLng = points.minOf { it.longitude }
    val maxLng = points.maxOf { it.longitude }
    val latRange = (maxLat - minLat).coerceAtLeast(0.00001)
    val lngRange = (maxLng - minLng).coerceAtLeast(0.00001)
    Canvas(Modifier.fillMaxWidth().height(180.dp).padding(vertical = 8.dp)) {
        overlap.segments.forEach { segment ->
            if (segment.coordinates.size < 2) return@forEach
            val path = Path()
            segment.coordinates.forEachIndexed { index, point ->
                val x = ((point.longitude - minLng) / lngRange).toFloat() * size.width
                val y = size.height - ((point.latitude - minLat) / latRange).toFloat() * size.height
                if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            val color = when (segment.state) {
                "shared" -> Color(0xFF176B54)
                "unclear" -> Color(0xFF8D7254)
                else -> if (segment.route == "a") Color(0xFFB46C27) else Color(0xFF4379A8)
            }
            drawPath(
                path,
                color,
                style = Stroke(
                    width = 5f,
                    pathEffect = if (segment.state == "unclear") androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(10f, 7f)) else null,
                ),
            )
        }
    }
}

@Composable
private fun ComparisonWeatherColumn(label: String, weather: WeatherSnapshot?, modifier: Modifier = Modifier) {
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Cloud, contentDescription = null, tint = Trail, modifier = Modifier.size(20.dp))
            Text(label, style = MaterialTheme.typography.labelSmall, color = TrailText, modifier = Modifier.padding(start = 6.dp))
        }
        if (weather == null) {
            Text("Not enriched", style = MaterialTheme.typography.bodyMedium, color = InkMuted, modifier = Modifier.padding(top = 8.dp))
        } else {
            Text(weatherTemperature(weather), style = MaterialTheme.typography.titleLarge, color = Ink, modifier = Modifier.padding(top = 7.dp))
            Text(weather.conditionLabel, style = MaterialTheme.typography.bodyMedium, color = Fern)
            weather.precipitationTotalMm?.let {
                Text("${String.format(Locale.US, "%.2f", it / 25.4)} in rain", style = MaterialTheme.typography.bodySmall, color = InkMuted)
            }
            weather.relativeHumidityMeanPercent?.let {
                Text("${it.roundToInt()}% avg humidity", style = MaterialTheme.typography.bodySmall, color = InkMuted)
            }
        }
    }
}

private fun weatherTemperature(weather: WeatherSnapshot): String {
    fun fahrenheit(value: Double): Int = (value * 9 / 5 + 32).roundToInt()
    return when {
        weather.temperatureMinC != null && weather.temperatureMaxC != null ->
            "${fahrenheit(weather.temperatureMinC)}–${fahrenheit(weather.temperatureMaxC)}°F"
        weather.temperatureMeanC != null -> "${fahrenheit(weather.temperatureMeanC)}°F"
        else -> "Temperature unavailable"
    }
}

@Composable
private fun ComparisonColumn(hike: ComparisonHike, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(hike.hikeDate, style = MaterialTheme.typography.labelSmall, color = TrailText)
        Text(hike.title, style = MaterialTheme.typography.titleLarge, color = Ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(hike.locationName, style = MaterialTheme.typography.bodySmall, color = InkMuted, maxLines = 1)
        Spacer(Modifier.height(12.dp))
        Text("${hike.speciesCount} species", style = MaterialTheme.typography.titleMedium, color = Fern)
        Text("${hike.observationCount} observations", style = MaterialTheme.typography.bodyMedium, color = InkMuted)
        Text(formatMiles(hike.distanceMiles ?: 0.0), style = MaterialTheme.typography.bodyMedium, color = InkMuted)
    }
}

@Composable
private fun SpeciesDifference(
    title: String,
    species: List<ComparisonSpecies>,
    onOpenSpecies: (String) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 20.dp)) {
        Text(title, style = MaterialTheme.typography.labelSmall, color = TrailText)
        if (species.isEmpty()) {
            Text("No confirmed species in this group.", style = MaterialTheme.typography.bodyMedium, color = InkMuted, modifier = Modifier.padding(top = 10.dp))
        } else {
            species.forEach { item ->
                Row(
                    Modifier.fillMaxWidth()
                        .clickable(enabled = item.key.isNotBlank()) { onOpenSpecies(item.key) }
                        .padding(vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(54.dp).clip(CircleShape).background(Color(0xFFD0CFBD))) {
                        if (item.referencePhotoUrl.isNotBlank()) {
                            AsyncImage(
                                model = item.referencePhotoUrl,
                                contentDescription = item.commonName,
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop,
                            )
                        } else {
                            Icon(
                                lifeGroupIcon(item.iconicTaxonName),
                                contentDescription = null,
                                tint = Moss.copy(alpha = 0.55f),
                                modifier = Modifier.align(Alignment.Center).size(24.dp),
                            )
                        }
                    }
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(item.commonName, style = MaterialTheme.typography.bodyLarge, color = Ink)
                        Text(item.scientificName, style = MaterialTheme.typography.bodySmall, color = InkMuted, fontStyle = FontStyle.Italic)
                    }
                    Icon(
                        Icons.AutoMirrored.Rounded.ArrowForward,
                        contentDescription = "Open ${item.commonName} in the species log",
                        tint = FernText,
                        modifier = Modifier.padding(start = 10.dp).size(18.dp),
                    )
                }
            }
        }
    }
    HorizontalDivider(color = Line)
}

@Composable
internal fun SeasonalBand(history: SeasonalHistory, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            history.months.take(12).forEach { month ->
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        Modifier.fillMaxWidth().height((8 + 34 * month.relativeIntensity).dp)
                            .background(
                                if (month.count > 0) Trail.copy(alpha = 0.35f + (month.relativeIntensity * 0.65f).toFloat())
                                else Line,
                            ),
                    )
                    Text(month.label.take(1), style = MaterialTheme.typography.labelMedium, color = Ink, modifier = Modifier.padding(top = 5.dp))
                }
            }
        }
        if (history.observationCount == 0) {
            Text("No dated observations yet.", style = MaterialTheme.typography.bodyMedium, color = InkMuted, modifier = Modifier.padding(top = 10.dp))
        }
    }
}

@Composable
private fun FieldPageHero(
    kicker: String,
    title: String,
    subtitle: String,
    onBack: () -> Unit,
    imageUrl: String = "",
    imageDescription: String = title,
) {
    PatternedForestSurface(Modifier.fillMaxWidth().heightIn(min = 360.dp)) {
        if (imageUrl.isNotBlank()) {
            AsyncImage(
                model = ImageRequest.Builder(LocalContext.current)
                    .data(imageUrl)
                    .crossfade(220)
                    .build(),
                contentDescription = imageDescription,
                modifier = Modifier.matchParentSize(),
                contentScale = ContentScale.Crop,
            )
        }
        Box(
            Modifier.matchParentSize().background(
                Brush.verticalGradient(
                    listOf(Color(0xA3131D17), Color(0x22131D17), Color(0xE6111A14)),
                ),
            ),
        )
        FilledIconButton(
            onClick = onBack,
            modifier = Modifier.statusBarsPadding().padding(10.dp),
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color(0xB0142119)),
        ) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = Paper)
        }
        Column(Modifier.align(Alignment.BottomStart).statusBarsPadding()
            .padding(start = 20.dp, end = 20.dp, top = 60.dp, bottom = 24.dp)) {
            BrandWordmark(Modifier.width(168.dp).height(54.dp))
            Text(
                kicker,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                color = Color(0xFFF1C37A),
                modifier = Modifier.padding(top = 14.dp),
            )
            Text(title, style = MaterialTheme.typography.headlineLarge, color = Paper, modifier = Modifier.padding(top = 4.dp))
            if (subtitle.isNotBlank()) {
                Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.LocationOn, contentDescription = null, tint = Paper, modifier = Modifier.size(18.dp))
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Paper,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(start = 5.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun FieldPageLoading(title: String, detail: String) {
    Row(
        Modifier.fillMaxWidth().background(Paper).padding(horizontal = 20.dp, vertical = 28.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(52.dp).background(Color(0xFFE0E7D8), CircleShape), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(Modifier.size(34.dp), color = Trail, strokeWidth = 2.dp)
            Icon(Icons.Rounded.LocalFlorist, contentDescription = null, tint = Moss, modifier = Modifier.size(18.dp))
        }
        Column(Modifier.weight(1f).padding(start = 16.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, color = Ink)
            Text(
                detail,
                style = MaterialTheme.typography.bodyMedium,
                color = InkMuted,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(top = 3.dp),
            )
        }
    }
    HorizontalDivider(color = Line)
}

@Composable
internal fun FieldBackToTop(onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 22.dp),
        horizontalArrangement = Arrangement.Center,
    ) {
        TextButton(onClick = onClick) {
            Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = null, modifier = Modifier.size(20.dp))
            Text("Back to top", modifier = Modifier.padding(start = 5.dp))
        }
    }
}

@Composable
private fun FieldSection(kicker: String, subtitle: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 24.dp)) {
        Text(kicker, style = MaterialTheme.typography.labelMedium, color = TrailText)
        Text(
            subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = Ink,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(top = 4.dp, bottom = 18.dp),
        )
        content()
    }
    HorizontalDivider(color = Line)
}

@Composable
private fun FieldNumber(value: String, label: String) {
    Column(horizontalAlignment = Alignment.Start) {
        Text(value, style = MaterialTheme.typography.headlineMedium, color = FernText, fontWeight = FontWeight.Bold)
        Text(label, style = MaterialTheme.typography.labelMedium, color = InkMuted)
    }
}

private fun formatMiles(value: Double): String = String.format(Locale.US, "%.1f mi", value)

private fun friendlyTaxon(value: String): String = when (value.lowercase(Locale.US)) {
    "plantae" -> "Plants"
    "aves" -> "Birds"
    "mammalia" -> "Mammals"
    "fungi" -> "Fungi"
    "insecta" -> "Insects"
    "arachnida" -> "Arachnids"
    "reptilia" -> "Reptiles"
    "amphibia" -> "Amphibians"
    "actinopterygii" -> "Fish"
    "mollusca" -> "Mollusks"
    "animalia" -> "Other animals"
    else -> value.ifBlank { "Other" }
}

private fun lifeGroupIcon(value: String): ImageVector = when (value.lowercase(Locale.US)) {
    "plantae" -> Icons.Rounded.LocalFlorist
    "aves" -> Icons.Rounded.FlutterDash
    "mammalia", "reptilia", "amphibia", "actinopterygii", "mollusca", "animalia" -> Icons.Rounded.Pets
    "fungi" -> Icons.Rounded.Park
    "insecta", "arachnida" -> Icons.Rounded.BugReport
    else -> Icons.Rounded.Explore
}
