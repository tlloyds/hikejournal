package com.hikejournal.app.data

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.round

data class Hike(
    val id: String,
    val title: String,
    val hikeDate: String,
    val distanceMiles: Double?,
    val durationSeconds: Long? = null,
    val routeStartedAt: String? = null,
    val locationName: String,
    val notes: String,
    val isArchived: Boolean,
    val isStandalone: Boolean = false,
    val coverUrl: String,
    val coverPhotoId: String? = null,
    val photoCount: Int,
    val speciesCount: Int,
    val syncState: String = "synced",
    val photos: List<Photo> = emptyList(),
    val routeSegments: List<List<RoutePoint>> = emptyList(),
    val primaryLocationId: String? = null,
    val primaryLocationName: String = "",
    val fieldMarks: List<FieldMark> = emptyList(),
    val weather: WeatherSnapshot? = null,
    val coverThumbnailUrl: String = "",
)

data class WeatherSnapshot(
    val provider: String,
    val providerDataset: String,
    val algorithmVersion: String,
    val intervalStartedAt: String?,
    val intervalEndedAt: String?,
    val temperatureMinC: Double?,
    val temperatureMeanC: Double?,
    val temperatureMaxC: Double?,
    val apparentTemperatureMeanC: Double?,
    val precipitationTotalMm: Double?,
    val relativeHumidityMeanPercent: Double?,
    val cloudCoverMeanPercent: Double?,
    val windSpeedMeanKph: Double?,
    val conditionLabel: String,
)

data class ForecastDay(
    val date: String,
    val conditionLabel: String,
    val temperatureMaxF: Double?,
    val temperatureMinF: Double?,
    val apparentTemperatureMaxF: Double?,
    val precipitationProbabilityPercent: Double?,
    val precipitationTotalInches: Double?,
    val windSpeedMaxMph: Double?,
    val windGustMaxMph: Double?,
    val uvIndexMax: Double?,
    val sunrise: String?,
    val sunset: String?,
)

data class PlaceForecast(
    val observedAt: String?,
    val timezone: String,
    val temperatureF: Double?,
    val apparentTemperatureF: Double?,
    val relativeHumidityPercent: Double?,
    val precipitationInches: Double?,
    val cloudCoverPercent: Double?,
    val windSpeedMph: Double?,
    val windGustMph: Double?,
    val conditionLabel: String,
    val days: List<ForecastDay>,
    val planningNotes: List<String>,
)

data class PlaceConditionsResult(
    val forecast: PlaceForecast?,
    val riverGauges: List<RiverGaugeSeries>,
    val liveConditionsNotice: String?,
)

data class RiverGauge(
    val siteId: String,
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val enabled: Boolean = false,
    val suggested: Boolean = false,
)

data class NearbyRiverGauge(
    val gauge: RiverGauge,
    val distanceMiles: Double,
    val currentHeightFeet: Double,
    val observedAt: String,
    val provisional: Boolean,
)

data class RiverGaugeReading(
    val observedAt: String,
    val heightFeet: Double,
    val provisional: Boolean,
)

data class RiverGaugeSeries(
    val gauge: RiverGauge,
    val periodDays: Int,
    val readings: List<RiverGaugeReading>,
    val distanceMiles: Double? = null,
    val errorMessage: String? = null,
) {
    val currentHeightFeet: Double? get() = readings.lastOrNull()?.heightFeet
    val observedAt: String? get() = readings.lastOrNull()?.observedAt
    val minimumHeightFeet: Double? get() = readings.minOfOrNull(RiverGaugeReading::heightFeet)
    val maximumHeightFeet: Double? get() = readings.maxOfOrNull(RiverGaugeReading::heightFeet)
    val changeFeet: Double? get() = if (readings.size >= 2) {
        readings.last().heightFeet - readings.first().heightFeet
    } else {
        null
    }
}

data class RoutePoint(
    val latitude: Double,
    val longitude: Double,
)

data class MapRoute(
    val hikeId: String,
    val segments: List<List<RoutePoint>>,
)

data class Photo(
    val id: String,
    val hikeId: String?,
    val url: String,
    val caption: String,
    val takenAt: String?,
    val createdAt: String?,
    val latitude: Double?,
    val longitude: Double?,
    val width: Int?,
    val height: Int?,
    val contentType: String,
    val processingStatus: String,
    val syncState: String = "synced",
    val species: List<SpeciesLabel>,
    val thumbnailUrl: String = "",
    val edibilityReadStartedAt: Long = 0,
)

internal val Photo.isVideo: Boolean
    get() = contentType.startsWith("video/", ignoreCase = true) ||
        url.substringBefore('?').substringAfterLast('.', "").lowercase() in setOf("mp4", "mov", "m4v", "3gp", "webm")

data class MediaLocationSummary(
    val totalCount: Int,
    val geotaggedCount: Int,
    val videoCount: Int = 0,
) {
    val missingCount: Int get() = (totalCount - geotaggedCount).coerceAtLeast(0)
    val allGeotagged: Boolean get() = totalCount > 0 && missingCount == 0
}

data class SpeciesLabel(
    val commonName: String,
    val scientificName: String,
    val status: String,
    val isPrimary: Boolean,
    val taxonId: Long? = null,
    val wikipediaUrl: String = "",
    val wikipediaSummary: String = "",
    val observationId: String? = null,
    val confidence: String = "tentative",
    val provenance: String = "legacy_import",
    val observedOn: String? = null,
    val phenophases: List<String> = emptyList(),
    val identificationHistory: List<IdentificationEvent> = emptyList(),
    val iconicTaxonName: String = "",
    val edibility: EdibilityReference? = null,
)

data class IdentificationEvent(
    val id: String,
    val commonName: String,
    val scientificName: String,
    val source: String,
    val confidence: String,
    val actor: String,
    val note: String,
    val becameCurrent: Boolean,
    val createdAt: String?,
)

data class SeasonalMonth(
    val month: Int,
    val label: String,
    val count: Int,
    val relativeIntensity: Double,
)

data class SeasonalYear(
    val year: Int,
    val firstObservedOn: String,
    val lastObservedOn: String,
    val observationCount: Int,
)

data class SeasonalHistory(
    val observationCount: Int = 0,
    val firstObservedOn: String? = null,
    val latestObservedOn: String? = null,
    val months: List<SeasonalMonth> = emptyList(),
    val years: List<SeasonalYear> = emptyList(),
    val guidance: String = "",
)

data class FieldMark(
    val id: String,
    val hikeId: String,
    val recordingSessionId: String?,
    val markedAt: String,
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Double?,
    val markType: String,
    val note: String,
    val syncState: String = "synced",
)

data class HikeDraft(
    val title: String,
    val hikeDate: String,
    val distanceMiles: Double?,
    val locationName: String,
    val notes: String,
    val locationId: String? = null,
)

data class HikeLocation(
    val id: String,
    val name: String,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val isUserPlace: Boolean = false,
    val stateCode: String? = null,
)

data class EcologyStatus(
    val label: String = "unknown",
    val establishmentStatus: String = "unknown",
    val regionCode: String = "",
    val placeName: String = "",
    val source: String = "",
    val sourceUrl: String = "",
) {
    val displayLabel: String
        get() = when (label) {
            "native" -> "Native here"
            "non_native" -> "Non-native here"
            "invasive" -> "Invasive here"
            else -> "Status unknown"
        }
}

data class SpeciesAssignmentTaxon(
    val taxonId: Long,
    val commonName: String,
    val scientificName: String,
    val rank: String,
    val iconicTaxonName: String,
)

data class SpeciesRecord(
    val key: String,
    val taxonId: Long?,
    val commonName: String,
    val scientificName: String,
    val rank: String,
    val iconicTaxonName: String,
    val wikipediaUrl: String,
    val wikipediaSummary: String,
    val encounterCount: Int,
    val hikeCount: Int,
    val hikeIds: List<String>,
    val hikeEncounterCounts: Map<String, Int>,
    val hikeCoverUrls: Map<String, String>,
    val hikeLatestSeen: Map<String, String>,
    val latestSeen: String?,
    val coverUrl: String,
    val encounters: List<Encounter> = emptyList(),
    val seasonalHistory: SeasonalHistory = SeasonalHistory(),
    val coverThumbnailUrl: String = "",
    val ecology: EcologyStatus = EcologyStatus(),
    val edibility: EdibilityReference? = null,
    val edibilityReferenceEnabled: Boolean = false,
    val edibilityDatasetVersion: String? = null,
    val edibilityByTaxon: List<EdibilityReference> = emptyList(),
    val assignmentTaxa: List<SpeciesAssignmentTaxon> = emptyList(),
)

data class InatUpdateLocal(
    val taxonId: Long?,
    val commonName: String,
    val scientificName: String,
    val rank: String,
    val updatedAt: String,
)

data class InatUpdateTaxon(
    val taxonId: Long,
    val commonName: String,
    val scientificName: String,
    val rank: String,
    val communityTaxonId: Long?,
    val qualityGrade: String,
    val observationUpdatedAt: String,
    val uri: String,
)

data class InatGroupedPhoto(val photoId: String, val photoUrl: String)

data class InatUpdateItem(
    val observationId: String,
    val inatObservationId: Long,
    val state: String,
    val changeKind: String,
    val photoId: String,
    val photoUrl: String,
    val outingTitle: String,
    val outingDate: String,
    val local: InatUpdateLocal,
    val inat: InatUpdateTaxon?,
    val groupedPhotoIds: List<String>,
    val groupedPhotos: List<InatGroupedPhoto>,
)

data class InatUpdateJob(
    val id: String,
    val status: String,
    val checkedCount: Int,
    val totalCount: Int,
    val lastSuccessfulCheckAt: String?,
    val error: String?,
    val results: List<InatUpdateItem>,
)

data class PlaceVisit(
    val hikeId: String,
    val title: String,
    val hikeDate: String,
    val distanceMiles: Double?,
    val observationCount: Int,
    val speciesCount: Int,
    val newSpeciesCount: Int,
    val cumulativeSpeciesCount: Int,
    val coverUrl: String,
)

data class PlaceSpecies(
    val key: String,
    val taxonId: Long?,
    val commonName: String,
    val scientificName: String,
    val iconicTaxonName: String,
    val encounterCount: Int,
    val referencePhotoUrl: String,
)

data class PlaceTaxonGroup(
    val name: String,
    val count: Int,
    val species: List<PlaceSpecies>,
)

data class PlaceProfile(
    val locationId: String,
    val name: String,
    val latitude: Double?,
    val longitude: Double?,
    val firstVisit: String?,
    val latestVisit: String?,
    val outingCount: Int,
    val totalDistanceMiles: Double,
    val totalDurationSeconds: Long,
    val observationCount: Int,
    val speciesCount: Int,
    val taxonCounts: List<Pair<String, Int>>,
    val taxonGroups: List<PlaceTaxonGroup>,
    val seasonalHistory: SeasonalHistory,
    val visits: List<PlaceVisit>,
    val guidance: String,
    val forecast: PlaceForecast? = null,
    val riverGauges: List<RiverGaugeSeries> = emptyList(),
    val liveConditionsNotice: String? = null,
    val routes: List<MapRoute> = emptyList(),
)

data class ComparisonSpecies(
    val key: String,
    val taxonId: Long?,
    val commonName: String,
    val scientificName: String,
    val iconicTaxonName: String,
    val referencePhotoUrl: String,
)

data class ComparisonHike(
    val id: String,
    val title: String,
    val hikeDate: String,
    val locationName: String,
    val distanceMiles: Double?,
    val durationSeconds: Long?,
    val photoCount: Int,
    val observationCount: Int,
    val speciesCount: Int,
)

data class HikeComparison(
    val hikeA: ComparisonHike,
    val hikeB: ComparisonHike,
    val shared: List<ComparisonSpecies>,
    val onlyA: List<ComparisonSpecies>,
    val onlyB: List<ComparisonSpecies>,
    val weatherA: WeatherSnapshot?,
    val weatherB: WeatherSnapshot?,
    val guidance: String,
    val routeOverlap: RouteOverlap? = null,
)

data class SecondLookPhoto(
    val id: String,
    val hikeId: String?,
    val takenAt: String?,
    val caption: String,
    val url: String,
    val thumbnailUrl: String,
)

data class SecondLookObservation(
    val id: String,
    val photoId: String,
    val commonName: String,
    val scientificName: String,
    val rank: String,
    val status: String,
    val updatedAt: String?,
    val photo: SecondLookPhoto?,
)

data class SecondLookCandidate(
    val id: String,
    val formerTaxonId: Long?,
    val formerName: String,
    val formerRank: String,
    val matchReason: String,
    val relatedRevision: String?,
    val changed: SecondLookObservation,
    val related: SecondLookObservation,
)

data class ResearchQuestionPhoto(val role: String, val photo: SecondLookPhoto)

data class ResearchQuestion(
    val id: String,
    val question: String,
    val status: String,
    val tentativeName: String,
    val evidence: String,
    val revisitOn: String?,
    val anchorPhoto: SecondLookPhoto?,
    val photos: List<ResearchQuestionPhoto>,
)

data class SecondLookSnapshot(
    val candidates: List<SecondLookCandidate> = emptyList(),
    val questions: List<ResearchQuestion> = emptyList(),
)

data class SecondLookDecision(
    val candidateId: String,
    val operationId: String,
    val expectedRevision: String?,
    val decision: String,
    val question: String = "",
)

data class BlindSpotPhoto(
    val id: String,
    val url: String,
    val thumbnailUrl: String,
    val checked: Boolean,
    val viewTags: List<String>,
)

data class BlindSpotSuggestion(
    val subjectKey: String,
    val gapType: String,
    val title: String,
    val reason: String,
    val nextAction: String,
    val photoCount: Int,
    val visitCount: Int,
    val photos: List<BlindSpotPhoto>,
)

data class BlindSpotsSnapshot(
    val suggestions: List<BlindSpotSuggestion> = emptyList(),
    val guidance: String = "",
)

data class TrailMedalUnlock(
    val earnedAt: String?,
    val datePrecision: String,
    val evidenceType: String,
    val sourceHikeId: String?,
)

data class TrailMedalHistoryRecord(
    val badgeId: String,
    val title: String,
    val requirement: String,
    val eligibleNow: Boolean,
    val firstUnlock: TrailMedalUnlock?,
)

data class TrailMedalHistory(val medals: List<TrailMedalHistoryRecord>)

data class YearbookPhoto(
    val photoId: String,
    val date: String,
    val commonName: String,
    val scientificName: String,
    val caption: String,
    val url: String,
    val locationName: String = "",
)

data class YearbookRecord(
    val id: String,
    val title: String,
    val commonName: String,
    val scientificName: String,
    val date: String,
    val hikeId: String?,
    val photoId: String?,
    val firstType: String,
    val placeName: String,
    val previousRecordDate: String?,
    val gapDays: Int?,
)

data class YearbookOuting(
    val id: String,
    val title: String,
    val date: String,
    val distanceMiles: Double,
    val durationSeconds: Long,
    val locationName: String,
    val isArchived: Boolean,
)

data class YearbookMonthSummary(
    val year: Int,
    val month: Int,
    val outingCount: Int,
    val miles: Double,
    val speciesCount: Int,
    val photoCount: Int,
)

data class YearbookSummary(
    val outingCount: Int,
    val miles: Double,
    val activeSeconds: Long,
    val placeCount: Int,
    val speciesCount: Int,
    val photoCount: Int,
    val everydaySpeciesCount: Int,
    val undatedConfirmedCount: Int,
    val places: List<Pair<String, Int>>,
    val timedHikeCount: Int? = null,
)

data class YearbookSpeciesGroup(
    val group: String,
    val speciesCount: Int,
    val photo: YearbookPhoto?,
    val photos: List<YearbookPhoto> = emptyList(),
)

data class YearbookSnapshot(
    val periodType: String,
    val periodStart: String,
    val periodEndExclusive: String,
    val label: String,
    val timeZone: String,
    val isComplete: Boolean,
    val summary: YearbookSummary,
    val outings: List<YearbookOuting>,
    val coverPhotoId: String?,
    val coverNote: String,
    val hiddenPhotoIds: List<String>,
    val photos: List<YearbookPhoto>,
    val hiddenPhotos: List<YearbookPhoto>,
    val firstRecords: List<YearbookRecord>,
    val firstAtPlace: List<YearbookRecord>,
    val firstThisYear: List<YearbookRecord>,
    val rediscoveries: List<YearbookRecord>,
    val phenophaseCounts: Map<String, Int>,
    val seasonSpecies: List<YearbookRecord>,
    val milestones: List<YearbookRecord>,
    val openQuestions: List<YearbookRecord>,
    val monthlySequence: List<YearbookMonthSummary>,
    val guidance: String,
    val routes: List<MapRoute> = emptyList(),
    val speciesGroups: List<YearbookSpeciesGroup> = emptyList(),
)

data class RouteOverlapSegment(
    val id: String,
    val route: String,
    val state: String,
    val distanceMeters: Double,
    val coordinates: List<RoutePoint>,
    val nearbyPhotos: List<RouteOverlapPhoto> = emptyList(),
)

data class RouteOverlapPhoto(
    val id: String,
    val url: String,
    val caption: String,
    val takenAt: String?,
    val speciesNames: List<String>,
    val distanceMeters: Double,
)

data class RouteOverlap(
    val reliable: Boolean,
    val status: String,
    val headlinePercent: Double?,
    val routeALengthMeters: Double,
    val routeAMatchedMeters: Double,
    val routeAPercent: Double?,
    val routeBLengthMeters: Double,
    val routeBMatchedMeters: Double,
    val routeBPercent: Double?,
    val segments: List<RouteOverlapSegment>,
    val guidance: String,
)

data class PersonalCoverageSegment(
    val id: String,
    val state: String,
    val distanceMeters: Double,
    val coordinates: List<RoutePoint>,
)

data class PersonalCoverage(
    val hikeId: String,
    val status: String,
    val reliable: Boolean,
    val firstVisitUncertain: Boolean,
    val newGroundMiles: Double,
    val currentTraveledMiles: Double,
    val uniqueRecordedMilesNearby: Double,
    val traveledMilesNearby: Double,
    val nearbyPriorRouteCount: Int,
    val mappedTrailGapAvailable: Boolean,
    val guidance: String,
    val segments: List<PersonalCoverageSegment>,
)

data class BotanicalAtlasPhoto(
    val id: String,
    val url: String,
    val caption: String,
    val takenAt: String?,
    val hikeId: String?,
)

data class BotanicalAtlasSpecies(
    val speciesKey: String,
    val taxonId: Long?,
    val commonName: String,
    val scientificName: String,
    val firstDate: String?,
    val latestDate: String?,
    val months: List<Int>,
    val phenophases: List<String>,
    val visitCount: Int,
    val photos: List<BotanicalAtlasPhoto>,
    val uncertainPhotos: List<BotanicalAtlasPhoto>,
    val ecologyLabel: String = "unknown",
    val ecologyRegionCode: String = "",
    val ecologyPlaceName: String = "",
    val ecologySource: String = "",
    val ecologySourceUrl: String = "",
)

data class BotanicalAtlasCooccurrence(
    val speciesKeys: List<String>,
    val jointVisitCount: Int,
)

data class BotanicalAtlasCell(
    val cellId: String,
    val gridX: Int,
    val gridY: Int,
    val centerLatitude: Double,
    val centerLongitude: Double,
    val speciesCount: Int,
    val visitCount: Int,
    val everydayCount: Int,
    val uncertainCount: Int,
    val routeMeters: Double,
    val species: List<BotanicalAtlasSpecies>,
    val cooccurrences: List<BotanicalAtlasCooccurrence>,
)

data class BotanicalAtlasUnlocatedEvidence(
    val speciesKey: String,
    val commonName: String,
    val scientificName: String,
    val date: String?,
    val placeName: String,
    val photo: BotanicalAtlasPhoto?,
)

data class BotanicalAtlasPlaceSummary(
    val id: String,
    val name: String,
    val photoObservationCount: Int,
    val speciesCount: Int,
    val visitCount: Int,
)

data class BotanicalAtlasSnapshot(
    val year: Int?,
    val month: Int?,
    val taxonId: Long?,
    val phenophase: String?,
    val offset: Int,
    val limit: Int,
    val gridMeters: Double,
    val totalCellCount: Int,
    val assignedPhotoObservations: Int,
    val uncertainPhotoObservations: Int,
    val unlocatedPhotoObservations: Int,
    val routeCoverageComplete: Boolean,
    val cells: List<BotanicalAtlasCell>,
    val unlocatedEvidence: List<BotanicalAtlasUnlocatedEvidence>,
    val placesWithoutCoordinates: List<BotanicalAtlasPlaceSummary>,
    val guidance: String,
    val ecologyStatus: String?,
)

data class BriefingItem(
    val key: String,
    val taxonId: Long?,
    val commonName: String,
    val scientificName: String,
    val iconicTaxonName: String,
    val section: String,
    val reasons: List<String>,
    val referencePhotoUrl: String,
    val referencePhotoAttribution: String,
    val referencePhotoLicenseCode: String,
    val observationCount: Int,
    val nearbyRank: Int,
    val frequencyBand: String,
    val collected: Boolean,
    val collectedAt: String?,
    val collectionPhotoUrl: String?,
    val wikipediaUrl: String,
    val wikipediaSummary: String,
    val pendingCredit: Boolean,
    val personalDays: Int = 0,
)

fun BriefingItem.toDiscoveryTaxon(): DiscoveryTaxon = DiscoveryTaxon(
    taxonId = taxonId ?: 0,
    commonName = commonName,
    scientificName = scientificName,
    iconicTaxonName = iconicTaxonName,
    observationCount = observationCount,
    nearbyRank = nearbyRank,
    frequencyBand = frequencyBand,
    referencePhoto = referencePhotoUrl.takeIf(String::isNotBlank)?.let { url ->
        DiscoveryPhoto(
            url = url,
            attribution = referencePhotoAttribution,
            licenseCode = referencePhotoLicenseCode,
        )
    },
    collected = collected,
    collectedAt = collectedAt,
    collectionPhotoUrl = collectionPhotoUrl,
    wikipediaUrl = wikipediaUrl,
    wikipediaSummary = wikipediaSummary,
    matchReason = reasons.joinToString("\n\n"),
    focusOrder = null,
    pendingCredit = pendingCredit,
    personalDays = personalDays,
)

data class BriefingSection(val title: String, val items: List<BriefingItem>)

data class BriefingResearchQuestion(
    val id: String,
    val question: String,
    val status: String,
    val tentativeName: String,
    val evidence: String,
    val revisitOn: String?,
    val anchorPhotoUrl: String,
    val anchorPhotoThumbnailUrl: String,
)

data class FieldBriefing(
    val areaId: String,
    val areaName: String,
    val latitude: Double?,
    val longitude: Double?,
    val radiusKm: Int,
    val targetDate: String,
    val periodLabel: String,
    val sections: List<BriefingSection>,
    val researchQuestions: List<BriefingResearchQuestion> = emptyList(),
    val guidance: String,
    val sourceProvider: String = "iNaturalist",
)

data class DiscoveryArea(
    val id: String,
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val locationType: String,
)

fun filterDiscoveryAreas(
    areas: List<DiscoveryArea>,
    query: String,
    limit: Int = 6,
): List<DiscoveryArea> {
    val normalizedQuery = query.trim()
    return areas
        .asSequence()
        .filter { normalizedQuery.isBlank() || it.name.contains(normalizedQuery, ignoreCase = true) }
        .take(limit)
        .toList()
}

data class DiscoveryPhoto(
    val url: String,
    val attribution: String,
    val licenseCode: String,
)

data class DiscoveryTaxon(
    val taxonId: Long,
    val commonName: String,
    val scientificName: String,
    val iconicTaxonName: String,
    val observationCount: Int,
    val nearbyRank: Int,
    val frequencyBand: String,
    val referencePhoto: DiscoveryPhoto?,
    val collected: Boolean,
    val collectedAt: String?,
    val collectionPhotoUrl: String?,
    val wikipediaUrl: String,
    val wikipediaSummary: String,
    val matchReason: String,
    val focusOrder: Int?,
    val pendingCredit: Boolean,
    val personalDays: Int = 0,
)

data class DiscoveryProgress(
    val collectedCount: Int,
    val totalCount: Int,
    val remainingCount: Int,
)

data class NearbySpecies(
    val areaId: String,
    val areaName: String,
    val latitude: Double?,
    val longitude: Double?,
    val radiusKm: Int,
    val targetDate: String,
    val periodLabel: String,
    val iconicTaxon: String?,
    val resultLimit: Int,
    val dataDensity: String,
    val dataDensityMessage: String,
    val sourceGuidance: String,
    val fromCache: Boolean,
    val progress: DiscoveryProgress,
    val taxa: List<DiscoveryTaxon>,
)

data class FieldQuest(
    val id: String,
    val title: String,
    val status: String,
    val linkedHikeId: String?,
    val areaId: String,
    val areaName: String,
    val latitude: Double?,
    val longitude: Double?,
    val radiusKm: Int,
    val targetDate: String,
    val periodLabel: String,
    val iconicTaxon: String?,
    val progress: DiscoveryProgress,
    val taxa: List<DiscoveryTaxon>,
    val pendingFocusSync: Boolean = false,
)

data class QuestSighting(
    val id: String,
    val latitude: Double,
    val longitude: Double,
    val observedOn: String,
    val placeGuess: String,
    val observer: String,
    val uri: String,
    val photoUrl: String,
    val photoAttribution: String,
    val photoLicenseCode: String,
    val positionalAccuracyMeters: Int?,
    val obscured: Boolean,
)

data class QuestSightingsMap(
    val questId: String,
    val questTitle: String,
    val areaName: String,
    val latitude: Double,
    val longitude: Double,
    val radiusKm: Int,
    val periodLabel: String,
    val taxonId: Long,
    val commonName: String,
    val scientificName: String,
    val totalResults: Int,
    val mappedCount: Int,
    val limited: Boolean,
    val sourceGuidance: String,
    val sightings: List<QuestSighting>,
)

data class Encounter(
    val photo: Photo,
    val hikeId: String?,
    val hikeTitle: String,
    val hikeDate: String,
    val locationName: String,
    val observedOn: String?,
)

data class Sighting(
    val id: String,
    val hikeId: String?,
    val hikeTitle: String,
    val hikeDate: String,
    val locationName: String,
    val url: String,
    val caption: String,
    val takenAt: String?,
    val latitude: Double,
    val longitude: Double,
    val speciesName: String,
    val scientificName: String,
    val confirmed: Boolean,
    val thumbnailUrl: String = "",
    val clusterCount: Int = 0,
)

data class MapBounds(
    val west: Double,
    val south: Double,
    val east: Double,
    val north: Double,
)

data class MobileMapSummary(
    val photoCount: Int,
    val bounds: MapBounds?,
)

data class ReviewCandidate(
    val taxonId: Long?,
    val commonName: String,
    val scientificName: String,
    val confidence: Double?,
    val iconicTaxonName: String = "Other",
    val ecology: EcologyStatus = EcologyStatus(),
    val regionalSuggestions: List<RegionalSpeciesSuggestion> = emptyList(),
)

data class RegionalSpeciesSuggestion(
    val taxonId: Long,
    val commonName: String,
    val scientificName: String,
    val rank: String,
    val observationCount: Int,
    val radiusKm: Int,
)

/**
 * iNaturalist responses have used both fractional confidence (0.98) and
 * percentage-point confidence (98). The mobile decision API always expects a
 * fraction, so convert at the persistence and request boundaries.
 */
fun normalizedReviewConfidence(confidence: Double?): Double? = confidence?.let { value ->
    if (!value.isFinite()) return@let null
    (if (value > 1.0) value / 100.0 else value).coerceIn(0.0, 1.0)
}

fun reviewConfidenceLabel(confidence: Double?): String? {
    val normalized = normalizedReviewConfidence(confidence) ?: return null
    return "${round(normalized * 100.0).toInt()}% confidence"
}

data class ReviewItem(
    val id: String,
    val photo: Photo,
    val hikeId: String?,
    val hikeTitle: String,
    val hikeDate: String,
    val locationName: String,
    val state: String,
    val observationId: String?,
    val candidates: List<ReviewCandidate>,
)

data class ReviewBatchResult(
    val items: List<ReviewItem>,
    val processedPhotoIds: List<String>,
    val groupedCount: Int,
    val individualCount: Int,
    val warnings: List<String>,
)

data class ReviewBatchStatus(
    val jobId: String,
    val state: String,
    val totalPhotos: Int,
    val processedCount: Int,
    val processedPhotoIds: List<String>,
    val currentPhotoNumber: Int,
    val currentPhotoId: String?,
    val totalGroups: Int,
    val currentGroup: Int,
    val groupedCount: Int,
    val individualCount: Int,
    val warnings: List<String>,
    val error: String?,
    val items: List<ReviewItem>,
)

data class PublishItem(
    val id: String,
    val photo: Photo,
    val hikeId: String?,
    val hikeTitle: String,
    val hikeDate: String,
    val locationName: String,
    val taxonId: Long?,
    val commonName: String,
    val scientificName: String,
    val state: String,
    val inatObservationId: Long?,
    val inatUrl: String,
    val postedAt: String?,
    val photoAttached: Boolean?,
    val relatedObservationIds: List<String>,
    val relatedPhotoCount: Int,
)

data class PublishOptions(
    val observationIds: List<String>,
    val description: String = "",
    val tags: List<String> = emptyList(),
    val geoprivacy: String = "open",
    val captive: Boolean = false,
)

data class PublishBatchStatus(
    val jobId: String,
    val state: String,
    val totalGroups: Int,
    val processedGroupCount: Int,
    val postedGroupCount: Int,
    val failedGroupCount: Int,
    val partialGroupCount: Int,
    val totalPhotos: Int,
    val processedPhotoCount: Int,
    val currentGroup: Int,
    val currentGroupPhotoCount: Int,
    val processedObservationIds: List<String>,
    val processedPhotoIds: List<String>,
    val errors: List<String>,
    val error: String?,
)

data class SyncStatus(
    val pendingCount: Int = 0,
    val syncingCount: Int = 0,
    val needsAttentionCount: Int = 0,
    val connected: Boolean = true,
    val lastSyncedAt: Long? = null,
    val attentionItems: List<SyncAttention> = emptyList(),
    val pendingCreateHikeIds: Set<String> = emptySet(),
    val coverSyncHikeIds: Set<String> = emptySet(),
    val pendingPhotoCount: Int = 0,
    val syncingPhotoCount: Int = 0,
    val uploadingPhotos: Boolean = false,
    val pendingReviewDecisionCount: Int = 0,
    val reviewDecisionAttentionCount: Int = 0,
)

data class SyncAttention(
    val kind: String,
    val detail: String,
    val error: String,
    val resolution: String? = null,
    val attempts: Int = 0,
)

data class PublishQueue(
    val connected: Boolean,
    val readyCount: Int,
    val needsAttentionCount: Int,
    val postedCount: Int,
    val items: List<PublishItem>,
)

data class LoadResult<T>(val value: T, val fromCache: Boolean)

fun roundedDiscoveryCoordinate(value: Double): Double = round(value * 100.0) / 100.0

fun parseHikes(json: String): List<Hike> {
    val array = JSONArray(json)
    return List(array.length()) { index -> parseHike(array.getJSONObject(index)) }
}

fun parseHikeLocations(json: String): List<HikeLocation> {
    val array = JSONArray(json)
    return List(array.length()) { index -> parseHikeLocation(array.getJSONObject(index)) }
        .filter { it.id.isNotBlank() && it.name.isNotBlank() }
}

fun parseHikeLocation(json: String): HikeLocation = parseHikeLocation(JSONObject(json))

private fun parseHikeLocation(item: JSONObject): HikeLocation = HikeLocation(
    id = item.optString("id"),
    name = item.optString("name"),
    latitude = item.optNullableDouble("lat")?.takeIf { it.isFinite() && it in -90.0..90.0 },
    longitude = item.optNullableDouble("lng")?.takeIf { it.isFinite() && it in -180.0..180.0 },
    isUserPlace = item.optBoolean("is_user_place"),
    stateCode = normalizeUsStateCode(item.optString("state")),
)

fun parseHike(json: String): Hike = parseHike(JSONObject(json))

internal fun parseMapRoutes(json: String): List<MapRoute> = parseMapRoutes(JSONArray(json))

private fun parseMapRoutes(routes: JSONArray): List<MapRoute> {
    return List(routes.length()) { routeIndex ->
        val route = routes.getJSONObject(routeIndex)
        val segments = route.optJSONArray("route_segments") ?: JSONArray()
        MapRoute(
            hikeId = route.optString("hike_id"),
            segments = List(segments.length()) { segmentIndex ->
                val segment = segments.optJSONArray(segmentIndex) ?: JSONArray()
                List(segment.length()) { pointIndex ->
                    val point = segment.getJSONObject(pointIndex)
                    RoutePoint(point.optDouble("lat"), point.optDouble("lng"))
                }
            }.filter { it.size >= 2 },
        )
    }
}

fun parseMapRouteSegments(json: String): List<List<RoutePoint>> =
    parseMapRoutes(json).flatMap(MapRoute::segments)

fun parseSpeciesList(json: String): List<SpeciesRecord> {
    val array = JSONArray(json)
    return List(array.length()) { index -> parseSpecies(array.getJSONObject(index)) }
}

fun parseSpecies(json: String): SpeciesRecord = parseSpecies(JSONObject(json))

fun parseDiscoveryAreas(json: String): List<DiscoveryArea> {
    val array = JSONArray(json)
    return List(array.length()) { index ->
        val item = array.getJSONObject(index)
        DiscoveryArea(
            id = item.optString("id"),
            name = item.optString("name", "Unnamed area"),
            latitude = item.optDouble("lat"),
            longitude = item.optDouble("lng"),
            locationType = item.optString("location_type"),
        )
    }
}

fun parseNearbySpecies(json: String): NearbySpecies {
    val root = JSONObject(json)
    val area = root.optJSONObject("area") ?: JSONObject()
    val period = root.optJSONObject("period") ?: JSONObject()
    val filters = root.optJSONObject("filters") ?: JSONObject()
    val density = root.optJSONObject("data_density") ?: JSONObject()
    val source = root.optJSONObject("source") ?: JSONObject()
    return NearbySpecies(
        areaId = area.optString("id"),
        areaName = area.optString("name", "Selected area"),
        latitude = area.optNullableDouble("lat"),
        longitude = area.optNullableDouble("lng"),
        radiusKm = area.optInt("radius_km", 10),
        targetDate = period.optString("target_date"),
        periodLabel = period.optString("label"),
        iconicTaxon = filters.optNullableString("iconic_taxon"),
        resultLimit = filters.optInt("result_limit", 50),
        dataDensity = density.optString("level", "normal"),
        dataDensityMessage = density.optString("message"),
        sourceGuidance = source.optString(
            "guidance",
            "Reporting frequency is not a probability of encounter.",
        ),
        fromCache = source.optBoolean("from_cache"),
        progress = parseDiscoveryProgress(root),
        taxa = parseDiscoveryTaxa(root),
    )
}

fun parseFieldQuest(json: String): FieldQuest = parseFieldQuest(JSONObject(json))

fun parseFieldQuests(json: String): List<FieldQuest> {
    val array = JSONArray(json)
    return List(array.length()) { index -> parseFieldQuest(array.getJSONObject(index)) }
}

fun parseQuestSightingsMap(json: String): QuestSightingsMap {
    val root = JSONObject(json)
    val quest = root.optJSONObject("quest") ?: JSONObject()
    val taxon = root.optJSONObject("taxon") ?: JSONObject()
    val source = root.optJSONObject("source") ?: JSONObject()
    val sightings = root.optJSONArray("sightings") ?: JSONArray()
    return QuestSightingsMap(
        questId = quest.optString("id"),
        questTitle = quest.optString("title", "Field Quest"),
        areaName = quest.optString("area_name", "Selected area"),
        latitude = quest.optDouble("lat"),
        longitude = quest.optDouble("lng"),
        radiusKm = quest.optInt("radius_km", 10),
        periodLabel = quest.optString("period_label"),
        taxonId = taxon.optLong("taxon_id"),
        commonName = taxon.optString("common_name", "Unknown species"),
        scientificName = taxon.optString("scientific_name"),
        totalResults = root.optInt("total_results"),
        mappedCount = root.optInt("mapped_count"),
        limited = root.optBoolean("limited"),
        sourceGuidance = source.optString(
            "guidance",
            "Markers use locations iNaturalist makes public.",
        ),
        sightings = List(sightings.length()) { index ->
            val item = sightings.getJSONObject(index)
            QuestSighting(
                id = item.optString("id"),
                latitude = item.optDouble("lat"),
                longitude = item.optDouble("lng"),
                observedOn = item.optString("observed_on"),
                placeGuess = item.optString("place_guess"),
                observer = item.optString("observer"),
                uri = item.optString("uri"),
                photoUrl = item.optString("photo_url"),
                photoAttribution = item.optString("photo_attribution"),
                photoLicenseCode = item.optString("photo_license_code"),
                positionalAccuracyMeters = item.optNullableInt("positional_accuracy_m"),
                obscured = item.optBoolean("obscured"),
            )
        },
    )
}

fun parseSightings(json: String): List<Sighting> {
    val array = JSONArray(json)
    return List(array.length()) { index ->
        val item = array.getJSONObject(index)
        Sighting(
            id = item.optString("id"),
            hikeId = item.optNullableString("hike_id"),
            hikeTitle = item.optString("hike_title", "Everyday sighting"),
            hikeDate = item.optString("hike_date"),
            locationName = item.optString("location_name"),
            url = item.optString("url"),
            thumbnailUrl = item.optString("thumbnail_url"),
            caption = item.optString("caption"),
            takenAt = item.optNullableString("taken_at"),
            latitude = item.optDouble("lat"),
            longitude = item.optDouble("lng"),
            speciesName = item.optString("species_name"),
            scientificName = item.optString("scientific_name"),
            confirmed = item.optBoolean("confirmed"),
        )
    }
}

fun parseMobileMapSummary(json: String): MobileMapSummary {
    val root = JSONObject(json)
    val rawBounds = root.optJSONArray("bounds")
    val bounds = if (rawBounds != null && rawBounds.length() == 4) {
        val west = rawBounds.optDouble(0, Double.NaN)
        val south = rawBounds.optDouble(1, Double.NaN)
        val east = rawBounds.optDouble(2, Double.NaN)
        val north = rawBounds.optDouble(3, Double.NaN)
        if (listOf(west, south, east, north).all(Double::isFinite) && west <= east && south <= north) {
            MapBounds(
                west = if (west == east) west - 0.01 else west,
                south = if (south == north) south - 0.01 else south,
                east = if (west == east) east + 0.01 else east,
                north = if (south == north) north + 0.01 else north,
            )
        } else {
            null
        }
    } else {
        null
    }
    return MobileMapSummary(root.optInt("photo_count").coerceAtLeast(0), bounds)
}

fun parseMobileMapViewport(json: String): List<Sighting> {
    val features = JSONObject(json).optJSONArray("features") ?: JSONArray()
    return List(features.length()) { index ->
        val item = features.getJSONObject(index)
        val isCluster = item.optString("kind") == "cluster"
        Sighting(
            id = item.optString("id"),
            hikeId = item.optNullableString("hike_id"),
            hikeTitle = item.optString("hike_title", item.optString("title", "Everyday sighting")),
            hikeDate = item.optString("hike_date"),
            locationName = item.optString("location_name"),
            url = item.optString("url"),
            caption = item.optString("caption"),
            takenAt = item.optNullableString("taken_at"),
            latitude = item.optDouble("lat"),
            longitude = item.optDouble("lng"),
            speciesName = item.optString("species_name"),
            scientificName = item.optString("scientific_name"),
            confirmed = item.optBoolean("confirmed"),
            thumbnailUrl = item.optString("thumbnail_url"),
            clusterCount = if (isCluster) item.optInt("cluster_count").coerceAtLeast(1) else 0,
        )
    }.filter { it.id.isNotBlank() && it.latitude.isFinite() && it.longitude.isFinite() }
}

fun parseReviewQueue(json: String): List<ReviewItem> {
    val array = JSONArray(json)
    return List(array.length()) { index -> parseReviewItem(array.getJSONObject(index)) }
}

fun parseReviewBatchResult(json: String): ReviewBatchResult {
    val root = JSONObject(json)
    val items = root.optJSONArray("items") ?: JSONArray()
    val processed = root.optJSONArray("processed_photo_ids") ?: JSONArray()
    val warnings = root.optJSONArray("warnings") ?: JSONArray()
    return ReviewBatchResult(
        items = List(items.length()) { index -> parseReviewItem(items.getJSONObject(index)) },
        processedPhotoIds = List(processed.length()) { index -> processed.optString(index) },
        groupedCount = root.optInt("grouped_count"),
        individualCount = root.optInt("individual_count"),
        warnings = List(warnings.length()) { index -> warnings.optString(index) },
    )
}

fun parseReviewBatchStatus(json: String): ReviewBatchStatus {
    val root = JSONObject(json)
    val processed = root.optJSONArray("processed_photo_ids") ?: JSONArray()
    val warnings = root.optJSONArray("warnings") ?: JSONArray()
    val items = root.optJSONArray("items") ?: JSONArray()
    return ReviewBatchStatus(
        jobId = root.optString("job_id"),
        state = root.optString("state", "queued"),
        totalPhotos = root.optInt("total_photos"),
        processedCount = root.optInt("processed_count", processed.length()),
        processedPhotoIds = List(processed.length()) { index -> processed.optString(index) },
        currentPhotoNumber = root.optInt("current_photo_number"),
        currentPhotoId = root.optNullableString("current_photo_id"),
        totalGroups = root.optInt("total_groups"),
        currentGroup = root.optInt("current_group"),
        groupedCount = root.optInt("grouped_count"),
        individualCount = root.optInt("individual_count"),
        warnings = List(warnings.length()) { index -> warnings.optString(index) },
        error = root.optNullableString("error"),
        items = List(items.length()) { index -> parseReviewItem(items.getJSONObject(index)) },
    )
}

fun parseReviewItem(json: String): ReviewItem = parseReviewItem(JSONObject(json))

private fun parseReviewItem(json: JSONObject): ReviewItem {
    val candidates = json.optJSONArray("candidates") ?: JSONArray()
    return ReviewItem(
        id = json.optString("id"),
        photo = parsePhoto(json.getJSONObject("photo")),
        hikeId = json.optNullableString("hike_id"),
        hikeTitle = json.optString("hike_title", "Everyday sighting"),
        hikeDate = json.optString("hike_date"),
        locationName = json.optString("location_name"),
        state = json.optString("state", "waiting"),
        observationId = json.optNullableString("observation_id"),
        candidates = List(candidates.length()) { candidateIndex ->
            val candidate = candidates.getJSONObject(candidateIndex)
            ReviewCandidate(
                taxonId = candidate.optNullableLong("taxon_id"),
                commonName = candidate.optString("common_name", "Unknown species"),
                scientificName = candidate.optString("scientific_name"),
                confidence = candidate.optNullableDouble("confidence"),
                iconicTaxonName = candidate.optString("iconic_taxon_name", "Other"),
                ecology = parseEcology(candidate.optJSONObject("ecology")),
                regionalSuggestions = candidate.optJSONArray("regional_suggestions")?.let { suggestions ->
                    List(suggestions.length()) { suggestionIndex ->
                        val suggestion = suggestions.getJSONObject(suggestionIndex)
                        RegionalSpeciesSuggestion(
                            taxonId = suggestion.optLong("taxon_id"),
                            commonName = suggestion.optString("common_name", "Unknown species"),
                            scientificName = suggestion.optString("scientific_name"),
                            rank = suggestion.optString("rank", "subspecies"),
                            observationCount = suggestion.optInt("observation_count"),
                            radiusKm = suggestion.optInt("radius_km"),
                        )
                    }
                }.orEmpty(),
            )
        },
    )
}

private fun parseEcology(json: JSONObject?): EcologyStatus {
    if (json == null) return EcologyStatus()
    return EcologyStatus(
        label = json.optString("label", "unknown"),
        establishmentStatus = json.optString("establishment_status", "unknown"),
        regionCode = json.optString("region_code"),
        placeName = json.optString("place_name"),
        source = json.optString("source"),
        sourceUrl = json.optString("source_url"),
    )
}

fun parsePublishQueue(json: String): PublishQueue {
    val root = JSONObject(json)
    val counts = root.optJSONObject("counts") ?: JSONObject()
    val items = root.optJSONArray("items") ?: JSONArray()
    return PublishQueue(
        connected = root.optBoolean("connected"),
        readyCount = counts.optInt("ready"),
        needsAttentionCount = counts.optInt("needs_attention"),
        postedCount = counts.optInt("posted"),
        items = List(items.length()) { index -> parsePublishItem(items.getJSONObject(index)) },
    )
}

fun parsePublishItem(json: String): PublishItem = parsePublishItem(JSONObject(json))

private fun parsePublishItem(item: JSONObject): PublishItem = PublishItem(
    id = item.optString("id"),
    photo = parsePhoto(item.getJSONObject("photo")),
    hikeId = item.optNullableString("hike_id"),
    hikeTitle = item.optString("hike_title", "Everyday sighting"),
    hikeDate = item.optString("hike_date"),
    locationName = item.optString("location_name"),
    taxonId = item.optNullableLong("taxon_id"),
    commonName = item.optString("common_name", "Unknown species"),
    scientificName = item.optString("scientific_name"),
    state = item.optString("state", "ready"),
    inatObservationId = item.optNullableLong("inat_observation_id"),
    inatUrl = item.optString("inat_url"),
    postedAt = item.optNullableString("posted_at"),
    photoAttached = item.optNullableBoolean("photo_attached"),
    relatedObservationIds = item.optJSONArray("related_observation_ids")?.let { array ->
        List(array.length()) { index -> array.optString(index) }
    }.orEmpty(),
    relatedPhotoCount = item.optInt("related_photo_count", 1),
)

fun parsePublishBatchStatus(json: String): PublishBatchStatus {
    val root = JSONObject(json)
    fun strings(key: String): List<String> {
        val values = root.optJSONArray(key) ?: JSONArray()
        return List(values.length()) { index -> values.optString(index) }
    }
    return PublishBatchStatus(
        jobId = root.optString("job_id"),
        state = root.optString("state", "queued"),
        totalGroups = root.optInt("total_groups"),
        processedGroupCount = root.optInt("processed_group_count"),
        postedGroupCount = root.optInt("posted_group_count"),
        failedGroupCount = root.optInt("failed_group_count"),
        partialGroupCount = root.optInt("partial_group_count"),
        totalPhotos = root.optInt("total_photos"),
        processedPhotoCount = root.optInt("processed_photo_count"),
        currentGroup = root.optInt("current_group"),
        currentGroupPhotoCount = root.optInt("current_group_photo_count"),
        processedObservationIds = strings("processed_observation_ids"),
        processedPhotoIds = strings("processed_photo_ids"),
        errors = strings("errors"),
        error = root.optNullableString("error"),
    )
}

private fun parseHike(json: JSONObject): Hike {
    val photosJson = json.optJSONArray("photos") ?: JSONArray()
    val routeSegmentsJson = json.optJSONArray("route_segments") ?: JSONArray()
    val fieldMarksJson = json.optJSONArray("field_marks") ?: JSONArray()
    return Hike(
        id = json.optString("id"),
        title = json.optString("title", "Untitled hike"),
        hikeDate = json.optString("hike_date"),
        distanceMiles = json.optNullableDouble("distance_miles"),
        durationSeconds = json.optNullableLong("duration_seconds"),
        routeStartedAt = json.optNullableString("route_started_at")
            ?: json.optNullableString("started_at"),
        locationName = json.optString("location_name"),
        notes = json.optString("notes"),
        isArchived = json.optBoolean("is_archived"),
        isStandalone = json.optBoolean("is_standalone"),
        coverUrl = json.optString("cover_url"),
        coverThumbnailUrl = json.optString("cover_thumbnail_url"),
        coverPhotoId = json.optNullableString("cover_photo_id"),
        photoCount = json.optInt("photo_count"),
        speciesCount = json.optInt("species_count"),
        syncState = json.optString("sync_state", "synced"),
        photos = List(photosJson.length()) { index -> parsePhoto(photosJson.getJSONObject(index)) },
        routeSegments = List(routeSegmentsJson.length()) { segmentIndex ->
            val segment = routeSegmentsJson.optJSONArray(segmentIndex) ?: JSONArray()
            List(segment.length()) { pointIndex ->
                val point = segment.getJSONObject(pointIndex)
                RoutePoint(
                    latitude = point.optDouble("lat"),
                    longitude = point.optDouble("lng"),
                )
            }
        }.filter { it.size >= 2 },
        primaryLocationId = json.optNullableString("primary_location_id"),
        primaryLocationName = json.optString("primary_location_name"),
        fieldMarks = List(fieldMarksJson.length()) { index -> parseFieldMark(fieldMarksJson.getJSONObject(index)) },
        weather = parseWeatherSnapshot(json.optJSONObject("weather")),
    )
}

fun parseWeatherSnapshot(json: JSONObject?): WeatherSnapshot? {
    if (json == null || json.length() == 0) return null
    return WeatherSnapshot(
        provider = json.optString("provider"),
        providerDataset = json.optString("provider_dataset"),
        algorithmVersion = json.optString("algorithm_version"),
        intervalStartedAt = json.optNullableString("interval_started_at"),
        intervalEndedAt = json.optNullableString("interval_ended_at"),
        temperatureMinC = json.optNullableDouble("temperature_min_c"),
        temperatureMeanC = json.optNullableDouble("temperature_mean_c"),
        temperatureMaxC = json.optNullableDouble("temperature_max_c"),
        apparentTemperatureMeanC = json.optNullableDouble("apparent_temperature_mean_c"),
        precipitationTotalMm = json.optNullableDouble("precipitation_total_mm"),
        relativeHumidityMeanPercent = json.optNullableDouble("relative_humidity_mean_percent"),
        cloudCoverMeanPercent = json.optNullableDouble("cloud_cover_mean_percent"),
        windSpeedMeanKph = json.optNullableDouble("wind_speed_mean_kph"),
        conditionLabel = json.optString("condition_label", "Conditions recorded"),
    )
}

private fun parsePhoto(json: JSONObject): Photo {
    val speciesJson = json.optJSONArray("species") ?: JSONArray()
    return Photo(
        id = json.optString("id"),
        hikeId = json.optNullableString("hike_id"),
        url = json.optString("url"),
        thumbnailUrl = json.optString("thumbnail_url"),
        caption = json.optString("caption"),
        takenAt = json.optNullableString("taken_at"),
        createdAt = json.optNullableString("created_at"),
        latitude = json.optNullableDouble("lat"),
        longitude = json.optNullableDouble("lng"),
        width = json.optNullableInt("width"),
        height = json.optNullableInt("height"),
        contentType = json.optString("content_type", "image/jpeg"),
        processingStatus = json.optString("processing_status", "ready"),
        syncState = json.optString("sync_state", "synced"),
        edibilityReadStartedAt = json.optLong(EdibilityReadStartedAt),
        species = List(speciesJson.length()) { index ->
            val item = speciesJson.getJSONObject(index)
            val phenophases = item.optJSONArray("phenophases") ?: JSONArray()
            val history = item.optJSONArray("identification_history") ?: JSONArray()
            SpeciesLabel(
                commonName = item.optString("common_name"),
                scientificName = item.optString("scientific_name"),
                status = item.optString("status"),
                isPrimary = item.optBoolean("is_primary"),
                taxonId = item.optNullableLong("taxon_id"),
                wikipediaUrl = item.optString("wikipedia_url"),
                wikipediaSummary = plainWikipediaSummary(item.optString("wikipedia_summary")),
                observationId = item.optNullableString("observation_id"),
                confidence = item.optString("confidence", "tentative"),
                provenance = item.optString("provenance", "legacy_import"),
                observedOn = item.optNullableString("observed_on"),
                phenophases = List(phenophases.length()) { phenophaseIndex ->
                    val value = phenophases.opt(phenophaseIndex)
                    if (value is JSONObject) value.optString("code") else value?.toString().orEmpty()
                }.filter(String::isNotBlank),
                identificationHistory = List(history.length()) { eventIndex ->
                    val event = history.getJSONObject(eventIndex)
                    IdentificationEvent(
                        id = event.optString("id"),
                        commonName = event.optString("common_name"),
                        scientificName = event.optString("scientific_name"),
                        source = event.optString("source", "legacy_import"),
                        confidence = event.optString("confidence", "tentative"),
                        actor = event.optString("actor"),
                        note = event.optString("note"),
                        becameCurrent = event.optBoolean("became_current"),
                        createdAt = event.optNullableString("created_at"),
                    )
                },
                iconicTaxonName = item.optString("iconic_taxon_name"),
                edibility = parseEdibility(item.optJSONObject("edibility")),
            )
        },
    )
}

private fun parseSpecies(json: JSONObject): SpeciesRecord {
    val encountersJson = json.optJSONArray("encounters") ?: JSONArray()
    val assignmentTaxa = json.optJSONArray("assignment_taxa")
    return SpeciesRecord(
        key = json.optString("key"),
        taxonId = json.optNullableLong("taxon_id"),
        commonName = json.optString("common_name", "Unknown species"),
        scientificName = json.optString("scientific_name"),
        rank = json.optString("rank"),
        iconicTaxonName = json.optString("iconic_taxon_name", "Other"),
        wikipediaUrl = json.optString("wikipedia_url"),
        wikipediaSummary = plainWikipediaSummary(json.optString("wikipedia_summary")),
        encounterCount = json.optInt("encounter_count"),
        hikeCount = json.optInt("hike_count"),
        hikeIds = json.optJSONArray("hike_ids")?.let { array ->
            List(array.length()) { index -> array.optString(index) }
        }.orEmpty(),
        hikeEncounterCounts = json.optJSONObject("hike_encounter_counts")?.let { counts ->
            counts.keys().asSequence().associateWith { hikeId -> counts.optInt(hikeId) }
        }.orEmpty(),
        hikeCoverUrls = json.optJSONObject("hike_cover_urls")?.let { urls ->
            urls.keys().asSequence().associateWith { hikeId -> urls.optString(hikeId) }
        }.orEmpty(),
        hikeLatestSeen = json.optJSONObject("hike_latest_seen")?.let { dates ->
            dates.keys().asSequence().associateWith { hikeId -> dates.optString(hikeId) }
        }.orEmpty(),
        latestSeen = json.optNullableString("latest_seen"),
        coverUrl = json.optString("cover_url"),
        coverThumbnailUrl = json.optString("cover_thumbnail_url"),
        ecology = parseEcology(json.optJSONObject("ecology")),
        edibility = parseEdibility(json.optJSONObject("edibility")),
        edibilityReferenceEnabled = json.optBoolean("edibility_reference_enabled"),
        edibilityDatasetVersion = json.edibilityDatasetVersion(),
        edibilityByTaxon = json.optJSONArray("edibility_by_taxon")?.let { array ->
            (0 until array.length()).mapNotNull { parseEdibility(array.optJSONObject(it)) }
        }.orEmpty(),
        encounters = List(encountersJson.length()) { index ->
            val encounter = encountersJson.getJSONObject(index)
            Encounter(
                photo = parsePhoto(encounter.getJSONObject("photo")),
                hikeId = encounter.optNullableString("hike_id"),
                hikeTitle = encounter.optString("hike_title", "Everyday sighting"),
                hikeDate = encounter.optString("hike_date"),
                locationName = encounter.optString("location_name"),
                observedOn = encounter.optNullableString("observed_on"),
            )
        },
        seasonalHistory = parseSeasonalHistory(json.optJSONObject("seasonal_history")),
        assignmentTaxa = (0 until (assignmentTaxa?.length() ?: 0)).mapNotNull { index ->
            val item = assignmentTaxa?.optJSONObject(index) ?: return@mapNotNull null
            val taxonId = item.optNullableLong("taxon_id")?.takeIf { it > 0 } ?: return@mapNotNull null
            val commonName = item.optString("common_name")
            val scientificName = item.optString("scientific_name")
            if (commonName.isBlank() && scientificName.isBlank()) return@mapNotNull null
            SpeciesAssignmentTaxon(
                taxonId, commonName, scientificName, item.optString("rank"), item.optString("iconic_taxon_name"),
            )
        }.distinctBy { it.taxonId },
    )
}

private fun parseFieldMark(item: JSONObject) = FieldMark(
    id = item.optString("id"),
    hikeId = item.optString("hike_id"),
    recordingSessionId = item.optNullableString("recording_session_id"),
    markedAt = item.optString("marked_at"),
    latitude = item.optDouble("lat"),
    longitude = item.optDouble("lng"),
    accuracyMeters = item.optNullableDouble("accuracy_meters"),
    markType = item.optString("mark_type", "note"),
    note = item.optString("note"),
    syncState = item.optString("sync_state", "synced"),
)

private fun parseSeasonalHistory(value: JSONObject?): SeasonalHistory {
    val root = value ?: JSONObject()
    val months = root.optJSONArray("months") ?: JSONArray()
    val years = root.optJSONArray("years") ?: JSONArray()
    return SeasonalHistory(
        observationCount = root.optInt("observation_count"),
        firstObservedOn = root.optNullableString("first_observed_on"),
        latestObservedOn = root.optNullableString("latest_observed_on"),
        months = List(months.length()) { index ->
            val item = months.getJSONObject(index)
            SeasonalMonth(
                month = item.optInt("month", index + 1),
                label = item.optString("label"),
                count = item.optInt("count"),
                relativeIntensity = item.optDouble("relative_intensity"),
            )
        },
        years = List(years.length()) { index ->
            val item = years.getJSONObject(index)
            SeasonalYear(
                year = item.optInt("year"),
                firstObservedOn = item.optString("first_observed_on"),
                lastObservedOn = item.optString("last_observed_on"),
                observationCount = item.optInt("observation_count"),
            )
        },
        guidance = root.optString("guidance"),
    )
}

fun parsePlaceProfile(json: String): PlaceProfile {
    val root = JSONObject(json)
    val location = root.optJSONObject("location") ?: JSONObject()
    val summary = root.optJSONObject("summary") ?: JSONObject()
    val taxonCounts = root.optJSONArray("taxon_counts") ?: JSONArray()
    val taxonGroups = root.optJSONArray("taxon_groups") ?: JSONArray()
    val visits = root.optJSONArray("visits") ?: JSONArray()
    val routes = root.optJSONArray("routes") ?: JSONArray()
    return PlaceProfile(
        locationId = location.optString("id"),
        name = location.optString("name", "Unknown place"),
        latitude = location.optNullableDouble("lat")?.takeIf { it.isFinite() && it in -90.0..90.0 },
        longitude = location.optNullableDouble("lng")?.takeIf { it.isFinite() && it in -180.0..180.0 },
        firstVisit = summary.optNullableString("first_visit"),
        latestVisit = summary.optNullableString("latest_visit"),
        outingCount = summary.optInt("outing_count"),
        totalDistanceMiles = summary.optDouble("total_distance_miles"),
        totalDurationSeconds = summary.optLong("total_duration_seconds"),
        observationCount = summary.optInt("observation_count"),
        speciesCount = summary.optInt("species_count"),
        taxonCounts = List(taxonCounts.length()) { index ->
            val item = taxonCounts.getJSONObject(index)
            item.optString("name", "Other") to item.optInt("count")
        },
        taxonGroups = List(taxonGroups.length()) { groupIndex ->
            val group = taxonGroups.getJSONObject(groupIndex)
            val species = group.optJSONArray("species") ?: JSONArray()
            PlaceTaxonGroup(
                name = group.optString("name", "Other"),
                count = group.optInt("count"),
                species = List(species.length()) { speciesIndex ->
                    val item = species.getJSONObject(speciesIndex)
                    PlaceSpecies(
                        key = item.optString("key"),
                        taxonId = item.optNullableLong("taxon_id"),
                        commonName = item.optString("common_name", "Unknown species"),
                        scientificName = item.optString("scientific_name"),
                        iconicTaxonName = item.optString("iconic_taxon_name", "Other"),
                        encounterCount = item.optInt("encounter_count"),
                        referencePhotoUrl = item.optString("reference_photo_url"),
                    )
                },
            )
        },
        seasonalHistory = parseSeasonalHistory(root.optJSONObject("seasonal_history")),
        visits = List(visits.length()) { index ->
            val item = visits.getJSONObject(index)
            PlaceVisit(
                hikeId = item.optString("hike_id"),
                title = item.optString("title", "Untitled hike"),
                hikeDate = item.optString("hike_date"),
                distanceMiles = item.optNullableDouble("distance_miles"),
                observationCount = item.optInt("observation_count"),
                speciesCount = item.optInt("species_count"),
                newSpeciesCount = item.optInt("new_species_count"),
                cumulativeSpeciesCount = item.optInt("cumulative_species_count"),
                coverUrl = item.optString("cover_url"),
            )
        },
        guidance = root.optString("guidance"),
        routes = List(routes.length()) { routeIndex ->
            val route = routes.getJSONObject(routeIndex)
            val segments = route.optJSONArray("route_segments") ?: JSONArray()
            MapRoute(
                hikeId = route.optString("hike_id"),
                segments = List(segments.length()) { segmentIndex ->
                    val segment = segments.optJSONArray(segmentIndex) ?: JSONArray()
                    List(segment.length()) { pointIndex ->
                        val point = segment.getJSONObject(pointIndex)
                        RoutePoint(point.optDouble("lat"), point.optDouble("lng"))
                    }
                }.filter { it.size >= 2 },
            )
        }.filter { it.hikeId.isNotBlank() && it.segments.isNotEmpty() },
    )
}

private fun parseComparisonHike(item: JSONObject) = ComparisonHike(
    id = item.optString("id"),
    title = item.optString("title", "Untitled hike"),
    hikeDate = item.optString("hike_date"),
    locationName = item.optString("location_name"),
    distanceMiles = item.optNullableDouble("distance_miles"),
    durationSeconds = item.optNullableLong("duration_seconds"),
    photoCount = item.optInt("photo_count"),
    observationCount = item.optInt("observation_count"),
    speciesCount = item.optInt("species_count"),
)

private fun parseComparisonSpecies(items: JSONArray): List<ComparisonSpecies> =
    List(items.length()) { index ->
        val item = items.getJSONObject(index)
        ComparisonSpecies(
            key = item.optString("key"),
            taxonId = item.optNullableLong("taxon_id"),
            commonName = item.optString("common_name", "Unknown species"),
            scientificName = item.optString("scientific_name"),
            iconicTaxonName = item.optString("iconic_taxon_name", "Other"),
            referencePhotoUrl = item.optString("reference_photo_url"),
        )
    }

private fun parseRouteOverlap(item: JSONObject?): RouteOverlap? {
    item ?: return null
    val routeA = item.optJSONObject("route_a") ?: JSONObject()
    val routeB = item.optJSONObject("route_b") ?: JSONObject()
    val segmentArray = item.optJSONArray("segments") ?: JSONArray()
    fun parseSectionPhoto(photo: JSONObject): RouteOverlapPhoto {
        val species = photo.optJSONArray("species_names") ?: JSONArray()
        return RouteOverlapPhoto(
            id = photo.optString("id"),
            url = photo.optString("url"),
            caption = photo.optString("caption"),
            takenAt = photo.optNullableString("taken_at"),
            speciesNames = List(species.length()) { species.optString(it) }.filter(String::isNotBlank),
            distanceMeters = photo.optDouble("distance_meters"),
        )
    }
    return RouteOverlap(
        reliable = item.optBoolean("reliable"),
        status = item.optString("status"),
        headlinePercent = item.optNullableDouble("headline_percent"),
        routeALengthMeters = routeA.optDouble("length_meters"),
        routeAMatchedMeters = routeA.optDouble("matched_meters"),
        routeAPercent = routeA.optNullableDouble("percent"),
        routeBLengthMeters = routeB.optDouble("length_meters"),
        routeBMatchedMeters = routeB.optDouble("matched_meters"),
        routeBPercent = routeB.optNullableDouble("percent"),
        segments = List(segmentArray.length()) { index ->
            val segment = segmentArray.getJSONObject(index)
            val coordinates = segment.optJSONArray("coordinates") ?: JSONArray()
            val photos = segment.optJSONArray("nearby_photos") ?: JSONArray()
            RouteOverlapSegment(
                id = segment.optString("id", "section-$index"),
                route = segment.optString("route"),
                state = segment.optString("state"),
                distanceMeters = segment.optDouble("distance_meters"),
                coordinates = List(coordinates.length()) { pointIndex ->
                    val point = coordinates.getJSONObject(pointIndex)
                    RoutePoint(point.optDouble("lat"), point.optDouble("lng"))
                },
                nearbyPhotos = List(photos.length()) { photoIndex -> parseSectionPhoto(photos.getJSONObject(photoIndex)) },
            )
        },
        guidance = item.optString("guidance"),
    )
}

private fun parseAtlasPhoto(item: JSONObject?): BotanicalAtlasPhoto? {
    item ?: return null
    val id = item.optString("id")
    if (id.isBlank()) return null
    return BotanicalAtlasPhoto(
        id = id,
        url = item.optString("url"),
        caption = item.optString("caption"),
        takenAt = item.optNullableString("taken_at"),
        hikeId = item.optNullableString("hike_id"),
    )
}

fun parseBotanicalAtlas(json: String): BotanicalAtlasSnapshot {
    val root = JSONObject(json)
    val filters = root.optJSONObject("filters") ?: JSONObject()
    val cells = root.optJSONArray("cells") ?: JSONArray()
    val unlocated = root.optJSONArray("unlocated_evidence") ?: JSONArray()
    val places = root.optJSONArray("places_without_coordinates") ?: JSONArray()
    return BotanicalAtlasSnapshot(
        year = filters.optNullableInt("year"),
        month = filters.optNullableInt("month"),
        taxonId = filters.optNullableLong("taxon_id"),
        phenophase = filters.optNullableString("phenophase"),
        ecologyStatus = filters.optNullableString("ecology_status"),
        offset = root.optInt("offset"),
        limit = root.optInt("limit", 100),
        gridMeters = root.optDouble("grid_meters", 100.0),
        totalCellCount = root.optInt("total_cell_count"),
        assignedPhotoObservations = root.optInt("assigned_photo_observations"),
        uncertainPhotoObservations = root.optInt("uncertain_photo_observations"),
        unlocatedPhotoObservations = root.optInt("unlocated_photo_observations"),
        routeCoverageComplete = root.optBoolean("route_coverage_complete", true),
        cells = List(cells.length()) { index ->
            val cell = cells.getJSONObject(index)
            val species = cell.optJSONArray("species") ?: JSONArray()
            val pairs = cell.optJSONArray("cooccurrences") ?: JSONArray()
            BotanicalAtlasCell(
                cellId = cell.optString("cell_id"),
                gridX = cell.optInt("grid_x"),
                gridY = cell.optInt("grid_y"),
                centerLatitude = cell.optDouble("center_lat"),
                centerLongitude = cell.optDouble("center_lng"),
                speciesCount = cell.optInt("species_count"),
                visitCount = cell.optInt("visit_count"),
                everydayCount = cell.optInt("everyday_count"),
                uncertainCount = cell.optInt("uncertain_count"),
                routeMeters = cell.optDouble("route_meters"),
                species = List(species.length()) { speciesIndex ->
                    val item = species.getJSONObject(speciesIndex)
                    val months = item.optJSONArray("months") ?: JSONArray()
                    val phases = item.optJSONArray("phenophases") ?: JSONArray()
                    val photos = item.optJSONArray("photos") ?: JSONArray()
                    val uncertainPhotos = item.optJSONArray("uncertain_photos") ?: JSONArray()
                    BotanicalAtlasSpecies(
                        speciesKey = item.optString("species_key"),
                        taxonId = item.optNullableLong("taxon_id"),
                        commonName = item.optString("common_name", "Unknown species"),
                        scientificName = item.optString("scientific_name"),
                        firstDate = item.optNullableString("first_date"),
                        latestDate = item.optNullableString("latest_date"),
                        months = List(months.length()) { monthIndex -> months.optInt(monthIndex) },
                        phenophases = List(phases.length()) { phaseIndex -> phases.optString(phaseIndex) }.filter(String::isNotBlank),
                        visitCount = item.optInt("visit_count"),
                        photos = List(photos.length()) { photoIndex -> parseAtlasPhoto(photos.optJSONObject(photoIndex)) }.filterNotNull(),
                        uncertainPhotos = List(uncertainPhotos.length()) { photoIndex -> parseAtlasPhoto(uncertainPhotos.optJSONObject(photoIndex)) }.filterNotNull(),
                        ecologyLabel = item.optString("ecology_label", "unknown"),
                        ecologyRegionCode = item.optString("ecology_region_code"),
                        ecologyPlaceName = item.optString("ecology_place_name"),
                        ecologySource = item.optString("ecology_source"),
                        ecologySourceUrl = item.optString("ecology_source_url"),
                    )
                },
                cooccurrences = List(pairs.length()) { pairIndex ->
                    val item = pairs.getJSONObject(pairIndex)
                    val keys = item.optJSONArray("species_keys") ?: JSONArray()
                    BotanicalAtlasCooccurrence(
                        speciesKeys = List(keys.length()) { keyIndex -> keys.optString(keyIndex) },
                        jointVisitCount = item.optInt("joint_visit_count"),
                    )
                },
            )
        },
        unlocatedEvidence = List(unlocated.length()) { index ->
            val item = unlocated.getJSONObject(index)
            BotanicalAtlasUnlocatedEvidence(
                speciesKey = item.optString("species_key"),
                commonName = item.optString("common_name", "Unknown species"),
                scientificName = item.optString("scientific_name"),
                date = item.optNullableString("date"),
                placeName = item.optString("place_name"),
                photo = parseAtlasPhoto(item.optJSONObject("photo")),
            )
        },
        placesWithoutCoordinates = List(places.length()) { index ->
            val item = places.getJSONObject(index)
            BotanicalAtlasPlaceSummary(
                id = item.optString("id"),
                name = item.optString("name"),
                photoObservationCount = item.optInt("photo_observation_count"),
                speciesCount = item.optInt("species_count"),
                visitCount = item.optInt("visit_count"),
            )
        },
        guidance = root.optString("guidance"),
    )
}

fun parsePersonalCoverage(json: String): PersonalCoverage {
    val root = JSONObject(json)
    val segments = root.optJSONArray("segments") ?: JSONArray()
    return PersonalCoverage(
        hikeId = root.optString("hike_id"),
        status = root.optString("status"),
        reliable = root.optBoolean("reliable"),
        firstVisitUncertain = root.optBoolean("first_visit_uncertain"),
        newGroundMiles = root.optDouble("new_ground_miles"),
        currentTraveledMiles = root.optDouble("current_traveled_miles"),
        uniqueRecordedMilesNearby = root.optDouble("unique_recorded_miles_nearby"),
        traveledMilesNearby = root.optDouble("traveled_miles_nearby"),
        nearbyPriorRouteCount = root.optInt("nearby_prior_route_count"),
        mappedTrailGapAvailable = root.optBoolean("mapped_trail_gap_available"),
        guidance = root.optString("guidance"),
        segments = List(segments.length()) { index ->
            val item = segments.getJSONObject(index)
            val coordinates = item.optJSONArray("coordinates") ?: JSONArray()
            PersonalCoverageSegment(
                id = item.optString("id", "coverage:$index"),
                state = item.optString("state"),
                distanceMeters = item.optDouble("distance_meters"),
                coordinates = List(coordinates.length()) { pointIndex ->
                    val point = coordinates.getJSONObject(pointIndex)
                    RoutePoint(point.optDouble("lat"), point.optDouble("lng"))
                },
            )
        },
    )
}

fun parseHikeComparison(json: String): HikeComparison {
    val root = JSONObject(json)
    val species = root.optJSONObject("species") ?: JSONObject()
    val weather = root.optJSONObject("weather") ?: JSONObject()
    return HikeComparison(
        hikeA = parseComparisonHike(root.optJSONObject("hike_a") ?: JSONObject()),
        hikeB = parseComparisonHike(root.optJSONObject("hike_b") ?: JSONObject()),
        shared = parseComparisonSpecies(species.optJSONArray("shared") ?: JSONArray()),
        onlyA = parseComparisonSpecies(species.optJSONArray("only_a") ?: JSONArray()),
        onlyB = parseComparisonSpecies(species.optJSONArray("only_b") ?: JSONArray()),
        weatherA = parseWeatherSnapshot(weather.optJSONObject("hike_a")),
        weatherB = parseWeatherSnapshot(weather.optJSONObject("hike_b")),
        guidance = root.optString("guidance"),
        routeOverlap = parseRouteOverlap(root.optJSONObject("route_overlap")),
    )
}

private fun parseSecondLookPhoto(item: JSONObject?): SecondLookPhoto? {
    item ?: return null
    return SecondLookPhoto(
        id = item.optString("id"),
        hikeId = item.optNullableString("hike_id"),
        takenAt = item.optNullableString("taken_at"),
        caption = item.optString("caption"),
        url = item.optString("url"),
        thumbnailUrl = item.optString("thumbnail_url"),
    )
}

private fun parseSecondLookObservation(item: JSONObject): SecondLookObservation {
    return SecondLookObservation(
        id = item.optString("id"),
        photoId = item.optString("photo_id"),
        commonName = item.optString("common_name", "Unknown species"),
        scientificName = item.optString("scientific_name"),
        rank = item.optString("rank"),
        status = item.optString("status"),
        updatedAt = item.optNullableString("updated_at"),
        photo = parseSecondLookPhoto(item.optJSONObject("photo")),
    )
}

fun parseSecondLookSnapshot(json: String): SecondLookSnapshot {
    val root = JSONObject(json)
    val candidateRows = root.optJSONArray("candidates") ?: JSONArray()
    val questionRows = root.optJSONArray("questions") ?: JSONArray()
    val candidates = buildList {
        repeat(candidateRows.length()) { index ->
            val item = candidateRows.optJSONObject(index) ?: return@repeat
            val changed = item.optJSONObject("changed") ?: return@repeat
            val related = item.optJSONObject("related") ?: return@repeat
            add(SecondLookCandidate(
                id = item.optString("id"),
                formerTaxonId = item.optNullableLong("former_taxon_id"),
                formerName = item.optString("former_name"),
                formerRank = item.optString("former_rank"),
                matchReason = item.optString("match_reason"),
                relatedRevision = item.optNullableString("related_revision"),
                changed = parseSecondLookObservation(changed),
                related = parseSecondLookObservation(related),
            ))
        }
    }
    val questions = buildList {
        repeat(questionRows.length()) { index ->
            val item = questionRows.optJSONObject(index) ?: return@repeat
            val photos = item.optJSONArray("photos") ?: JSONArray()
            add(ResearchQuestion(
                id = item.optString("id"),
                question = item.optString("question"),
                status = item.optString("status"),
                tentativeName = item.optString("tentative_name"),
                evidence = item.optString("evidence"),
                revisitOn = item.optNullableString("revisit_on"),
                anchorPhoto = parseSecondLookPhoto(item.optJSONObject("anchor_photo")),
                photos = buildList {
                    repeat(photos.length()) { photoIndex ->
                        val link = photos.optJSONObject(photoIndex) ?: return@repeat
                        parseSecondLookPhoto(link.optJSONObject("photo"))?.let { add(ResearchQuestionPhoto(link.optString("role"), it)) }
                    }
                },
            ))
        }
    }
    return SecondLookSnapshot(candidates, questions)
}

fun parseBlindSpotsSnapshot(json: String): BlindSpotsSnapshot {
    val root = JSONObject(json)
    val rows = root.optJSONArray("suggestions") ?: JSONArray()
    val suggestions = buildList {
        repeat(rows.length()) { index ->
            val item = rows.optJSONObject(index) ?: return@repeat
            val photos = item.optJSONArray("photos") ?: JSONArray()
            val parsedPhotos = buildList {
                repeat(photos.length()) { photoIndex ->
                    val photo = photos.optJSONObject(photoIndex) ?: return@repeat
                    val tags = photo.optJSONArray("view_tags") ?: JSONArray()
                    add(BlindSpotPhoto(
                        id = photo.optString("id"),
                        url = photo.optString("url"),
                        thumbnailUrl = photo.optString("thumbnail_url"),
                        checked = photo.optBoolean("checked"),
                        viewTags = List(tags.length()) { tagIndex -> tags.optString(tagIndex) },
                    ))
                }
            }
            add(BlindSpotSuggestion(
                subjectKey = item.optString("subject_key"),
                gapType = item.optString("gap_type"),
                title = item.optString("title"),
                reason = item.optString("reason"),
                nextAction = item.optString("next_action"),
                photoCount = item.optInt("photo_count"),
                visitCount = item.optInt("visit_count"),
                photos = parsedPhotos,
            ))
        }
    }
    return BlindSpotsSnapshot(suggestions, root.optString("guidance"))
}

fun parseTrailMedalHistory(json: String): TrailMedalHistory {
    val root = JSONObject(json)
    val rows = root.optJSONArray("medals") ?: JSONArray()
    val medals = buildList {
        repeat(rows.length()) { index ->
            val item = rows.optJSONObject(index) ?: return@repeat
            val unlock = item.optJSONObject("first_unlock")
            add(TrailMedalHistoryRecord(
                badgeId = item.optString("badge_id"),
                title = item.optString("title"),
                requirement = item.optString("requirement"),
                eligibleNow = item.optBoolean("eligible_now"),
                firstUnlock = unlock?.let {
                    TrailMedalUnlock(
                        earnedAt = it.optNullableString("earned_at"),
                        datePrecision = it.optString("date_precision", "unknown"),
                        evidenceType = it.optString("evidence_type"),
                        sourceHikeId = it.optNullableString("source_hike_id"),
                    )
                },
            ))
        }
    }
    return TrailMedalHistory(medals)
}

fun parseYearbookSnapshot(json: String): YearbookSnapshot {
    val root = JSONObject(json)
    val period = root.optJSONObject("period") ?: JSONObject()
    val summary = root.optJSONObject("summary") ?: JSONObject()
    val cover = root.optJSONObject("cover") ?: JSONObject()
    val season = root.optJSONObject("season") ?: JSONObject()
    fun parsePhotos(key: String): List<YearbookPhoto> {
        val rows = root.optJSONArray(key) ?: JSONArray()
        return buildList {
        repeat(rows.length()) { index ->
            val item = rows.optJSONObject(index) ?: return@repeat
            val photo = YearbookPhoto(
                photoId = item.optString("photo_id"),
                date = item.optString("date"),
                commonName = item.optString("common_name"),
                scientificName = item.optString("scientific_name"),
                caption = item.optString("caption"),
                url = item.optNullableString("url").orEmpty(),
                locationName = item.optNullableString("location_name").orEmpty(),
            )
            if (photo.photoId.isNotBlank()) add(photo)
        }
        }
    }
    val photos = parsePhotos("photos")
    val hiddenPhotos = parsePhotos("hidden_photos")
    fun records(name: String): List<YearbookRecord> {
        val rows = root.optJSONArray(name) ?: JSONArray()
        return buildList {
            repeat(rows.length()) { index ->
                val item = rows.optJSONObject(index) ?: return@repeat
                val nameValue = item.optString("common_name").ifBlank {
                    item.optString("name").ifBlank { item.optString("question") }
                }
                add(YearbookRecord(
                    id = item.optString("id").ifBlank {
                        listOf(item.optString("taxon_id"), item.optString("photo_id"), item.optString("date"))
                            .filter(String::isNotBlank).joinToString(":")
                    },
                    title = item.optString("title").ifBlank { nameValue },
                    commonName = nameValue,
                    scientificName = item.optString("scientific_name"),
                    date = item.optString("date").ifBlank { item.optString("earned_at") },
                    hikeId = item.optNullableString("hike_id"),
                    photoId = item.optNullableString("photo_id"),
                    firstType = item.optString("first_type"),
                    placeName = item.optString("place_id_or_name").ifBlank { item.optString("place_name") },
                    previousRecordDate = item.optNullableString("previous_record_date"),
                    gapDays = if (item.has("gap_days") && !item.isNull("gap_days")) item.optInt("gap_days") else null,
                ))
            }
        }
    }
    val outingRows = root.optJSONArray("outings") ?: JSONArray()
    val outings = buildList {
        repeat(outingRows.length()) { index ->
            val item = outingRows.optJSONObject(index) ?: return@repeat
            add(YearbookOuting(
                id = item.optString("id"),
                title = item.optString("title", "Untitled outing"),
                date = item.optString("hike_date"),
                distanceMiles = item.optNullableDouble("distance_miles") ?: 0.0,
                durationSeconds = item.optLong("duration_seconds"),
                locationName = item.optString("location_name"),
                isArchived = item.optBoolean("is_archived"),
            ))
        }
    }
    val placeRows = summary.optJSONArray("places") ?: JSONArray()
    val places = buildList {
        repeat(placeRows.length()) { index ->
            val item = placeRows.optJSONObject(index) ?: return@repeat
            add(item.optString("name") to item.optInt("outing_count"))
        }
    }
    val sequenceRows = root.optJSONArray("monthly_sequence") ?: JSONArray()
    val sequence = buildList {
        repeat(sequenceRows.length()) { index ->
            val item = sequenceRows.optJSONObject(index) ?: return@repeat
            if (item.optInt("month") !in 1..12) return@repeat
            add(YearbookMonthSummary(
                year = item.optInt("year"),
                month = item.optInt("month"),
                outingCount = item.optInt("outing_count"),
                miles = item.optNullableDouble("miles") ?: 0.0,
                speciesCount = item.optInt("species_count"),
                photoCount = item.optInt("photo_count"),
            ))
        }
    }
    val stageCounts = buildMap {
        val keys = season.optJSONObject("phenophase_counts") ?: JSONObject()
        keys.keys().forEach { key -> put(key, keys.optInt(key)) }
    }
    val hiddenRows = root.optJSONArray("hidden_photo_ids") ?: JSONArray()
    return YearbookSnapshot(
        periodType = period.optString("type", "month"),
        periodStart = period.optString("start"),
        periodEndExclusive = period.optString("end_exclusive"),
        label = period.optString("label"),
        timeZone = period.optString("time_zone", "UTC"),
        isComplete = period.optBoolean("is_complete", true),
        summary = YearbookSummary(
            outingCount = summary.optInt("outing_count"),
            miles = summary.optNullableDouble("miles") ?: 0.0,
            activeSeconds = summary.optLong("active_seconds"),
            placeCount = summary.optInt("place_count"),
            speciesCount = summary.optInt("species_count"),
            photoCount = summary.optInt("photo_count"),
            everydaySpeciesCount = summary.optInt("everyday_species_count"),
            undatedConfirmedCount = summary.optInt("undated_confirmed_count"),
            places = places,
            timedHikeCount = if (summary.has("timed_hike_count")) summary.optInt("timed_hike_count") else null,
        ),
        speciesGroups = run {
            val rows = root.optJSONArray("species_groups") ?: JSONArray()
            buildList {
                repeat(rows.length()) { index ->
                    val item = rows.optJSONObject(index) ?: return@repeat
                    val group = item.optString("group")
                    val count = item.optInt("species_count")
                    fun groupPhoto(it: JSONObject): YearbookPhoto =
                        YearbookPhoto(it.optString("photo_id"), it.optString("date"), it.optString("common_name"),
                            it.optString("scientific_name"), it.optString("caption"), it.optNullableString("url").orEmpty(),
                            it.optNullableString("location_name").orEmpty())
                    val photo = item.optJSONObject("photo")?.let(::groupPhoto)
                    val candidates = item.optJSONArray("photos") ?: JSONArray()
                    val photos = buildList {
                        repeat(candidates.length()) { index ->
                            candidates.optJSONObject(index)?.let { add(groupPhoto(it)) }
                        }
                    }
                    if (group.isNotBlank() && count > 0) add(YearbookSpeciesGroup(group, count, photo, photos))
                }
            }
        },
        outings = outings,
        coverPhotoId = cover.optNullableString("photo_id"),
        coverNote = cover.optString("note"),
        hiddenPhotoIds = (List(hiddenRows.length()) { hiddenRows.optString(it) } + hiddenPhotos.map { it.photoId }).distinct(),
        photos = photos,
        hiddenPhotos = hiddenPhotos,
        firstRecords = records("first_records"),
        firstAtPlace = records("first_at_place"),
        firstThisYear = records("first_this_year"),
        rediscoveries = records("rediscoveries"),
        phenophaseCounts = stageCounts,
        seasonSpecies = run {
            val rows = season.optJSONArray("species") ?: JSONArray()
            buildList {
                repeat(rows.length()) { index ->
                    val item = rows.optJSONObject(index) ?: return@repeat
                    add(YearbookRecord(
                        id = item.optString("species_key"),
                        title = item.optString("name"),
                        commonName = item.optString("name"),
                        scientificName = "",
                        date = "",
                        hikeId = null,
                        photoId = item.optJSONArray("photo_ids")?.optString(0),
                        firstType = item.optJSONArray("phases")?.let { phases ->
                            List(phases.length()) { phases.optString(it) }.joinToString(", ")
                        }.orEmpty(),
                        placeName = "",
                        previousRecordDate = null,
                        gapDays = null,
                    ))
                }
            }
        },
        milestones = records("milestones"),
        openQuestions = records("open_questions"),
        monthlySequence = sequence,
        routes = root.optJSONArray("routes")?.let(::parseMapRoutes).orEmpty(),
        guidance = root.optString("guidance"),
    )
}

fun parseFieldBriefing(json: String): FieldBriefing {
    val root = JSONObject(json)
    val area = root.optJSONObject("area") ?: JSONObject()
    val period = root.optJSONObject("period") ?: JSONObject()
    val sections = root.optJSONArray("sections") ?: JSONArray()
    val questions = root.optJSONArray("research_questions") ?: JSONArray()
    return FieldBriefing(
        sourceProvider = root.optJSONObject("source")?.optString("provider")?.takeIf(String::isNotBlank)
            ?: "iNaturalist",
        areaId = area.optString("id"),
        areaName = area.optString("name", "Selected place"),
        latitude = area.optNullableDouble("lat"),
        longitude = area.optNullableDouble("lng"),
        radiusKm = area.optInt("radius_km", 10),
        targetDate = root.optString("target_date"),
        periodLabel = period.optString("label"),
        sections = List(sections.length()) { sectionIndex ->
            val section = sections.getJSONObject(sectionIndex)
            val items = section.optJSONArray("items") ?: JSONArray()
            BriefingSection(
                title = section.optString("title"),
                items = List(items.length()) { itemIndex ->
                    val item = items.getJSONObject(itemIndex)
                    val reasons = item.optJSONArray("reasons") ?: JSONArray()
                    BriefingItem(
                        key = item.optString("key"),
                        taxonId = item.optNullableLong("taxon_id"),
                        commonName = item.optString("common_name", "Unknown species"),
                        scientificName = item.optString("scientific_name"),
                        iconicTaxonName = item.optString("iconic_taxon_name", "Other"),
                        section = item.optString("section"),
                        reasons = List(reasons.length()) { index -> reasons.optString(index) },
                        referencePhotoUrl = item.optJSONObject("reference_photo")?.optString("url").orEmpty(),
                        referencePhotoAttribution = item.optJSONObject("reference_photo")?.optString("attribution").orEmpty(),
                        referencePhotoLicenseCode = item.optJSONObject("reference_photo")?.optString("license_code").orEmpty(),
                        observationCount = item.optInt("observation_count"),
                        nearbyRank = item.optInt("nearby_rank", itemIndex + 1),
                        frequencyBand = item.optString("frequency_band", "Nearby record"),
                        collected = item.optBoolean("collected"),
                        collectedAt = item.optNullableString("collected_at"),
                        collectionPhotoUrl = item.optNullableString("collection_photo_url"),
                        wikipediaUrl = item.optString("wikipedia_url"),
                        wikipediaSummary = item.optString("wikipedia_summary"),
                        pendingCredit = item.optBoolean("pending_credit"),
                        personalDays = item.optInt("personal_days"),
                    )
                },
            )
        },
        researchQuestions = List(questions.length()) { index ->
            val item = questions.optJSONObject(index) ?: JSONObject()
            val photo = item.optJSONObject("anchor_photo") ?: JSONObject()
            BriefingResearchQuestion(
                id = item.optString("id"),
                question = item.optString("question"),
                status = item.optString("status"),
                tentativeName = item.optString("tentative_name"),
                evidence = item.optString("evidence"),
                revisitOn = item.optNullableString("revisit_on"),
                anchorPhotoUrl = photo.optString("url"),
                anchorPhotoThumbnailUrl = photo.optString("thumbnail_url"),
            )
        },
        guidance = root.optString("guidance"),
    )
}

internal fun plainWikipediaSummary(value: String): String = value
    .replace(Regex("<[^>]*>"), " ")
    .replace("&nbsp;", " ")
    .replace("&amp;", "&")
    .replace("&quot;", "\"")
    .replace("&#39;", "'")
    .replace(Regex("\\s+"), " ")
    .trim()

private fun parseFieldQuest(root: JSONObject): FieldQuest {
    val area = root.optJSONObject("area") ?: JSONObject()
    val period = root.optJSONObject("period") ?: JSONObject()
    val filters = root.optJSONObject("filters") ?: JSONObject()
    return FieldQuest(
        id = root.optString("id"),
        title = root.optString("title", "Field Quest"),
        status = root.optString("status", "active"),
        linkedHikeId = root.optNullableString("linked_hike_id"),
        areaId = area.optString("id"),
        areaName = area.optString("name", "Selected area"),
        latitude = area.optNullableDouble("lat"),
        longitude = area.optNullableDouble("lng"),
        radiusKm = area.optInt("radius_km", 10),
        targetDate = period.optString("target_date"),
        periodLabel = period.optString("label"),
        iconicTaxon = filters.optNullableString("iconic_taxon"),
        progress = parseDiscoveryProgress(root),
        taxa = parseDiscoveryTaxa(root),
    )
}

private fun parseDiscoveryProgress(root: JSONObject): DiscoveryProgress {
    val progress = root.optJSONObject("progress") ?: JSONObject()
    return DiscoveryProgress(
        collectedCount = progress.optInt("collected_count"),
        totalCount = progress.optInt("total_count"),
        remainingCount = progress.optInt("remaining_count"),
    )
}

private fun parseDiscoveryTaxa(root: JSONObject): List<DiscoveryTaxon> {
    val taxa = root.optJSONArray("taxa") ?: JSONArray()
    return List(taxa.length()) { index ->
        val item = taxa.getJSONObject(index)
        val photo = item.optJSONObject("reference_photo")
        DiscoveryTaxon(
            taxonId = item.optLong("taxon_id"),
            commonName = item.optString("common_name", "Unknown species"),
            scientificName = item.optString("scientific_name"),
            iconicTaxonName = item.optString("iconic_taxon_name", "Other"),
            observationCount = item.optInt("observation_count"),
            nearbyRank = item.optInt("nearby_rank", index + 1),
            frequencyBand = item.optString("frequency_band", "Less often reported"),
            referencePhoto = photo?.optString("url")?.takeIf { it.isNotBlank() }?.let { url ->
                DiscoveryPhoto(
                    url = url,
                    attribution = photo.optString("attribution"),
                    licenseCode = photo.optString("license_code"),
                )
            },
            collected = item.optBoolean("collected"),
            collectedAt = item.optNullableString("collected_at"),
            collectionPhotoUrl = item.optNullableString("collection_photo_url"),
            wikipediaUrl = item.optString("wikipedia_url"),
            wikipediaSummary = item.optString("wikipedia_summary"),
            matchReason = item.optString("match_reason"),
            focusOrder = item.optNullableInt("focus_order"),
            pendingCredit = item.optBoolean("pending_credit"),
            personalDays = item.optInt("personal_days"),
        )
    }
}

private fun JSONObject.optNullableString(key: String): String? =
    if (!has(key) || isNull(key)) null else optString(key).takeIf { it.isNotBlank() }

private fun JSONObject.optNullableDouble(key: String): Double? =
    if (!has(key) || isNull(key)) null else optDouble(key).takeUnless { it.isNaN() }

private fun JSONObject.optNullableInt(key: String): Int? =
    if (!has(key) || isNull(key)) null else optInt(key)

private fun JSONObject.optNullableLong(key: String): Long? =
    if (!has(key) || isNull(key)) null else optLong(key)

private fun JSONObject.optNullableBoolean(key: String): Boolean? =
    if (!has(key) || isNull(key)) null else optBoolean(key)
