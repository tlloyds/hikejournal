package com.hikejournal.app

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.hikejournal.app.data.Hike
import com.hikejournal.app.data.AuthAccount
import com.hikejournal.app.data.HikeDraft
import com.hikejournal.app.data.HikeDeletionResult
import com.hikejournal.app.data.ApiException
import com.hikejournal.app.data.HikeJournalRepository
import com.hikejournal.app.data.InatUpdateJob
import com.hikejournal.app.data.InatUpdateItem
import com.hikejournal.app.data.InatUpdateTaxon
import com.hikejournal.app.data.advanceInatUpdateCheck
import com.hikejournal.app.data.MapBounds
import com.hikejournal.app.data.PerformanceTrace
import com.hikejournal.app.data.HikeLocation
import com.hikejournal.app.data.HikeLocationSuggestion
import com.hikejournal.app.data.MediaLocationSummary
import com.hikejournal.app.data.isVideo
import com.hikejournal.app.data.BadgeMetric
import com.hikejournal.app.data.CompanionConfig
import com.hikejournal.app.data.DiscoveryArea
import com.hikejournal.app.data.DiscoveryProgress
import com.hikejournal.app.data.DiscoveryTaxon
import com.hikejournal.app.data.BriefingItem
import com.hikejournal.app.data.FieldQuest
import com.hikejournal.app.data.FieldChecklist
import com.hikejournal.app.data.FieldChecklistKind
import com.hikejournal.app.data.FieldChecklistSpeciesResult
import com.hikejournal.app.data.FieldBriefing
import com.hikejournal.app.data.FieldMark
import com.hikejournal.app.data.FieldCelebration
import com.hikejournal.app.data.CelebrationKind
import com.hikejournal.app.data.IdentificationRevealInbox
import com.hikejournal.app.data.identificationRevealOwner
import com.hikejournal.app.data.singleIdentificationReveal
import com.hikejournal.app.data.captureIdentificationBaseline
import com.hikejournal.app.data.identificationIdentities
import com.hikejournal.app.data.withKnownSpecies
import com.hikejournal.app.data.HikeComparison
import com.hikejournal.app.data.NearbySpecies
import com.hikejournal.app.data.NearbyRiverGauge
import com.hikejournal.app.data.Photo
import com.hikejournal.app.data.PhotoTransferService
import com.hikejournal.app.data.PlaceProfile
import com.hikejournal.app.data.PublishBatchStatus
import com.hikejournal.app.data.PublishBatchRequest
import com.hikejournal.app.data.PublishBatchWork
import com.hikejournal.app.data.PublishItem
import com.hikejournal.app.data.PublishOptions
import com.hikejournal.app.data.PublishQueue
import com.hikejournal.app.data.ReviewCandidate
import com.hikejournal.app.data.ReviewItem
import com.hikejournal.app.data.ReviewQueueMutationFence
import com.hikejournal.app.data.ReviewBatchStatus
import com.hikejournal.app.data.RiverGauge
import com.hikejournal.app.data.RecordedRouteUpload
import com.hikejournal.app.data.RoutePoint
import com.hikejournal.app.data.QuestSightingsMap
import com.hikejournal.app.data.Sighting
import com.hikejournal.app.data.SpeciesLabel
import com.hikejournal.app.data.SpeciesRecord
import com.hikejournal.app.data.SecondLookSnapshot
import com.hikejournal.app.data.SecondLookCandidate
import com.hikejournal.app.data.ResearchQuestion
import com.hikejournal.app.data.BlindSpotsSnapshot
import com.hikejournal.app.data.BlindSpotSuggestion
import com.hikejournal.app.data.TrailMedalHistory
import com.hikejournal.app.data.YearbookEdits
import com.hikejournal.app.data.YearbookSnapshot
import com.hikejournal.app.data.BotanicalAtlasSnapshot
import com.hikejournal.app.data.PersonalCoverage
import com.hikejournal.app.data.SpeciesReviewSelection
import com.hikejournal.app.data.SpeciesReviewBatchWork
import com.hikejournal.app.data.SyncStatus
import com.hikejournal.app.data.SignOutReview
import com.hikejournal.app.data.SyncScheduler
import com.hikejournal.app.data.calculateTrailBadges
import com.hikejournal.app.data.ReviewConfirmationCelebrations
import com.hikejournal.app.data.buildHikeMilestoneCelebration
import com.hikejournal.app.data.buildKnownSpeciesRediscoveryCelebration
import com.hikejournal.app.data.buildIdentificationCelebration
import com.hikejournal.app.data.buildInatUpdateDiscoveryCelebration
import com.hikejournal.app.data.speciesTypeCounts
import com.hikejournal.app.data.reviewQueueAfterDecision
import com.hikejournal.app.data.withoutHikes
import com.hikejournal.app.data.toDiscoveryTaxon
import com.hikejournal.app.data.suggestHikeLocation
import com.hikejournal.app.tracking.HikeTrackingService
import com.hikejournal.app.tracking.TrackingRepository
import com.hikejournal.app.tracking.TrackingSnapshot
import com.hikejournal.app.tracking.TrackingStatus
import java.time.Instant
import java.time.LocalDate
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

enum class LongitudinalDestination { PlaceProfile, FieldBriefing, Comparison, BotanicalAtlas, PersonalCoverage }

private data class MapViewportRequest(
    val west: Double,
    val south: Double,
    val east: Double,
    val north: Double,
    val zoom: Double,
)

internal fun shouldRefreshReviewQueueAfterSync(
    reviewQueueRequested: Boolean,
    previousOutstandingSyncCount: Int,
    outstandingSyncCount: Int,
    connected: Boolean,
): Boolean = reviewQueueRequested &&
    previousOutstandingSyncCount > 0 &&
    outstandingSyncCount == 0 &&
    connected

internal fun shouldRefreshReviewQueueAfterReconnect(
    reviewQueueRequested: Boolean,
    previousConnected: Boolean?,
    connected: Boolean,
): Boolean = reviewQueueRequested && previousConnected == false && connected

data class AppState(
    val authRequired: Boolean = BuildConfig.GOOGLE_AUTH_ENABLED,
    val authAccount: AuthAccount? = null,
    val isAuthLoading: Boolean = false,
    val authError: String? = null,
    val hikes: List<Hike> = emptyList(),
    val hikeLocations: List<HikeLocation> = emptyList(),
    val locationLibraryStateCode: String? = null,
    val isHikeLocationsLoading: Boolean = false,
    val journal: Hike? = null,
    val species: List<SpeciesRecord> = emptyList(),
    val speciesDetail: SpeciesRecord? = null,
    val isSpeciesDetailLoading: Boolean = false,
    val speciesDetailLoadFailed: Boolean = false,
    val placeProfile: PlaceProfile? = null,
    val fieldBriefing: FieldBriefing? = null,
    val hikeComparison: HikeComparison? = null,
    val botanicalAtlas: BotanicalAtlasSnapshot? = null,
    val personalCoverage: PersonalCoverage? = null,
    val coveragePlaceName: String = "",
    val discoveryAreas: List<DiscoveryArea> = emptyList(),
    val nearbySpecies: NearbySpecies? = null,
    val speciesQuests: List<FieldQuest> = emptyList(),
    val fieldChecklists: List<FieldChecklist> = emptyList(),
    val unassignedFieldChecklists: List<FieldChecklist> = emptyList(),
    val unassignedChecklistNeedsReview: Boolean = false,
    val inatUpdateJob: InatUpdateJob? = null,
    val isInatUpdateLoading: Boolean = false,
    val pendingInatUpdateDecisionCount: Int = 0,
    val secondLookSnapshot: SecondLookSnapshot = SecondLookSnapshot(),
    val isSecondLookLoading: Boolean = false,
    val pendingSecondLookOperationCount: Int = 0,
    val blindSpotsSnapshot: BlindSpotsSnapshot = BlindSpotsSnapshot(),
    val isBlindSpotsLoading: Boolean = false,
    val questMapQuest: FieldQuest? = null,
    val questMapNearby: NearbySpecies? = null,
    val questMapTaxon: DiscoveryTaxon? = null,
    val questSightingsMap: QuestSightingsMap? = null,
    val sightings: List<Sighting> = emptyList(),
    val mapRouteSegments: List<List<com.hikejournal.app.data.RoutePoint>> = emptyList(),
    val mapPhotoCount: Int = 0,
    val mapBounds: MapBounds? = null,
    val reviewQueue: List<ReviewItem> = emptyList(),
    val publishQueue: PublishQueue = PublishQueue(false, 0, 0, 0, emptyList()),
    val companionConfig: CompanionConfig = CompanionConfig(webUrl = BuildConfig.DEFAULT_WEB_URL),
    val isLoading: Boolean = true,
    val openingHikeId: String? = null,
    val isRefreshing: Boolean = false,
    val isOffline: Boolean = false,
    val isReviewOffline: Boolean = false,
    val isPublishOffline: Boolean = false,
    val error: String? = null,
    val notice: String? = null,
    val celebration: FieldCelebration? = null,
    val uploadCurrent: Int = 0,
    val uploadTotal: Int = 0,
    val isSpeciesLoading: Boolean = false,
    val isSpeciesRefreshing: Boolean = false,
    val isBadgeLoading: Boolean = false,
    val badgesHydrated: Boolean = false,
    val trailMedalHistory: TrailMedalHistory? = null,
    val yearbook: YearbookSnapshot? = null,
    val isYearbookLoading: Boolean = false,
    val badgeNotice: String? = null,
    val isDiscoveryLoading: Boolean = false,
    val isSavingQuest: Boolean = false,
    val discoveryNotice: String? = null,
    val isQuestMapLoading: Boolean = false,
    val questMapNotice: String? = null,
    val isMapLoading: Boolean = false,
    val isReviewLoading: Boolean = false,
    val decidingReviewId: String? = null,
    val identifyingReviewId: String? = null,
    val isBatchIdentifying: Boolean = false,
    val batchProgress: ReviewBatchStatus? = null,
    val resolvingSpeciesInfoPhotoId: String? = null,
    val prioritizingPhotoId: String? = null,
    val isConnectingInat: Boolean = false,
    val inatConnectionError: String? = null,
    val inatAuthorizationUrl: String? = null,
    val reviewUpdateId: String? = null,
    val speciesAssignmentId: String? = null,
    val coverUpdateId: String? = null,
    val weatherUpdateId: String? = null,
    val deletingHikeId: String? = null,
    val isPublishLoading: Boolean = false,
    val publishingId: String? = null,
    val isBatchPublishing: Boolean = false,
    val publishBatchProgress: PublishBatchStatus? = null,
    val publishNotice: String? = null,
    val syncStatus: SyncStatus = SyncStatus(),
    val signOutReview: SignOutReview? = null,
    val isSyncing: Boolean = false,
    val tracking: TrackingSnapshot? = null,
    val trackingMarks: List<FieldMark> = emptyList(),
    val isLongitudinalLoading: Boolean = false,
    val longitudinalDestination: LongitudinalDestination? = null,
    val riverGaugeOptions: List<RiverGauge> = emptyList(),
    val riverPeriodDays: Int = 7,
    val isRiverGaugeLoading: Boolean = false,
    val isAddingRiverGauge: Boolean = false,
    val riverGaugeSettingsError: String? = null,
    val nearbyRiverGauges: List<NearbyRiverGauge> = emptyList(),
    val nearbyRiverGaugeLocationName: String? = null,
    val isNearbyRiverGaugeLoading: Boolean = false,
    val nearbyRiverGaugeError: String? = null,
    val trackingOpenRequestToken: Long = 0L,
    val trackingEndRequestToken: Long = 0L,
    val trackingPauseRequestToken: Long = 0L,
    val isFinalizingTracking: Boolean = false,
)

internal fun AppState.withoutLongitudinalScreens(): AppState = copy(
    placeProfile = null,
    fieldBriefing = null,
    hikeComparison = null,
    botanicalAtlas = null,
    personalCoverage = null,
    coveragePlaceName = "",
    isLongitudinalLoading = false,
    longitudinalDestination = null,
    isRiverGaugeLoading = false,
)

class AppViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = HikeJournalRepository(application)
    private val inatDecisionMutex = Mutex()
    private val pendingConfirmedCelebrations = mutableListOf<Pair<String, FieldCelebration>>()
    private var inatGuideOwner: String? = null
    private var inatGuideSnapshot: List<SpeciesRecord>? = null
    private val acceptedInatTaxa = mutableListOf<InatUpdateTaxon>()
    private val trackingRepository = TrackingRepository.get(application)
    private val appContext = application.applicationContext
    private val _state = MutableStateFlow(
        AppState(
            authAccount = repository.authAccount,
            isAuthLoading = BuildConfig.GOOGLE_AUTH_ENABLED && repository.hasStoredSession,
            locationLibraryStateCode = repository.selectedLocationStateCode,
            riverGaugeOptions = repository.riverGauges(),
            fieldChecklists = repository.loadFieldChecklists(),
            unassignedFieldChecklists = if (repository.authAccount != null) repository.loadUnassignedFieldChecklists() else emptyList(),
            unassignedChecklistNeedsReview = repository.authAccount != null && repository.unassignedFieldChecklistsNeedReview(),
            inatUpdateJob = repository.authAccount?.let { repository.cachedInatUpdateJob() },
            pendingInatUpdateDecisionCount = repository.pendingInatUpdateDecisionCount(),
        ),
    )
    val state: StateFlow<AppState> = _state.asStateFlow()
    private var isSpeciesDiscoveryIndexLoading = false
    private var observedSpeciesBatchWorkId: UUID? = null
    private var observedPublishBatchWorkId: UUID? = null
    private var handledSpeciesBatchWorkId: UUID? = null
    private val identificationReveals = IdentificationRevealInbox(appContext)
    private val identificationRevealMutex = Mutex()
    private val fieldChecklistSyncMutex = Mutex()
    private var handledPublishBatchWorkId: UUID? = null
    private var mapDataValidated = false
    private var mapViewportJob: Job? = null
    private var speciesDetailJob: Job? = null
    private var mapViewportRequestGeneration = 0
    private var lastMapViewport: MapViewportRequest? = null
    private var loadedTrackingMarksForHikeId: String? = null
    private var reviewQueueRequested = false
    private val reviewQueueMutationFence = ReviewQueueMutationFence()
    private var reviewConfirmationOwner: String? = null
    private var reviewConfirmationGuide: ReviewConfirmationCelebrations? = null
    private var reviewConfirmationGuideJob: Job? = null
    private val reviewConfirmationsAwaitingGuide = mutableListOf<Pair<ReviewCandidate, ReviewItem>>()
    private var fieldBriefingLocationId: String? = null
    private var botanicalAtlasPlaceId: String? = null
    private var personalCoverageHikeId: String? = null

    val serverUrl: String get() = repository.serverUrl
    val pairingKey: String get() = repository.pairingKey

    init {
        // Reconcile any durable operation whose enqueue completed just before the process died.
        SyncScheduler.schedule(appContext)
        viewModelScope.launch {
            try {
                val recovered = trackingRepository.recover()
                if (recovered?.status in setOf(TrackingStatus.STARTING, TrackingStatus.RECORDING)) {
                    // An Activity launch is a foreground-safe opportunity to restore a service
                    // that may have been killed while its durable recording remained active.
                    HikeTrackingService.start(appContext)
                }
            } catch (error: Exception) {
                runCatching {
                    trackingRepository.pauseAfterServiceFailure(
                        "Hike tracking paused because Android could not restore the GPS service.",
                    )
                }
                _state.update { it.copy(error = error.userMessage()) }
            }
            trackingRepository.snapshots.collect { snapshot ->
                _state.update {
                    it.copy(
                        tracking = snapshot?.takeUnless { current -> current.status == TrackingStatus.FINISHED },
                        isFinalizingTracking = snapshot?.status == TrackingStatus.FINALIZING,
                    )
                }
                val activeHikeId = snapshot?.hikeId
                if (activeHikeId != null && activeHikeId != loadedTrackingMarksForHikeId) {
                    loadedTrackingMarksForHikeId = activeHikeId
                    val marks = runCatching { repository.loadLocalFieldMarks(activeHikeId) }.getOrDefault(emptyList())
                    _state.update { it.copy(trackingMarks = marks) }
                } else if (activeHikeId == null) {
                    loadedTrackingMarksForHikeId = null
                    _state.update { it.copy(trackingMarks = emptyList()) }
                }
            }
        }
        viewModelScope.launch {
            var previousOutstandingSyncCount = 0
            var previousConnected: Boolean? = null
            repository.syncStatus.collect { syncStatus ->
                if (BuildConfig.GOOGLE_AUTH_ENABLED &&
                    _state.value.authAccount != null &&
                    !repository.hasStoredSession
                ) {
                    markAuthenticationExpired()
                }
                val outstandingSyncCount = syncStatus.pendingCount +
                    syncStatus.syncingCount +
                    syncStatus.needsAttentionCount
                val reviewUploadsSettled = shouldRefreshReviewQueueAfterSync(
                    reviewQueueRequested = reviewQueueRequested,
                    previousOutstandingSyncCount = previousOutstandingSyncCount,
                    outstandingSyncCount = outstandingSyncCount,
                    connected = syncStatus.connected,
                )
                val reviewConnectionRestored = shouldRefreshReviewQueueAfterReconnect(
                    reviewQueueRequested = reviewQueueRequested,
                    previousConnected = previousConnected,
                    connected = syncStatus.connected,
                )
                if (previousConnected == false && syncStatus.connected) showNextIdentificationReveal()
                previousOutstandingSyncCount = outstandingSyncCount
                previousConnected = syncStatus.connected
                val journalNeedsRemoteUrls = syncStatus.connected &&
                    syncStatus.pendingCount == 0 &&
                    syncStatus.syncingCount == 0 &&
                    _state.value.journal?.photos.orEmpty().any { photo ->
                        photo.syncState != "synced" || photo.url.startsWith("file:")
                    }
                val journalCoverNeedsRemoteUrl = syncStatus.connected &&
                    _state.value.coverUpdateId == null &&
                    _state.value.journal?.let { journal ->
                        journal.coverUrl.startsWith("file:") && journal.id !in syncStatus.coverSyncHikeIds
                    } == true
                val archiveNeedsRemoteCoverUrls = syncStatus.connected &&
                    _state.value.coverUpdateId == null &&
                    _state.value.hikes.any { hike ->
                        hike.coverPhotoId != null &&
                            hike.coverUrl.startsWith("file:") &&
                            hike.id !in syncStatus.coverSyncHikeIds
                    }
                _state.update {
                    it.copy(
                        syncStatus = syncStatus,
                        isOffline = !syncStatus.connected || it.isOffline && syncStatus.pendingCount > 0,
                    )
                }
                if (journalNeedsRemoteUrls || journalCoverNeedsRemoteUrl) {
                    refreshJournalAfterSync(_state.value.journal?.id ?: return@collect)
                }
                if (archiveNeedsRemoteCoverUrls) {
                    // Successful upload sync removes its temporary local file. Replace any
                    // archive covers that still point to that file with the permanent URL.
                    refreshLibrary(showRefreshIndicator = false)
                }
                if (reviewUploadsSettled || reviewConnectionRestored) {
                    loadReviewQueue(force = true)
                }
            }
        }
        observeSpeciesReviewBatchWork()
        observePublishBatchWork()
        if (BuildConfig.GOOGLE_AUTH_ENABLED) {
            if (repository.hasStoredSession) restoreAuthenticatedSession() else {
                _state.update { it.copy(isLoading = false, isAuthLoading = false) }
            }
        } else {
            beginAppLoad()
        }
    }

    private fun beginAppLoad() {
        syncFieldChecklists()
        showNextIdentificationReveal()
        refreshCompanionConfig()
        primeMapData()
        loadInitialLibrary()
    }

    private fun restoreAuthenticatedSession() {
        viewModelScope.launch {
            val refreshed = runCatching { repository.refreshAuthSession() }
            if (refreshed.isSuccess) {
                runCatching { repository.retryAuthenticationAttention() }
                _state.update {
                    it.copy(
                        authAccount = refreshed.getOrThrow(),
                        fieldChecklists = repository.loadFieldChecklists(),
                        unassignedFieldChecklists = repository.loadUnassignedFieldChecklists(),
                        unassignedChecklistNeedsReview = repository.unassignedFieldChecklistsNeedReview(),
                        inatUpdateJob = repository.cachedInatUpdateJob(),
                        pendingInatUpdateDecisionCount = repository.pendingInatUpdateDecisionCount(),
                        isAuthLoading = false,
                        authError = null,
                    )
                }
                beginAppLoad()
            } else if (repository.hasStoredSession) {
                _state.update {
                    it.copy(
                        authAccount = repository.authAccount,
                        fieldChecklists = repository.loadFieldChecklists(),
                        unassignedFieldChecklists = repository.loadUnassignedFieldChecklists(),
                        unassignedChecklistNeedsReview = repository.unassignedFieldChecklistsNeedReview(),
                        inatUpdateJob = repository.cachedInatUpdateJob(),
                        pendingInatUpdateDecisionCount = repository.pendingInatUpdateDecisionCount(),
                        isAuthLoading = false,
                        authError = null,
                    )
                }
                beginAppLoad()
            } else {
                _state.update {
                    AppState(
                        authRequired = true,
                        isLoading = false,
                        isAuthLoading = false,
                        authError = "Your sign-in expired. Choose your Google account to continue.",
                        locationLibraryStateCode = repository.selectedLocationStateCode,
                        riverGaugeOptions = repository.riverGauges(),
                        fieldChecklists = repository.loadFieldChecklists(),
                        unassignedFieldChecklists = repository.loadUnassignedFieldChecklists(),
                        unassignedChecklistNeedsReview = repository.unassignedFieldChecklistsNeedReview(),
                    )
                }
            }
        }
    }

    fun signInWithGoogle(credential: String, nonce: String) {
        viewModelScope.launch {
            _state.update { it.copy(isAuthLoading = true, authError = null) }
            val authenticated = runCatching { repository.authenticateGoogle(credential, nonce) }
            if (authenticated.isSuccess) {
                runCatching { repository.retryAuthenticationAttention() }
                _state.update {
                    it.copy(
                        authAccount = authenticated.getOrThrow(),
                        fieldChecklists = repository.loadFieldChecklists(),
                        unassignedFieldChecklists = repository.loadUnassignedFieldChecklists(),
                        unassignedChecklistNeedsReview = repository.unassignedFieldChecklistsNeedReview(),
                        inatUpdateJob = repository.cachedInatUpdateJob(),
                        pendingInatUpdateDecisionCount = repository.pendingInatUpdateDecisionCount(),
                        isAuthLoading = false,
                        authError = null,
                        isLoading = true,
                    )
                }
                beginAppLoad()
            } else {
                _state.update { it.copy(isAuthLoading = false, authError = authenticated.exceptionOrNull()?.userMessage()) }
            }
        }
    }

    private fun markAuthenticationExpired() {
        speciesDetailJob?.cancel()
        _state.update {
            it.copy(
                authRequired = true,
                authAccount = null,
                fieldChecklists = emptyList(),
                unassignedFieldChecklists = emptyList(),
                unassignedChecklistNeedsReview = false,
                isAuthLoading = false,
                authError = "Your sign-in expired. Choose your Google account to continue.",
                isOffline = false,
                isReviewOffline = false,
                isPublishOffline = false,
                speciesDetail = null,
                isSpeciesDetailLoading = false,
                speciesDetailLoadFailed = false,
                error = null,
            )
        }
    }

    private fun handleAuthenticationFailure(error: Throwable): Boolean {
        if (BuildConfig.GOOGLE_AUTH_ENABLED && error is ApiException && error.statusCode == 401) {
            markAuthenticationExpired()
            return true
        }
        return false
    }

    fun beginGoogleSignIn() {
        _state.update { it.copy(isAuthLoading = true, authError = null) }
    }

    fun reportGoogleSignInError(message: String) {
        _state.update { it.copy(isAuthLoading = false, authError = message) }
    }

    fun signOut() {
        runSignOut(keepLocalWork = false)
    }

    fun signOutAndKeepLocalWork() {
        runSignOut(keepLocalWork = true)
    }

    private fun runSignOut(keepLocalWork: Boolean) {
        closeSpecies()
        _state.update { it.copy(isAuthLoading = true, authError = null, signOutReview = null) }
        viewModelScope.launch {
            runCatching { repository.signOut(keepLocalWork = keepLocalWork) }
                .onSuccess(::completeSignOut)
                .onFailure { error ->
                    _state.update {
                        it.copy(isAuthLoading = false, authError = error.userMessage())
                    }
                }
        }
    }

    fun syncAndSignOut() {
        _state.update { it.copy(isAuthLoading = true, signOutReview = null, error = null) }
        viewModelScope.launch {
            runCatching { repository.syncNow() }
            runCatching { repository.signOut() }
                .onSuccess(::completeSignOut)
                .onFailure { error ->
                    _state.update {
                        it.copy(isAuthLoading = false, error = error.userMessage())
                    }
                }
        }
    }

    fun dismissSignOutReview() {
        _state.update { it.copy(signOutReview = null) }
    }

    private fun completeSignOut(review: SignOutReview?) {
        if (review != null) {
            _state.update { it.copy(isAuthLoading = false, signOutReview = review) }
            return
        }
        _state.value = AppState(
            authRequired = BuildConfig.GOOGLE_AUTH_ENABLED,
            isLoading = false,
            locationLibraryStateCode = repository.selectedLocationStateCode,
            riverGaugeOptions = repository.riverGauges(),
            fieldChecklists = repository.loadFieldChecklists(),
        )
    }

    fun deleteAccount() {
        viewModelScope.launch {
            _state.update { it.copy(isAuthLoading = true, error = null) }
            runCatching { repository.deleteAccount() }
                .onSuccess {
                    closeSpecies()
                    _state.value = AppState(
                        authRequired = BuildConfig.GOOGLE_AUTH_ENABLED,
                        isLoading = false,
                        notice = "Your HikeJournal account was deleted.",
                        locationLibraryStateCode = repository.selectedLocationStateCode,
                        riverGaugeOptions = repository.riverGauges(),
                        fieldChecklists = emptyList(),
                    )
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(isAuthLoading = false, error = error.userMessage())
                    }
                }
        }
    }

    /**
     * Capability discovery is deliberately fail-open. Older companions can omit this endpoint
     * and offline startup continues to use the build's existing web-link fallback.
     */
    private fun refreshCompanionConfig() {
        val requestedServerUrl = repository.serverUrl
        viewModelScope.launch {
            runCatching { repository.loadCompanionConfig() }
                .onSuccess { config ->
                    if (repository.serverUrl == requestedServerUrl) {
                        _state.update { it.copy(companionConfig = config) }
                    }
                }
        }
    }

    private fun observeSpeciesReviewBatchWork() {
        viewModelScope.launch {
            WorkManager.getInstance(appContext)
                .getWorkInfosForUniqueWorkFlow(SpeciesReviewBatchWork.WorkName)
                .collect { workInfos ->
                    val work = workInfos.firstOrNull() ?: return@collect
                    // A job may have finished before this ViewModel existed. Its persisted
                    // reveal does not depend on adopting a running WorkManager job.
                    if (work.state == WorkInfo.State.SUCCEEDED) showNextIdentificationReveal()
                    if (!adoptSpeciesBatchWork(work)) return@collect
                    val status = if (work.state.isFinished) {
                        SpeciesReviewBatchWork.statusFromData(work.outputData)
                            ?: SpeciesReviewBatchWork.statusFromData(work.progress)
                    } else {
                        SpeciesReviewBatchWork.statusFromData(work.progress)
                    }
                    when (work.state) {
                        WorkInfo.State.ENQUEUED, WorkInfo.State.RUNNING, WorkInfo.State.BLOCKED -> {
                            _state.update { current ->
                                current.copy(
                                    isBatchIdentifying = true,
                                    batchProgress = status ?: current.batchProgress,
                                )
                            }
                        }
                        WorkInfo.State.SUCCEEDED, WorkInfo.State.FAILED, WorkInfo.State.CANCELLED -> {
                            if (handledSpeciesBatchWorkId == work.id) return@collect
                            handledSpeciesBatchWorkId = work.id
                            finishSpeciesReviewBatch(work, status)
                        }
                        else -> Unit
                    }
                }
        }
    }

    private fun adoptSpeciesBatchWork(work: WorkInfo): Boolean {
        if (observedSpeciesBatchWorkId == null) {
            if (work.state.isFinished) return false
            observedSpeciesBatchWorkId = work.id
        }
        return observedSpeciesBatchWorkId == work.id
    }

    private fun adoptPublishBatchWork(work: WorkInfo): Boolean {
        if (observedPublishBatchWorkId == null) {
            if (work.state.isFinished) return false
            observedPublishBatchWorkId = work.id
        }
        return observedPublishBatchWorkId == work.id
    }

    private fun finishSpeciesReviewBatch(work: WorkInfo, status: ReviewBatchStatus?) {
        val completed = work.state == WorkInfo.State.SUCCEEDED && status?.state == "completed"
        val terminalStatus = status ?: ReviewBatchStatus(
            jobId = "",
            state = if (completed) "completed" else "failed",
            totalPhotos = 0,
            processedCount = 0,
            processedPhotoIds = emptyList(),
            currentPhotoNumber = 0,
            currentPhotoId = null,
            totalGroups = 0,
            currentGroup = 0,
            groupedCount = 0,
            individualCount = 0,
            warnings = emptyList(),
            error = work.outputData.getString(SpeciesReviewBatchWork.ProgressError)
                ?.takeIf(String::isNotBlank),
            items = emptyList(),
        )
        if (completed) {
            _state.update { current ->
                current.copy(
                    isBatchIdentifying = false,
                    batchProgress = terminalStatus,
                    isOffline = false,
                    isReviewOffline = false,
                    error = null,
                    notice = buildSpeciesReviewBatchNotice(
                        status = terminalStatus,
                        species = current.species,
                    ),
                )
            }
            loadReviewQueue(force = true)
        } else {
            _state.update { current ->
                current.copy(
                    isBatchIdentifying = false,
                    batchProgress = terminalStatus.copy(state = "failed"),
                    isReviewLoading = true,
                    error = terminalStatus.error
                        ?: "The species review batch could not complete. Refresh the review queue to see any IDs that were saved.",
                )
            }
            viewModelScope.launch {
                val reviewResult = runCatching { repository.loadReviewQueue() }.getOrNull()
                _state.update { current ->
                    current.copy(
                        reviewQueue = reviewResult?.value ?: current.reviewQueue,
                        isReviewLoading = false,
                        isReviewOffline = reviewResult?.fromCache ?: current.isReviewOffline,
                    )
                }
            }
        }
    }

    private fun buildSpeciesReviewBatchNotice(
        status: ReviewBatchStatus,
        species: List<SpeciesRecord>,
        suggestionCount: Int? = null,
    ): String = buildString {
        append("Species ID complete · ${status.processedCount} photo")
        if (status.processedCount != 1) append('s')
        append(" · ${status.totalGroups} request")
        if (status.totalGroups != 1) append('s')
        val counts = speciesTypeCounts(species)
        append(". Field Guide: ${counts.total} confirmed species")
        suggestionCount?.takeIf { it > 0 }?.let { count ->
            append(" · $count suggestion")
            if (count != 1) append('s')
            append(" ready")
        }
        if (status.warnings.isNotEmpty()) append(". ${status.warnings.first()}")
    }

    private fun badgeMetricProgress(badges: List<com.hikejournal.app.data.TrailBadge>, metric: BadgeMetric): String {
        val series = badges.filter { it.definition.metric == metric }
        val current = series.firstOrNull()?.current ?: 0.0
        val next = series.firstOrNull { !it.earned }
        fun format(value: Double): String = if (metric == BadgeMetric.TotalMiles || metric == BadgeMetric.LongestHike) {
            String.format(Locale.US, "%.1f", value)
        } else {
            value.toInt().toString()
        }
        return next?.let { "${format(current)}/${format(it.definition.target)}" } ?: format(current)
    }

    private fun buildHikeSaveNotice(
        hike: Hike,
        hikes: List<Hike>,
        species: List<SpeciesRecord>,
        quests: List<FieldQuest>,
    ): String {
        val badges = calculateTrailBadges(hikes, species, quests)
        val title = hike.title.trim().ifBlank { "Untitled hike" }
        return "\"$title\" saved. Trail progress: " +
            "${badgeMetricProgress(badges, BadgeMetric.HikeCount)} hikes · " +
            "${badgeMetricProgress(badges, BadgeMetric.TotalMiles)} lifetime miles · " +
            "${badgeMetricProgress(badges, BadgeMetric.LongestHike)} longest hike"
    }

    private fun observePublishBatchWork() {
        viewModelScope.launch {
            WorkManager.getInstance(appContext)
                .getWorkInfosForUniqueWorkFlow(PublishBatchWork.WorkName)
                .collect { workInfos ->
                    val work = workInfos.firstOrNull() ?: return@collect
                    if (!adoptPublishBatchWork(work)) return@collect
                    val status = if (work.state.isFinished) {
                        PublishBatchWork.statusFromData(work.outputData)
                            ?: PublishBatchWork.statusFromData(work.progress)
                    } else {
                        PublishBatchWork.statusFromData(work.progress)
                    }
                    when (work.state) {
                        WorkInfo.State.ENQUEUED, WorkInfo.State.RUNNING, WorkInfo.State.BLOCKED -> {
                            _state.update { current ->
                                current.copy(
                                    isBatchPublishing = true,
                                    publishBatchProgress = status ?: current.publishBatchProgress,
                                )
                            }
                        }
                        WorkInfo.State.SUCCEEDED, WorkInfo.State.FAILED, WorkInfo.State.CANCELLED -> {
                            if (handledPublishBatchWorkId == work.id) return@collect
                            handledPublishBatchWorkId = work.id
                            finishPublishBatch(work, status)
                        }
                        else -> Unit
                    }
                }
        }
    }

    private fun finishPublishBatch(work: WorkInfo, status: PublishBatchStatus?) {
        val completed = work.state == WorkInfo.State.SUCCEEDED && status?.state == "completed"
        val terminalStatus = status ?: PublishBatchStatus(
            jobId = "",
            state = if (completed) "completed" else "failed",
            totalGroups = 0,
            processedGroupCount = 0,
            postedGroupCount = 0,
            failedGroupCount = 0,
            partialGroupCount = 0,
            totalPhotos = 0,
            processedPhotoCount = 0,
            currentGroup = 0,
            currentGroupPhotoCount = 0,
            processedObservationIds = emptyList(),
            processedPhotoIds = emptyList(),
            errors = emptyList(),
            error = work.outputData.getString(PublishBatchWork.ProgressError)
                ?.takeIf(String::isNotBlank),
        )
        if (completed) {
            _state.update { current ->
                current.copy(
                    isBatchPublishing = false,
                    publishBatchProgress = terminalStatus,
                    isOffline = false,
                    error = null,
                    publishNotice = buildPublishBatchNotice(terminalStatus),
                )
            }
            loadPublishQueue(force = true)
        } else {
            _state.update { current ->
                current.copy(
                    isBatchPublishing = false,
                    publishBatchProgress = terminalStatus.copy(state = "failed"),
                    error = terminalStatus.error
                        ?: "The iNaturalist publish batch could not complete. Refresh the publishing queue to see any posts that were saved.",
                )
            }
        }
    }

    private fun buildPublishBatchNotice(status: PublishBatchStatus): String = buildString {
        append("iNaturalist publish complete · ${status.postedGroupCount} observation")
        if (status.postedGroupCount != 1) append('s')
        append(" · ${status.processedPhotoCount} photo")
        if (status.processedPhotoCount != 1) append('s')
        if (status.failedGroupCount > 0 || status.partialGroupCount > 0) {
            append(". ${status.failedGroupCount} could not be created and ${status.partialGroupCount} need photo attention")
        }
        status.errors.firstOrNull()?.let { append(". $it") }
    }

    private fun loadInitialLibrary() {
        viewModelScope.launch {
            val cachedHikes = runCatching { repository.loadCachedHikes() }.getOrNull()
            if (cachedHikes != null) {
                _state.update {
                    it.copy(
                        hikes = cachedHikes,
                        isLoading = false,
                        isOffline = true,
                        error = null,
                    )
                }
            }
            // Revalidate after the cached archive is on screen. Do not turn this background
            // refresh into a loading state; the existing archive remains useful meanwhile.
            refreshLibrary(initial = cachedHikes == null, showRefreshIndicator = false)
        }
    }

    private fun primeMapData() {
        viewModelScope.launch {
            runCatching { repository.loadCachedMapData() }
                .onSuccess { cached ->
                    if (!cached.available) return@onSuccess
                    _state.update { state ->
                        if (state.sightings.isNotEmpty() || state.mapRouteSegments.isNotEmpty()) {
                            state
                        } else {
                            state.copy(
                                sightings = cached.sightings,
                                mapRouteSegments = cached.routeSegments,
                            )
                        }
                    }
                }
        }
    }

    fun refreshLibrary(initial: Boolean = false, showRefreshIndicator: Boolean = !initial) {
        viewModelScope.launch {
            _state.update {
                it.copy(
                    isLoading = initial && it.hikes.isEmpty(),
                    isRefreshing = showRefreshIndicator,
                    error = null,
                )
            }
            runCatching { repository.loadHikes() }
                .onSuccess { result ->
                    _state.update {
                        it.copy(
                            hikes = result.value,
                            isLoading = false,
                            isRefreshing = false,
                            isOffline = result.fromCache,
                        )
                    }
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(
                            isLoading = false,
                            isRefreshing = false,
                            error = error.userMessage(),
                        )
                    }
                }
        }
    }

    fun loadHikeLocations(force: Boolean = false) {
        val stateCode = _state.value.locationLibraryStateCode ?: return
        if (
            _state.value.isHikeLocationsLoading ||
            !force && _state.value.hikeLocations.any { it.stateCode == stateCode }
        ) return
        _state.update { it.copy(isHikeLocationsLoading = true) }
        viewModelScope.launch {
            runCatching { repository.loadHikeLocations(stateCode) }
                .onSuccess { result ->
                    _state.update {
                        it.copy(
                            hikeLocations = result.value,
                            isHikeLocationsLoading = false,
                            isOffline = result.fromCache,
                        )
                    }
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(
                            isHikeLocationsLoading = false,
                            error = error.userMessage(),
                        )
                    }
                }
        }
    }

    fun selectLocationState(stateCode: String) {
        runCatching { repository.selectLocationState(stateCode) }
            .onFailure { error ->
                _state.update { it.copy(error = error.userMessage()) }
                return
            }
        _state.update {
            it.copy(
                locationLibraryStateCode = repository.selectedLocationStateCode,
                hikeLocations = emptyList(),
                error = null,
            )
        }
        loadHikeLocations(force = true)
    }

    fun addHikeLocation(
        name: String,
        latitude: Double?,
        longitude: Double?,
        onSaved: () -> Unit = {},
    ) {
        viewModelScope.launch {
            _state.update { it.copy(isHikeLocationsLoading = true, error = null) }
            runCatching { repository.createHikeLocation(name, latitude, longitude) }
                .onSuccess { saved ->
                    _state.update {
                        it.copy(
                            hikeLocations = (it.hikeLocations.filterNot { place -> place.id == saved.id } + saved)
                                .sortedBy { place -> place.name.lowercase(Locale.US) },
                            isHikeLocationsLoading = false,
                            notice = "Added ${saved.name} to your places.",
                        )
                    }
                    onSaved()
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(isHikeLocationsLoading = false, error = error.userMessage())
                    }
                }
        }
    }

    fun createFieldChecklist(title: String, kind: FieldChecklistKind): FieldChecklist? {
        val normalizedTitle = title.trim()
        if (normalizedTitle.isBlank()) return null
        val checklist = FieldChecklist(
            id = UUID.randomUUID().toString(),
            title = normalizedTitle,
            kind = kind,
        )
        persistFieldChecklists(_state.value.fieldChecklists.let { listOf(checklist) + it })
        return checklist
    }

    fun updateFieldChecklist(checklist: FieldChecklist) {
        val current = _state.value.fieldChecklists.firstOrNull { it.id == checklist.id } ?: return
        if (current.kind != checklist.kind) return
        val normalized = checklist.copy(
            title = checklist.title.trim().ifBlank { current.title },
            entries = checklist.entries.distinctBy { entry ->
                when (checklist.kind) {
                    FieldChecklistKind.Places -> entry.referenceId
                    FieldChecklistKind.Species -> entry.taxonId?.let { "taxon:$it" } ?: "key:${entry.referenceId}"
                }
            },
        )
        persistFieldChecklists(
            _state.value.fieldChecklists.map { if (it.id == checklist.id) normalized else it },
        )
    }

    fun deleteFieldChecklist(checklistId: String) {
        persistFieldChecklists(_state.value.fieldChecklists.filterNot { it.id == checklistId })
    }

    fun adoptUnassignedFieldChecklists() {
        if (repository.authAccount == null) return
        if (_state.value.unassignedChecklistNeedsReview) {
            _state.update { it.copy(notice = "Some older checklist data needs review before it can be attached to this account. The original copy is preserved on this phone.") }
            return
        }
        if (repository.hasPendingUnassignedFieldChecklistAdoption()) {
            syncFieldChecklists()
            return
        }
        val source = repository.loadUnassignedFieldChecklists()
        if (source.isEmpty()) return
        val usedIDs = _state.value.fieldChecklists.mapTo(mutableSetOf()) { it.id }
        val copies = source.map { checklist ->
            val id = if (checklist.id in usedIDs) UUID.randomUUID().toString() else checklist.id
            usedIDs += id
            checklist.copy(
                id = id,
                entries = checklist.entries.map { entry -> entry.copy(id = UUID.randomUUID().toString()) },
            )
        }
        val prepared = runCatching { repository.beginUnassignedFieldChecklistAdoption(copies) }
        if (prepared.isFailure) {
            _state.update { it.copy(error = prepared.exceptionOrNull()?.userMessage()) }
            return
        }
        persistFieldChecklists(_state.value.fieldChecklists + copies)
    }

    suspend fun searchFieldChecklistSpecies(query: String): List<FieldChecklistSpeciesResult> =
        repository.searchFieldChecklistSpecies(query)

    fun startInatUpdateCheck() {
        if (_state.value.isInatUpdateLoading) return
        _state.update { it.copy(isInatUpdateLoading = true, error = null, notice = null) }
        viewModelScope.launch {
            try {
                val started = repository.startInatUpdateCheck()
                _state.update {
                    it.copy(
                        inatUpdateJob = started,
                        pendingInatUpdateDecisionCount = repository.pendingInatUpdateDecisionCount(),
                        notice = started.error,
                    )
                }
                val job = advanceInatUpdateCheck(started, repository::continueInatUpdateCheck) { progress ->
                    _state.update { it.copy(inatUpdateJob = progress, notice = progress.error) }
                }
                _state.update {
                    it.copy(
                        inatUpdateJob = job,
                        isInatUpdateLoading = false,
                        pendingInatUpdateDecisionCount = repository.pendingInatUpdateDecisionCount(),
                        notice = job.error,
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _state.update {
                    it.copy(
                        inatUpdateJob = repository.cachedInatUpdateJob(),
                        isInatUpdateLoading = false,
                        error = error.userMessage(),
                    )
                }
            }
        }
    }

    fun continueInatUpdateCheck() {
        val jobId = _state.value.inatUpdateJob?.id ?: return
        if (_state.value.isInatUpdateLoading) return
        _state.update { it.copy(isInatUpdateLoading = true, error = null) }
        viewModelScope.launch {
            try {
                val continued = repository.continueInatUpdateCheck(jobId)
                val job = advanceInatUpdateCheck(continued, repository::continueInatUpdateCheck) { progress ->
                    _state.update { it.copy(inatUpdateJob = progress, notice = progress.error) }
                }
                _state.update { it.copy(inatUpdateJob = job, isInatUpdateLoading = false, notice = job.error) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _state.update { it.copy(inatUpdateJob = repository.cachedInatUpdateJob(), isInatUpdateLoading = false, error = error.userMessage()) }
            }
        }
    }

    fun decideInatUpdate(item: InatUpdateItem, decision: String) {
        val job = _state.value.inatUpdateJob ?: return
        viewModelScope.launch {
            performInatDecisions(listOf(item), decision, job.id)
        }
    }

    fun loadSecondLook() {
        viewModelScope.launch {
            _state.update {
                it.copy(
                    secondLookSnapshot = repository.cachedSecondLook() ?: it.secondLookSnapshot,
                    pendingSecondLookOperationCount = repository.pendingSecondLookOperationCount(),
                    isSecondLookLoading = true,
                )
            }
            runCatching { repository.loadSecondLook() }
                .onSuccess { snapshot ->
                    _state.update {
                        it.copy(
                            secondLookSnapshot = snapshot,
                            pendingSecondLookOperationCount = repository.pendingSecondLookOperationCount(),
                            isSecondLookLoading = false,
                        )
                    }
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(
                            pendingSecondLookOperationCount = repository.pendingSecondLookOperationCount(),
                            isSecondLookLoading = false,
                            error = error.userMessage(),
                        )
                    }
                }
        }
    }

    fun decideSecondLook(candidate: SecondLookCandidate, decision: String, question: String = "") {
        viewModelScope.launch {
            runCatching { repository.decideSecondLook(candidate, decision, question) }
                .onSuccess {
                    _state.update {
                        it.copy(
                            secondLookSnapshot = repository.cachedSecondLook() ?: it.secondLookSnapshot,
                            pendingSecondLookOperationCount = repository.pendingSecondLookOperationCount(),
                        )
                    }
                    repository.cachedSecondLook()?.let { snapshot -> _state.update { it.copy(secondLookSnapshot = snapshot) } }
                }
                .onFailure { error -> _state.update { it.copy(error = error.userMessage()) } }
        }
    }

    fun createResearchQuestion(item: ReviewItem, question: String, withdrawConfirmation: Boolean = false) {
        viewModelScope.launch {
            runCatching {
                repository.createResearchQuestion(
                    question = question,
                    photoId = item.photo.id,
                    observationId = item.observationId,
                    hikeId = item.hikeId ?: item.photo.hikeId,
                    withdrawConfirmation = withdrawConfirmation,
                )
            }.onSuccess {
                _state.update { it.copy(pendingSecondLookOperationCount = repository.pendingSecondLookOperationCount()) }
                loadSecondLook()
            }.onFailure { error -> _state.update { it.copy(error = error.userMessage()) } }
        }
    }

    fun createResearchQuestion(photoId: String, question: String) {
        viewModelScope.launch {
            runCatching {
                repository.createResearchQuestion(
                    question = question,
                    photoId = photoId,
                    observationId = null,
                    hikeId = null,
                    withdrawConfirmation = false,
                )
            }.onSuccess {
                _state.update { it.copy(pendingSecondLookOperationCount = repository.pendingSecondLookOperationCount()) }
                loadSecondLook()
            }.onFailure { error -> _state.update { it.copy(error = error.userMessage()) } }
        }
    }

    fun updateResearchQuestion(question: ResearchQuestion, action: String, photoId: String? = null) {
        viewModelScope.launch {
            runCatching { repository.updateResearchQuestion(question.id, action, photoId) }
                .onSuccess {
                    _state.update { it.copy(pendingSecondLookOperationCount = repository.pendingSecondLookOperationCount()) }
                    loadSecondLook()
                }
                .onFailure { error -> _state.update { it.copy(error = error.userMessage()) } }
        }
    }

    fun updateResearchQuestion(questionId: String, action: String, snoozedUntil: String? = null) {
        viewModelScope.launch {
            runCatching { repository.updateResearchQuestion(questionId, action, snoozedUntil = snoozedUntil) }
                .onSuccess {
                    _state.update { current ->
                        val briefing = current.fieldBriefing
                        current.copy(
                            pendingSecondLookOperationCount = repository.pendingSecondLookOperationCount(),
                            fieldBriefing = if (action == "reopen") briefing else briefing?.copy(
                                researchQuestions = briefing.researchQuestions.filterNot { it.id == questionId },
                            ),
                        )
                    }
                    loadSecondLook()
                }
                .onFailure { error -> _state.update { it.copy(error = error.userMessage()) } }
        }
    }

    fun loadBlindSpots() {
        viewModelScope.launch {
            _state.update {
                it.copy(
                    blindSpotsSnapshot = repository.cachedBlindSpots() ?: it.blindSpotsSnapshot,
                    pendingSecondLookOperationCount = repository.pendingSecondLookOperationCount(),
                    isBlindSpotsLoading = true,
                )
            }
            runCatching { repository.loadBlindSpots() }
                .onSuccess { snapshot ->
                    _state.update {
                        it.copy(
                            blindSpotsSnapshot = snapshot,
                            pendingSecondLookOperationCount = repository.pendingSecondLookOperationCount(),
                            isBlindSpotsLoading = false,
                        )
                    }
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(isBlindSpotsLoading = false, error = error.userMessage())
                    }
                }
        }
    }

    fun updateBlindSpotAction(suggestion: BlindSpotSuggestion, action: String, snoozedUntil: String? = null) {
        viewModelScope.launch {
            runCatching { repository.updateBlindSpotAction(suggestion.subjectKey, action, snoozedUntil) }
                .onSuccess {
                    _state.update { it.copy(pendingSecondLookOperationCount = repository.pendingSecondLookOperationCount()) }
                    loadBlindSpots()
                }
                .onFailure { error -> _state.update { it.copy(error = error.userMessage()) } }
        }
    }

    fun updatePhotoViewReview(photoId: String, checked: Boolean, viewTags: List<String>) {
        viewModelScope.launch {
            runCatching { repository.updatePhotoViewReview(photoId, checked, viewTags) }
                .onSuccess {
                    _state.update { it.copy(pendingSecondLookOperationCount = repository.pendingSecondLookOperationCount()) }
                    loadBlindSpots()
                }
                .onFailure { error -> _state.update { it.copy(error = error.userMessage()) } }
        }
    }

    fun decideInatUpdateBatch(items: List<InatUpdateItem>) {
        val job = _state.value.inatUpdateJob ?: return
        if (items.isEmpty()) return
        viewModelScope.launch {
            performInatDecisions(items, "accept", job.id)
        }
    }

    private suspend fun performInatDecisions(items: List<InatUpdateItem>, decision: String, jobId: String) {
        inatDecisionMutex.withLock {
            val owner = identificationRevealOwner(repository)
            if (owner != inatGuideOwner) {
                inatGuideOwner = owner
                inatGuideSnapshot = null
                acceptedInatTaxa.clear()
            }
            // Read the guide before accepting, since the server may immediately replace the ID.
            if (decision == "accept" && owner != null) {
                val fresh = withTimeoutOrNull(5_000L) {
                    try {
                        repository.loadSpecies(forceRefresh = true).value
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        null
                    }
                }
                inatGuideSnapshot = fresh ?: inatGuideSnapshot
                    ?: _state.value.species.takeIf { it.isNotEmpty() }
            }
            for (item in items) {
                if (owner != identificationRevealOwner(repository)) return@withLock
                try {
                    val updated = repository.decideInatUpdate(item, decision, jobId)
                    if (owner != identificationRevealOwner(repository)) return@withLock
                    _state.update {
                        it.copy(
                            inatUpdateJob = updated ?: repository.cachedInatUpdateJob(),
                            pendingInatUpdateDecisionCount = repository.pendingInatUpdateDecisionCount(),
                            species = if (decision == "accept") emptyList() else it.species,
                            sightings = if (decision == "accept") emptyList() else it.sightings,
                            badgesHydrated = if (decision == "accept") false else it.badgesHydrated,
                            notice = if (repository.pendingInatUpdateDecisionCount() > 0) {
                                "Decision saved on this phone. It will sync when connected."
                            } else null,
                        )
                    }
                    if (decision == "accept" && owner != null) {
                        val celebration = inatGuideSnapshot?.let {
                            buildInatUpdateDiscoveryCelebration(item, it, acceptedInatTaxa)
                        }
                        if (celebration != null) {
                            item.inat?.let(acceptedInatTaxa::add)
                            identificationRevealMutex.withLock {
                                pendingConfirmedCelebrations.add(owner to celebration)
                                showNextConfirmedCelebrationLocked(owner)
                            }
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    _state.update { it.copy(error = error.userMessage()) }
                    break
                }
            }
        }
    }

    private fun showNextConfirmedCelebrationLocked(owner: String) {
        pendingConfirmedCelebrations.removeAll { it.first != owner }
        if (_state.value.celebration != null || pendingConfirmedCelebrations.isEmpty()) return
        val celebration = pendingConfirmedCelebrations.removeAt(0).second
        _state.update { it.copy(celebration = celebration) }
    }

    private fun persistFieldChecklists(checklists: List<FieldChecklist>) {
        val saved = runCatching { repository.saveFieldChecklists(checklists) }
            .getOrElse { failure ->
                _state.update { it.copy(error = failure.userMessage()) }
                return
            }
        _state.update { it.copy(fieldChecklists = saved) }
        if (repository.authAccount != null) repository.scheduleSync()
        syncFieldChecklists()
    }

    private fun syncFieldChecklists() {
        if (repository.authAccount == null) return
        viewModelScope.launch {
            fieldChecklistSyncMutex.withLock {
                if (repository.authAccount == null) return@withLock
                val result = runCatching { repository.syncFieldChecklists() }
                result.onSuccess { synced ->
                    _state.update {
                        it.copy(
                            fieldChecklists = synced.checklists,
                            unassignedFieldChecklists = repository.loadUnassignedFieldChecklists(),
                            unassignedChecklistNeedsReview = repository.unassignedFieldChecklistsNeedReview(),
                            notice = synced.notice ?: it.notice?.takeUnless { notice -> notice.contains("checklist", ignoreCase = true) },
                        )
                    }
                }.onFailure { failure ->
                    _state.update {
                        it.copy(notice = failure.userMessage().ifBlank {
                            "Checklist changes are saved on this phone and will retry when connected."
                        })
                    }
                }
            }
        }
    }

    private suspend fun refreshJournalAfterSync(hikeId: String) {
        runCatching { repository.loadHike(hikeId) }
            .onSuccess { result ->
                _state.update { state ->
                    if (state.journal?.id == hikeId) {
                        state.copy(
                            journal = result.value,
                            isOffline = result.fromCache,
                            resolvingSpeciesInfoPhotoId = state.resolvingSpeciesInfoPhotoId?.takeUnless { photoId ->
                                result.value.photos.any { photo ->
                                    photo.id == photoId && photo.species.any { it.isPrimary }
                                }
                            },
                        )
                    } else {
                        state
                    }
                }
            }
    }

    fun openHike(hikeId: String, forceRefresh: Boolean = false) {
        val current = _state.value
        if (current.openingHikeId == hikeId) return
        val summary = current.hikes.firstOrNull { it.id == hikeId }
        _state.update {
            it.copy(
                journal = summary ?: it.journal,
                openingHikeId = hikeId,
                error = null,
            )
        }
        viewModelScope.launch {
            val cached = repository.loadCachedHike(
                hikeId = hikeId,
                expectedPhotoCount = summary?.photoCount,
            )
            if (cached != null) {
                _state.update {
                    if (it.openingHikeId == hikeId || it.journal?.id == hikeId) {
                        it.copy(journal = cached, openingHikeId = null)
                    } else {
                        it
                    }
                }
            }
            if (cached != null && !forceRefresh && repository.wasHikeLoadedRecently(hikeId)) {
                _state.update {
                    if (it.openingHikeId == hikeId) {
                        it.copy(
                            openingHikeId = null,
                            isOffline = !it.syncStatus.connected,
                        )
                    } else {
                        it
                    }
                }
                return@launch
            }
            runCatching {
                repository.loadHike(hikeId, expectedPhotoCount = summary?.photoCount) { progress ->
                    _state.update {
                        if (it.openingHikeId == hikeId || it.journal?.id == hikeId) {
                            it.copy(journal = mergeHikeLoadProgress(it.journal, progress))
                        } else {
                            it
                        }
                    }
                }
            }
                .onSuccess { result ->
                    _state.update {
                        if (it.openingHikeId == hikeId || it.journal?.id == hikeId) {
                            it.copy(
                                journal = result.value,
                                openingHikeId = null,
                                isOffline = result.fromCache,
                            )
                        } else {
                            it
                        }
                    }
                    if (!result.fromCache && result.value.weather == null && result.value.routeSegments.isNotEmpty()) {
                        enrichHikeWeather(hikeId)
                    }
                }
                .onFailure { error ->
                    _state.update {
                        if (it.openingHikeId == hikeId) {
                            it.copy(
                                journal = null,
                                openingHikeId = null,
                                error = error.userMessage(),
                            )
                        } else {
                            it
                        }
                    }
                }
        }
    }

    suspend fun loadHikeForShare(hike: Hike): Hike {
        repository.loadCachedHike(hike.id, expectedPhotoCount = hike.photoCount)?.let { return it }
        return repository.loadHike(hike.id, expectedPhotoCount = hike.photoCount).value
    }

    fun closeJournal() {
        _state.update { it.copy(journal = null, openingHikeId = null, error = null) }
        refreshLibrary()
    }

    fun enrichHikeWeather(hikeId: String, force: Boolean = false) {
        if (_state.value.weatherUpdateId == hikeId) return
        if (_state.value.isOffline) {
            _state.update { it.copy(notice = "Weather enrichment needs a connection.") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(weatherUpdateId = hikeId, notice = null) }
            runCatching { repository.enrichHikeWeather(hikeId, force) }
                .onSuccess { weather ->
                    _state.update { current ->
                        current.copy(
                            journal = current.journal?.let { hike ->
                                if (hike.id == hikeId) hike.copy(weather = weather) else hike
                            },
                            weatherUpdateId = null,
                            notice = "Historical conditions added from Open-Meteo.",
                        )
                    }
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(weatherUpdateId = null, notice = error.userMessage())
                    }
                }
        }
    }

    fun loadSpecies(force: Boolean = false) {
        val current = _state.value
        if (current.isSpeciesLoading || current.isSpeciesRefreshing) return
        if (current.species.isNotEmpty() && !force) return
        _state.update {
            it.copy(
                isSpeciesLoading = it.species.isEmpty(),
                isSpeciesRefreshing = it.species.isNotEmpty(),
                error = null,
            )
        }
        viewModelScope.launch {
            val cacheStarted = PerformanceTrace.start()
            if (_state.value.species.isEmpty()) {
                runCatching { repository.loadCachedSpecies() }
                    .getOrNull()
                    ?.let { cached ->
                        _state.update {
                            it.copy(
                                species = cached.value,
                                isSpeciesLoading = false,
                                isSpeciesRefreshing = true,
                            )
                        }
                        PerformanceTrace.recordSince("species_cache_published", cacheStarted)
                    }
            }
            runCatching { repository.loadSpecies(forceRefresh = force) }
                .onSuccess { result ->
                    _state.update {
                        it.copy(
                            species = result.value,
                            isSpeciesLoading = false,
                            isSpeciesRefreshing = false,
                            isOffline = result.fromCache || !it.syncStatus.connected,
                        )
                    }
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(
                            isSpeciesLoading = false,
                            isSpeciesRefreshing = false,
                            error = error.userMessage(),
                        )
                    }
                }
        }
    }

    fun loadBadgeProgress(force: Boolean = false) {
        if (_state.value.badgesHydrated && !force) return
        viewModelScope.launch {
            _state.update { it.copy(isBadgeLoading = true, badgeNotice = null) }
            runCatching {
                Triple(repository.loadSpecies(), repository.loadSpeciesQuests(), repository.loadTrailMedalHistory())
            }.onSuccess { (species, quests, medalHistory) ->
                _state.update {
                    it.copy(
                        species = species.value,
                        speciesQuests = quests.value,
                        isBadgeLoading = false,
                        badgesHydrated = true,
                        trailMedalHistory = medalHistory ?: it.trailMedalHistory,
                        badgeNotice = null,
                        isOffline = species.fromCache || quests.fromCache,
                    )
                }
            }.onFailure { error ->
                _state.update {
                    it.copy(
                        isBadgeLoading = false,
                        badgeNotice = "Showing saved medal progress. Refresh when connected.",
                    )
                }
            }
        }
    }

    private var yearbookLoad: Job? = null

    fun loadYearbook(periodType: String, periodStart: String) {
        yearbookLoad?.cancel()
        val owner = _state.value.authAccount?.subject
        _state.update { state ->
            val same = state.yearbook?.takeIf { it.periodType == periodType && it.periodStart == periodStart }
            state.copy(yearbook = same, isYearbookLoading = true)
        }
        yearbookLoad = viewModelScope.launch {
            val cached = repository.cachedYearbook(periodType, periodStart)
            if (_state.value.authAccount?.subject != owner) return@launch
            if (cached != null) _state.update { it.copy(yearbook = cached) }
            val fresh = runCatching { repository.loadYearbook(periodType, periodStart) }.getOrNull()
            ensureActive()
            if (_state.value.authAccount?.subject == owner) {
                _state.update { it.copy(yearbook = fresh ?: it.yearbook, isYearbookLoading = false) }
            }
        }
    }

    fun saveYearbookEdits(
        snapshot: YearbookSnapshot,
        coverPhotoId: String?,
        hiddenPhotoIds: List<String>,
        note: String,
    ) {
        yearbookLoad?.cancel()
        val edits = YearbookEdits(coverPhotoId, hiddenPhotoIds.distinct(), note.take(500))
        _state.update { it.copy(yearbook = edits.applyTo(snapshot), isYearbookLoading = false) }
        viewModelScope.launch { repository.saveYearbookEdits(snapshot, edits) }
    }

    fun loadSpeciesDiscovery(force: Boolean = false) {
        val current = _state.value
        if (isSpeciesDiscoveryIndexLoading) return
        if (current.discoveryAreas.isNotEmpty() && current.speciesQuests.isNotEmpty() && !force) return
        isSpeciesDiscoveryIndexLoading = true
        _state.update { it.copy(isDiscoveryLoading = true, discoveryNotice = null) }
        viewModelScope.launch {
            try {
                runCatching {
                    coroutineScope {
                        val areas = async { repository.loadDiscoveryAreas() }
                        val quests = async { repository.loadSpeciesQuests() }
                        areas.await() to quests.await()
                    }
                }.onSuccess { (areas, quests) ->
                    _state.update {
                        it.copy(
                            discoveryAreas = areas.value,
                            speciesQuests = quests.value,
                            isDiscoveryLoading = false,
                            badgesHydrated = true,
                            isOffline = areas.fromCache || quests.fromCache,
                        )
                    }
                }.onFailure { error ->
                    _state.update {
                        it.copy(
                            isDiscoveryLoading = false,
                            discoveryNotice = error.userMessage(),
                        )
                    }
                }
            } finally {
                isSpeciesDiscoveryIndexLoading = false
            }
        }
    }

    fun loadNearbySpecies(
        areaId: String?,
        targetDate: String,
        radiusKm: Int,
        iconicTaxa: List<String>,
        latitude: Double? = null,
        longitude: Double? = null,
        limit: Int = 50,
    ) {
        viewModelScope.launch {
            _state.update { it.copy(isDiscoveryLoading = true, discoveryNotice = null) }
            runCatching {
                repository.loadNearbySpecies(
                    areaId = areaId,
                    targetDate = targetDate,
                    radiusKm = radiusKm,
                    iconicTaxa = iconicTaxa,
                    latitude = latitude,
                    longitude = longitude,
                    limit = limit,
                )
            }.onSuccess { result ->
                _state.update {
                    it.copy(
                        nearbySpecies = result.value,
                        isDiscoveryLoading = false,
                        isOffline = result.fromCache,
                    )
                }
            }.onFailure { error ->
                _state.update {
                    it.copy(
                        isDiscoveryLoading = false,
                        discoveryNotice = error.userMessage(),
                    )
                }
            }
        }
    }

    fun saveNearbyQuest(
        title: String,
        linkedHikeId: String?,
        focusTaxonIds: List<Long>,
        onSaved: (FieldQuest) -> Unit = {},
    ) {
        val nearby = _state.value.nearbySpecies ?: return
        if (nearby.areaId.isBlank()) {
            _state.update { it.copy(discoveryNotice = "Choose a saved trail before saving a Field Quest.") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(isSavingQuest = true, discoveryNotice = null) }
            runCatching {
                repository.createSpeciesQuest(
                    areaId = nearby.areaId,
                    targetDate = nearby.targetDate,
                    radiusKm = nearby.radiusKm,
                    iconicTaxon = nearby.iconicTaxon,
                    title = title,
                    linkedHikeId = linkedHikeId,
                    focusTaxonIds = focusTaxonIds,
                    resultLimit = nearby.resultLimit,
                )
            }.onSuccess { quest ->
                _state.update {
                    it.copy(
                        speciesQuests = listOf(quest) + it.speciesQuests.filterNot { saved -> saved.id == quest.id },
                        isSavingQuest = false,
                        discoveryNotice = "Field Quest saved for offline use.",
                    )
                }
                onSaved(quest)
            }.onFailure { error ->
                _state.update {
                    it.copy(isSavingQuest = false, discoveryNotice = error.userMessage())
                }
            }
        }
    }

    fun renameQuest(quest: FieldQuest, title: String) {
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty() || cleanTitle == quest.title) return
        if (_state.value.isOffline) {
            _state.update { it.copy(discoveryNotice = "Renaming a quest needs a connection.") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(isSavingQuest = true, discoveryNotice = null) }
            runCatching {
                repository.updateSpeciesQuest(questId = quest.id, title = cleanTitle)
            }.onSuccess { updated ->
                _state.update {
                    it.copy(
                        speciesQuests = it.speciesQuests.map { existing ->
                            if (existing.id == updated.id) updated else existing
                        },
                        isSavingQuest = false,
                        discoveryNotice = "Quest renamed.",
                    )
                }
            }.onFailure { error ->
                _state.update { it.copy(isSavingQuest = false, discoveryNotice = error.userMessage()) }
            }
        }
    }

    fun openQuestSightingsMap(quest: FieldQuest, taxon: DiscoveryTaxon) {
        viewModelScope.launch {
            _state.update {
                it.copy(
                    questMapQuest = quest,
                    questMapNearby = null,
                    questMapTaxon = taxon,
                    questSightingsMap = null,
                    isQuestMapLoading = true,
                    questMapNotice = null,
                )
            }
            runCatching { repository.loadQuestSightings(quest.id, taxon.taxonId) }
                .onSuccess { result ->
                    _state.update {
                        it.copy(
                            questSightingsMap = result.value,
                            isQuestMapLoading = false,
                            questMapNotice = if (result.fromCache) {
                                "Showing the last saved sighting map. Refresh when connected."
                            } else {
                                null
                            },
                            isOffline = result.fromCache,
                        )
                    }
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(
                            isQuestMapLoading = false,
                            questMapNotice = error.userMessage(),
                        )
                    }
                }
        }
    }

    fun openNearbySightingsMap(nearby: NearbySpecies, taxon: DiscoveryTaxon) {
        val mapContext = nearby.asMapContext()
        viewModelScope.launch {
            _state.update {
                it.copy(
                    questMapQuest = mapContext,
                    questMapNearby = nearby,
                    questMapTaxon = taxon,
                    questSightingsMap = null,
                    isQuestMapLoading = true,
                    questMapNotice = null,
                )
            }
            runCatching { repository.loadNearbySightings(nearby, taxon.taxonId) }
                .onSuccess { result ->
                    _state.update {
                        it.copy(
                            questSightingsMap = result.value,
                            isQuestMapLoading = false,
                            questMapNotice = if (result.fromCache) {
                                "Showing the last saved sighting map. Refresh when connected."
                            } else {
                                null
                            },
                            isOffline = result.fromCache,
                        )
                    }
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(
                            isQuestMapLoading = false,
                            questMapNotice = error.userMessage(),
                        )
                    }
                }
        }
    }

    fun refreshQuestSightingsMap() {
        val quest = _state.value.questMapQuest ?: return
        val taxon = _state.value.questMapTaxon ?: return
        val nearby = _state.value.questMapNearby
        if (nearby != null) {
            openNearbySightingsMap(nearby, taxon)
        } else {
            openQuestSightingsMap(quest, taxon)
        }
    }

    fun closeQuestSightingsMap() {
        _state.update {
            it.copy(
                questMapQuest = null,
                questMapNearby = null,
                questMapTaxon = null,
                questSightingsMap = null,
                isQuestMapLoading = false,
                questMapNotice = null,
            )
        }
    }

    fun saveQuestFocus(quest: FieldQuest, focusTaxonIds: List<Long>) {
        viewModelScope.launch {
            val updated = repository.queueQuestFocus(quest, focusTaxonIds)
            _state.update {
                it.copy(
                    speciesQuests = it.speciesQuests.map { existing ->
                        if (existing.id == updated.id) updated else existing
                    },
                    discoveryNotice = "Focus finds saved${if (it.isOffline) " and queued for sync" else ""}.",
                )
            }
        }
    }

    fun archiveQuest(quest: FieldQuest) {
        if (_state.value.isOffline) {
            _state.update { it.copy(discoveryNotice = "Archiving a quest needs a connection.") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(isSavingQuest = true, discoveryNotice = null) }
            runCatching {
                repository.updateSpeciesQuest(
                    questId = quest.id,
                    status = if (quest.status == "archived") "active" else "archived",
                )
            }.onSuccess { updated ->
                _state.update {
                    it.copy(
                        speciesQuests = it.speciesQuests.map { existing ->
                            if (existing.id == updated.id) updated else existing
                        },
                        isSavingQuest = false,
                    )
                }
            }.onFailure { error ->
                _state.update {
                    it.copy(isSavingQuest = false, discoveryNotice = error.userMessage())
                }
            }
        }
    }

    fun deleteQuest(quest: FieldQuest) {
        if (_state.value.isOffline) {
            _state.update { it.copy(discoveryNotice = "Deleting a quest needs a connection.") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(isSavingQuest = true, discoveryNotice = null) }
            runCatching {
                repository.deleteSpeciesQuest(quest.id)
            }.onSuccess {
                _state.update {
                    it.copy(
                        speciesQuests = it.speciesQuests.filterNot { saved -> saved.id == quest.id },
                        isSavingQuest = false,
                        discoveryNotice = "Field Quest deleted. Your observations were not changed.",
                    )
                }
            }.onFailure { error ->
                _state.update {
                    it.copy(isSavingQuest = false, discoveryNotice = error.userMessage())
                }
            }
        }
    }

    fun openSpecies(key: String) = openSpecies(key, forceRefresh = false)

    fun openSpecies(key: String, forceRefresh: Boolean) {
        speciesDetailJob?.cancel()
        _state.update { state ->
            val preview = state.speciesDetail?.takeIf { it.key == key }
                ?: state.species.firstOrNull { it.key == key }
            state.copy(
                speciesDetail = preview,
                isSpeciesDetailLoading = true,
                speciesDetailLoadFailed = false,
                error = null,
            )
        }
        speciesDetailJob = viewModelScope.launch {
            try {
                val result = repository.loadSpeciesDetail(key, forceRefresh = forceRefresh)
                ensureActive()
                _state.update {
                    it.copy(
                        speciesDetail = result.value,
                        isSpeciesDetailLoading = false,
                        isOffline = result.fromCache || !it.syncStatus.connected,
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                ensureActive()
                if (handleAuthenticationFailure(error)) return@launch
                _state.update {
                    it.copy(
                        isSpeciesDetailLoading = false,
                        speciesDetailLoadFailed = it.speciesDetail != null,
                        error = if (it.speciesDetail == null) error.userMessage() else null,
                    )
                }
            }
        }
    }

    internal suspend fun loadSpeciesForComparison(key: String, forceRefresh: Boolean): SpeciesRecord =
        repository.loadSpeciesDetail(key, forceRefresh = forceRefresh).value

    fun closeSpecies() {
        speciesDetailJob?.cancel()
        _state.update {
            it.copy(speciesDetail = null, isSpeciesDetailLoading = false, speciesDetailLoadFailed = false, error = null)
        }
    }

    fun openEncounterHike(hikeId: String) {
        closeSpecies()
        openHike(hikeId)
    }

    fun openEncounterPhoto(hikeId: String?, photoId: String, onLoaded: (Photo) -> Unit) {
        val targetHikeId = hikeId ?: "everyday"
        val summary = _state.value.hikes.firstOrNull { it.id == targetHikeId }
        viewModelScope.launch {
            _state.update { it.copy(openingHikeId = targetHikeId, error = null) }
            var openedFromCache = false
            val cached = repository.loadCachedHike(
                hikeId = targetHikeId,
                expectedPhotoCount = summary?.photoCount,
            )
            cached?.photos?.firstOrNull { it.id == photoId }?.let { photo ->
                openedFromCache = true
                _state.update {
                    it.copy(journal = cached, openingHikeId = null, isOffline = true)
                }
                onLoaded(photo)
            }
            if (openedFromCache && repository.wasHikeLoadedRecently(targetHikeId)) {
                _state.update { it.copy(openingHikeId = null, isOffline = !it.syncStatus.connected) }
                return@launch
            }
            runCatching { repository.loadHike(targetHikeId) }
                .onSuccess { result ->
                    val photo = result.value.photos.firstOrNull { it.id == photoId }
                    _state.update {
                        it.copy(
                            journal = result.value,
                            openingHikeId = null,
                            isOffline = result.fromCache,
                        )
                    }
                    if (!openedFromCache) {
                        if (photo != null) {
                            onLoaded(photo)
                        } else {
                            _state.update { it.copy(error = "That photo is no longer in this journal.") }
                        }
                    }
                }
                .onFailure { error ->
                    if (!openedFromCache) {
                        _state.update { it.copy(openingHikeId = null, error = error.userMessage()) }
                    }
                }
        }
    }

    fun loadHikeForMap(hikeId: String, onLoaded: (Hike) -> Unit) {
        viewModelScope.launch {
            runCatching { repository.loadHike(hikeId).value }
                .onSuccess(onLoaded)
                .onFailure { error ->
                    _state.update { it.copy(error = error.userMessage()) }
                }
        }
    }

    fun loadSightings(force: Boolean = false) {
        if ((mapDataValidated && !force) || _state.value.isMapLoading) return
        // Keep the map from fitting an incomplete cache snapshot while the
        // summary request is still resolving its full photo bounds.
        _state.update { it.copy(isMapLoading = true, error = null) }
        viewModelScope.launch {
            if (_state.value.sightings.isEmpty() && _state.value.mapRouteSegments.isEmpty()) {
                runCatching { repository.loadCachedMapData() }
                    .onSuccess { cached ->
                        if (cached.available) {
                            _state.update {
                                it.copy(
                                    sightings = cached.sightings,
                                    mapRouteSegments = cached.routeSegments,
                                )
                            }
                        }
                    }
            }
            runCatching {
                repository.loadMobileMapSummary() to repository.loadMapRouteSegments()
            }.onSuccess { (summary, routes) ->
                mapDataValidated = !summary.fromCache && !routes.fromCache
                _state.update {
                    it.copy(
                        mapPhotoCount = summary.value.photoCount,
                        mapBounds = summary.value.bounds,
                        mapRouteSegments = routes.value,
                        isMapLoading = lastMapViewport != null,
                        isOffline = summary.fromCache || routes.fromCache,
                    )
                }
                lastMapViewport?.let { viewport ->
                    loadMapViewport(
                        west = viewport.west,
                        south = viewport.south,
                        east = viewport.east,
                        north = viewport.north,
                        zoom = viewport.zoom,
                    )
                }
            }.onFailure { error ->
                _state.update { it.copy(isMapLoading = false, error = error.userMessage()) }
            }
        }
    }

    fun loadMapViewport(
        west: Double,
        south: Double,
        east: Double,
        north: Double,
        zoom: Double,
    ) {
        val viewport = MapViewportRequest(west, south, east, north, zoom)
        lastMapViewport = viewport
        val requestGeneration = ++mapViewportRequestGeneration
        mapViewportJob?.cancel()
        mapViewportJob = viewModelScope.launch {
            delay(180)
            runCatching {
                repository.loadMobileMapViewport(west, south, east, north, zoom)
            }.onSuccess { pins ->
                if (requestGeneration != mapViewportRequestGeneration) return@onSuccess
                _state.update {
                    it.copy(
                        sightings = pins,
                        isMapLoading = false,
                        isOffline = false,
                        error = null,
                    )
                }
            }.onFailure { error ->
                if (requestGeneration != mapViewportRequestGeneration) return@onFailure
                _state.update { it.copy(isMapLoading = false, error = error.userMessage()) }
            }
        }
    }

    fun loadReviewQueue(force: Boolean = false) {
        reviewQueueRequested = true
        if (_state.value.reviewQueue.isNotEmpty() && !force) {
            primeReviewConfirmationGuide()
            return
        }
        val requestGeneration = reviewQueueMutationFence.beginRefresh()
        viewModelScope.launch {
            _state.update { it.copy(isReviewLoading = true, error = null) }
            runCatching { repository.loadReviewQueue() }
                .onSuccess { result ->
                    if (!reviewQueueMutationFence.canApplyRefresh(requestGeneration)) return@onSuccess
                    _state.update {
                        it.copy(
                            reviewQueue = result.value,
                            isReviewLoading = false,
                            isReviewOffline = result.fromCache,
                        )
                    }
                    if (result.value.isNotEmpty()) primeReviewConfirmationGuide()
                }
                .onFailure { error ->
                    if (!reviewQueueMutationFence.canApplyRefresh(requestGeneration)) return@onFailure
                    if (!handleAuthenticationFailure(error)) {
                        _state.update {
                            it.copy(
                                isReviewLoading = false,
                                isReviewOffline = true,
                                error = error.userMessage(),
                            )
                        }
                    } else {
                        _state.update { it.copy(isReviewLoading = false) }
                    }
                }
        }
    }

    // The Field Guide is optional presentation data, never a prerequisite to
    // accepting an ID. OkHttp's blocking request can outlive a coroutine timeout.
    // Preload once independently of the decision path.
    private fun primeReviewConfirmationGuide() {
        val owner = identificationRevealOwner(repository)
        val ownerChanged = reviewConfirmationOwner != owner
        if (ownerChanged) {
            reviewConfirmationGuideJob?.cancel()
            reviewConfirmationGuideJob = null
            reviewConfirmationOwner = owner
            reviewConfirmationGuide = null
            reviewConfirmationsAwaitingGuide.clear()
        }
        if (owner == null) return
        val visible = _state.value.species.takeIf { !ownerChanged && it.isNotEmpty() }
        reviewConfirmationGuide?.let { guide ->
            visible?.let(guide::updateGuide)
            return
        }
        if (reviewConfirmationGuideJob?.isActive == true) return
        reviewConfirmationGuideJob = viewModelScope.launch {
            try {
                val pendingBefore = repository.pendingReviewConfirmedTaxonIds()
                val species = visible ?: (repository.loadCachedSpecies() ?: repository.loadSpecies()).value
                val pendingAfter = repository.pendingReviewConfirmedTaxonIds()
                if (owner != reviewConfirmationOwner || owner != identificationRevealOwner(repository)) return@launch
                // The snapshot may have been read while accepts were saving. Don't
                // suppress the accepts we're tracking ourselves, but retain other
                // locally pending IDs that weren't present in the server guide.
                val awaiting = reviewConfirmationsAwaitingGuide.toList()
                val acceptedWhileLoading = awaiting.mapNotNull { it.first.taxonId }.toSet()
                val guide = ReviewConfirmationCelebrations(species, pendingBefore + (pendingAfter - acceptedWhileLoading))
                reviewConfirmationGuide = guide
                reviewConfirmationsAwaitingGuide.clear()
                awaiting.forEach { (candidate, item) ->
                    guide.onConfirmed(candidate, item)?.let { enqueueConfirmedCelebration(owner, it) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // No trustworthy baseline. Never invent discoveries and never
                // report a failed confirmation just because a celebration failed.
            }
        }
    }

    private fun enqueueConfirmedCelebration(owner: String, celebration: FieldCelebration) {
        viewModelScope.launch {
            identificationRevealMutex.withLock {
                if (owner != identificationRevealOwner(repository)) return@withLock
                pendingConfirmedCelebrations.add(owner to celebration)
                showNextConfirmedCelebrationLocked(owner)
            }
        }
    }

    fun decideReview(item: ReviewItem, action: String, candidate: ReviewCandidate?) {
        if (_state.value.reviewQueue.none { it.id == item.id }) return
        saveReviewDecision(item, action, candidate)
    }

    // A freshly recommended photo in the journal dialog need not be present in
    // the separate Species Review list. Both entry points persist the same operation.
    fun decideDirectReview(item: ReviewItem, action: String, candidate: ReviewCandidate?, onSaved: () -> Unit) {
        saveReviewDecision(item, action, candidate, onSaved)
    }

    private fun saveReviewDecision(
        item: ReviewItem,
        action: String,
        candidate: ReviewCandidate?,
        onSaved: () -> Unit = {},
    ) {
        if (_state.value.decidingReviewId != null) return
        if (!reviewQueueMutationFence.beginDecision(item.id)) return
        _state.update { it.copy(decidingReviewId = item.id, error = null) }
        viewModelScope.launch {
            try {
                // Start optional discovery preparation, but do not await it or
                // take its lock. The only awaited work is the local decision.
                if (action == "confirm" && candidate != null) {
                    runCatching { primeReviewConfirmationGuide() }
                }
                val result = runCatching { repository.decideReview(item, action, candidate) }
                if (result.isFailure) {
                    val error = result.exceptionOrNull()!!
                    if (error is CancellationException) throw error
                    if (!handleAuthenticationFailure(error)) {
                        _state.update { it.copy(decidingReviewId = null, isReviewLoading = false, error = error.userMessage()) }
                    }
                    return@launch
                }
                updatePhotoState(item.id) { photo ->
                    val queuedSyncState = if (photo.syncState == "synced") "queued" else photo.syncState
                    when (action) {
                        "confirm" -> photo.copy(
                            processingStatus = "ready",
                            syncState = queuedSyncState,
                            species = candidate?.let {
                                listOf(
                                    SpeciesLabel(
                                        commonName = it.commonName,
                                        scientificName = it.scientificName,
                                        status = "confirmed",
                                        isPrimary = true,
                                        taxonId = it.taxonId,
                                    ),
                                )
                            } ?: photo.species,
                        )
                        "reject" -> photo.copy(processingStatus = "in_review", syncState = queuedSyncState)
                        else -> photo
                    }
                }
                _state.update { state ->
                    state.copy(
                        reviewQueue = reviewQueueAfterDecision(state.reviewQueue, item.id),
                        decidingReviewId = null,
                        isReviewLoading = false,
                        resolvingSpeciesInfoPhotoId = item.id.takeIf { action == "confirm" },
                        species = emptyList(),
                        sightings = emptyList(),
                        badgesHydrated = false,
                    )
                }
                onSaved()
                // Any celebration problem must be isolated from a durable save
                // and must not leave the Confirm button disabled.
                if (action == "confirm" && candidate != null) {
                    runCatching {
                        val owner = reviewConfirmationOwner
                        if (owner != null && owner == identificationRevealOwner(repository)) {
                            val guide = reviewConfirmationGuide
                            if (guide == null) {
                                reviewConfirmationsAwaitingGuide.add(candidate to item)
                            } else {
                                guide.onConfirmed(candidate, item)?.let { enqueueConfirmedCelebration(owner, it) }
                            }
                        }
                    }
                }
            } finally {
                reviewQueueMutationFence.finishDecision(item.id)
                _state.update { state ->
                    if (state.decidingReviewId == item.id) state.copy(decidingReviewId = null) else state
                }
            }
        }
    }

    fun removeReviewItem(item: ReviewItem) {
        val hikeId = item.hikeId ?: item.photo.hikeId ?: "everyday"
        viewModelScope.launch {
            _state.update { it.copy(decidingReviewId = item.id, error = null) }
            runCatching {
                repository.setSpeciesReview(item.photo.id, hikeId, queued = false)
            }.onSuccess {
                updatePhotoState(item.id) { photo ->
                    photo.copy(
                        processingStatus = "ready",
                        syncState = if (photo.syncState == "synced") "queued" else photo.syncState,
                    )
                }
                _state.update { state ->
                    state.copy(
                        reviewQueue = state.reviewQueue.filterNot { it.id == item.id },
                        decidingReviewId = null,
                    )
                }
            }.onFailure { error ->
                _state.update { it.copy(decidingReviewId = null, error = error.userMessage()) }
            }
        }
    }

    fun requestReviewRecommendation(item: ReviewItem) {
        if (_state.value.isReviewOffline || !_state.value.syncStatus.connected) {
            _state.update { it.copy(error = "iNaturalist recommendations need a connection.") }
            return
        }
        if (!_state.value.publishQueue.connected) {
            connectInat()
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(identifyingReviewId = item.id, error = null) }
            runCatching { requestAndRecordRecommendation(item.id) }
                .onSuccess { recommended ->
                    _state.update { state ->
                        state.copy(
                            reviewQueue = state.reviewQueue.map { existing ->
                                if (existing.id == recommended.id) recommended else existing
                            },
                            identifyingReviewId = null,
                        )
                    }
                }
                .onFailure { error ->
                    if (!handleAuthenticationFailure(error)) {
                        _state.update { it.copy(identifyingReviewId = null, error = error.userMessage()) }
                    } else {
                        _state.update { it.copy(identifyingReviewId = null) }
                    }
                }
        }
    }

    fun submitReviewBatch(groups: List<List<String>>) {
        if (_state.value.isReviewOffline || !_state.value.syncStatus.connected) {
            _state.update { it.copy(error = "Batch identification needs a connection.") }
            return
        }
        if (!_state.value.publishQueue.connected) {
            connectInat()
            return
        }
        if (groups.isEmpty()) return
        val totalPhotos = groups.sumOf(List<String>::size)
        _state.update {
            it.copy(
                isBatchIdentifying = true,
                batchProgress = ReviewBatchStatus(
                    jobId = "",
                    state = "queued",
                    totalPhotos = totalPhotos,
                    processedCount = 0,
                    processedPhotoIds = emptyList(),
                    currentPhotoNumber = 0,
                    currentPhotoId = null,
                    totalGroups = groups.size,
                    currentGroup = 0,
                    groupedCount = 0,
                    individualCount = 0,
                    warnings = emptyList(),
                    error = null,
                    items = emptyList(),
                ),
                error = null,
            )
        }
        val knownAtRequest = _state.value.species
            .takeIf { it.isNotEmpty() }
            ?.identificationIdentities()
        runCatching { SpeciesReviewBatchWork.enqueue(appContext, groups, knownAtRequest) }
            .onSuccess { workId ->
                observedSpeciesBatchWorkId = workId
                handledSpeciesBatchWorkId = null
            }
            .onFailure { error ->
                _state.update {
                    it.copy(
                        isBatchIdentifying = false,
                        batchProgress = null,
                        error = error.message ?: "HikeJournal could not start the species review batch.",
                    )
                }
            }
    }

    fun clearBatchProgress() {
        _state.update { it.copy(batchProgress = null) }
    }

    fun requestPhotoRecommendation(photo: Photo, onRecommended: (ReviewItem) -> Unit) {
        if (!_state.value.syncStatus.connected || _state.value.isOffline) {
            _state.update { it.copy(error = "iNaturalist recommendations need a connection.") }
            return
        }
        if (!_state.value.publishQueue.connected) {
            connectInat()
            return
        }
        if (photo.syncState != "synced" || photo.url.startsWith("file:")) {
            _state.update { it.copy(error = "This photo is still saving. Try iNaturalist once its upload finishes.") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(identifyingReviewId = photo.id, error = null) }
            runCatching { requestAndRecordRecommendation(photo.id) }
                .onSuccess { recommended ->
                    updatePhotoState(photo.id) { recommended.photo }
                    _state.update { it.copy(identifyingReviewId = null) }
                    onRecommended(recommended)
                }
                .onFailure { error ->
                    if (!handleAuthenticationFailure(error)) {
                        _state.update { it.copy(identifyingReviewId = null, error = error.userMessage()) }
                    } else {
                        _state.update { it.copy(identifyingReviewId = null) }
                    }
                }
        }
    }

    fun connectInat() {
        requestInatConnection(showInlineError = false)
    }

    fun connectInatFromSettings() {
        requestInatConnection(showInlineError = true)
    }

    private fun requestInatConnection(showInlineError: Boolean) {
        if (_state.value.isConnectingInat) return
        viewModelScope.launch {
            _state.update {
                it.copy(
                    isConnectingInat = true,
                    inatConnectionError = null,
                    error = null,
                )
            }
            runCatching { repository.getInatAuthorizationUrl() }
                .onSuccess { url ->
                    _state.update {
                        it.copy(
                            isConnectingInat = false,
                            inatConnectionError = null,
                            inatAuthorizationUrl = url,
                        )
                    }
                }
                .onFailure { error ->
                    val message = error.userMessage()
                    val authenticationHandled = handleAuthenticationFailure(error)
                    _state.update {
                        it.copy(
                            isConnectingInat = false,
                            inatConnectionError = message,
                            error = if (authenticationHandled || showInlineError) null else message,
                        )
                    }
                }
        }
    }

    fun consumeInatAuthorizationUrl() {
        _state.update { it.copy(inatAuthorizationUrl = null) }
    }

    fun completeInatConnection(connected: Boolean) {
        if (connected) {
            _state.update {
                it.copy(
                    error = null,
                    isConnectingInat = false,
                    inatConnectionError = null,
                    publishQueue = it.publishQueue.copy(connected = true),
                )
            }
            loadReviewQueue(force = true)
            loadPublishQueue(force = true)
            if (_state.value.inatUpdateJob?.status == "reconnect_required") {
                continueInatUpdateCheck()
            }
        } else {
            val message = "iNaturalist authorization did not complete. Please try again."
            _state.update {
                it.copy(
                    isConnectingInat = false,
                    inatConnectionError = message,
                    error = message,
                )
            }
        }
    }

    fun loadPublishQueue(force: Boolean = false) {
        if (_state.value.publishQueue.items.isNotEmpty() && !force) return
        viewModelScope.launch {
            _state.update { it.copy(isPublishLoading = true, error = null) }
            runCatching { repository.loadPublishQueue() }
                .onSuccess { result ->
                    _state.update {
                        it.copy(
                            publishQueue = result.value,
                            isPublishLoading = false,
                            isPublishOffline = result.fromCache,
                        )
                    }
                }
                .onFailure { error ->
                    if (!handleAuthenticationFailure(error)) {
                        _state.update {
                            it.copy(
                                isPublishLoading = false,
                                isPublishOffline = true,
                                error = error.userMessage(),
                            )
                        }
                    } else {
                        _state.update { it.copy(isPublishLoading = false) }
                    }
                }
        }
    }

    fun publishObservation(item: PublishItem, options: PublishOptions) {
        if (_state.value.isPublishOffline || !_state.value.syncStatus.connected) {
            _state.update { it.copy(error = "Publishing needs a connection to iNaturalist.") }
            return
        }
        if (!_state.value.publishQueue.connected) {
            connectInat()
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(publishingId = item.id, publishNotice = null, error = null) }
            runCatching {
                val published = repository.publishObservation(item, options)
                published to repository.loadPublishQueue()
            }.onSuccess { (published, queueResult) ->
                _state.update {
                    it.copy(
                        publishQueue = queueResult.value,
                        publishingId = null,
                        isPublishOffline = queueResult.fromCache,
                        publishNotice = if (published.state == "needs_attention") {
                            "Observation created; its photo still needs attention on iNaturalist."
                        } else {
                            "Published ${published.commonName} to iNaturalist."
                        },
                        species = emptyList(),
                        sightings = emptyList(),
                    )
                }
            }.onFailure { error ->
                if (!handleAuthenticationFailure(error)) {
                    _state.update { it.copy(publishingId = null, error = error.userMessage()) }
                } else {
                    _state.update { it.copy(publishingId = null) }
                }
            }
        }
    }

    fun submitPublishBatch(
        groups: List<List<String>>,
        options: PublishOptions,
    ) {
        if (_state.value.isPublishOffline || !_state.value.syncStatus.connected) {
            _state.update { it.copy(error = "Publishing needs a connection to iNaturalist.") }
            return
        }
        if (!_state.value.publishQueue.connected) {
            connectInat()
            return
        }
        if (groups.isEmpty()) return
        _state.update {
            it.copy(
                isBatchPublishing = true,
                publishBatchProgress = PublishBatchWork.emptyStatus(
                    PublishBatchRequest("", groups, options),
                ),
                publishNotice = null,
                error = null,
            )
        }
        runCatching { PublishBatchWork.enqueue(appContext, groups, options) }
            .onSuccess { workId ->
                observedPublishBatchWorkId = workId
                handledPublishBatchWorkId = null
            }
            .onFailure { error ->
                _state.update {
                    it.copy(
                        isBatchPublishing = false,
                        publishBatchProgress = null,
                        error = error.message ?: "HikeJournal could not start the iNaturalist publish batch.",
                    )
                }
            }
    }

    fun clearPublishBatchProgress() {
        _state.update { it.copy(publishBatchProgress = null) }
    }

    fun clearPublishNotice() {
        _state.update { it.copy(publishNotice = null) }
    }

    fun startTracking() {
        loadHikeLocations()
        viewModelScope.launch {
            _state.update { it.copy(error = null, trackingMarks = emptyList()) }
            runCatching {
                trackingRepository.start()
            }.onSuccess {
                _state.update { state ->
                    state.copy(trackingOpenRequestToken = state.trackingOpenRequestToken + 1)
                }
            }.onFailure { error ->
                _state.update { it.copy(error = error.userMessage()) }
            }
        }
    }

    fun addFieldMark(markType: String, note: String = "") {
        val tracking = _state.value.tracking ?: return
        val point = tracking.routeSegments.lastOrNull { it.isNotEmpty() }?.lastOrNull()
        if (point == null) {
            _state.update { it.copy(error = "Wait for the first GPS fix before adding a Field Mark.") }
            return
        }
        val mark = FieldMark(
            id = UUID.randomUUID().toString(),
            hikeId = tracking.hikeId,
            recordingSessionId = tracking.sessionId,
            markedAt = Instant.now().toString(),
            latitude = point.latitude,
            longitude = point.longitude,
            accuracyMeters = tracking.lastAccuracyMeters?.toDouble(),
            markType = markType,
            note = note.trim(),
            syncState = "queued",
        )
        viewModelScope.launch {
            runCatching { repository.createFieldMark(mark) }
                .onSuccess { saved ->
                    _state.update { current ->
                        current.copy(
                            trackingMarks = (current.trackingMarks.filterNot { it.id == saved.id } + saved)
                                .sortedBy(FieldMark::markedAt),
                            notice = "${fieldMarkLabel(saved.markType)} marked at your current position.",
                            error = null,
                        )
                    }
                }
                .onFailure { error -> _state.update { it.copy(error = error.userMessage()) } }
        }
    }

    fun updateObservationNaturalHistory(
        photo: Photo,
        observationId: String,
        confidence: String,
        phenophases: List<String>,
    ) {
        viewModelScope.launch {
            runCatching {
                repository.updateObservationNaturalHistory(
                    observationId = observationId,
                    hikeId = photo.hikeId,
                    confidence = confidence,
                    phenophases = phenophases,
                )
            }.onSuccess {
                _state.update { current ->
                    val updatedJournal = current.journal?.copy(
                        photos = current.journal.photos.map { currentPhoto ->
                            if (currentPhoto.id != photo.id) currentPhoto else currentPhoto.copy(
                                syncState = if (currentPhoto.syncState == "synced") "queued" else currentPhoto.syncState,
                                species = currentPhoto.species.map { label ->
                                    if (label.observationId == observationId) {
                                        label.copy(
                                            confidence = confidence,
                                            provenance = "user",
                                            phenophases = phenophases,
                                        )
                                    } else label
                                },
                            )
                        },
                    )
                    current.copy(
                        journal = updatedJournal,
                        notice = "Natural-history details saved on this phone.",
                        error = null,
                    )
                }
            }.onFailure { error -> _state.update { it.copy(error = error.userMessage()) } }
        }
    }

    fun openPlaceProfile(locationId: String) {
        val fallbackLocation = _state.value.hikeLocations.firstOrNull { it.id == locationId }
        viewModelScope.launch {
            _state.update {
                it.copy(
                    isLongitudinalLoading = true,
                    longitudinalDestination = LongitudinalDestination.PlaceProfile,
                    placeProfile = null,
                    fieldBriefing = null,
                    riverPeriodDays = 7,
                    isRiverGaugeLoading = false,
                    error = null,
                )
            }
            runCatching {
                repository.loadPlaceProfile(
                    locationId = locationId,
                    fallbackLocation = fallbackLocation,
                    riverPeriodDays = 7,
                )
            }
                .onSuccess { result ->
                    _state.update { current ->
                        if (current.longitudinalDestination != LongitudinalDestination.PlaceProfile) current else current.copy(
                            placeProfile = result.value,
                            isLongitudinalLoading = false,
                            longitudinalDestination = null,
                            isOffline = result.fromCache,
                        )
                    }
                }
                .onFailure { error ->
                    _state.update { current ->
                        if (current.longitudinalDestination != LongitudinalDestination.PlaceProfile) current else current.copy(
                            isLongitudinalLoading = false,
                            longitudinalDestination = null,
                            error = error.userMessage(),
                        )
                    }
                }
        }
    }

    fun closePlaceProfile() {
        _state.update {
            it.copy(
                placeProfile = null,
                fieldBriefing = null,
                isRiverGaugeLoading = false,
                isLongitudinalLoading = if (it.longitudinalDestination == LongitudinalDestination.PlaceProfile) false else it.isLongitudinalLoading,
                longitudinalDestination = it.longitudinalDestination
                    .takeUnless { target -> target == LongitudinalDestination.PlaceProfile },
            )
        }
    }

    fun openBotanicalAtlas(locationId: String) {
        botanicalAtlasPlaceId = locationId
        loadBotanicalAtlas()
    }

    fun loadBotanicalAtlas(
        year: Int? = java.time.LocalDate.now().year,
        month: Int? = null,
        taxonId: Long? = null,
        phenophase: String? = null,
        ecologyStatus: String? = null,
        offset: Int = 0,
    ) {
        val locationId = botanicalAtlasPlaceId ?: _state.value.placeProfile?.locationId ?: return
        viewModelScope.launch {
            _state.update {
                it.copy(
                    isLongitudinalLoading = true,
                    longitudinalDestination = LongitudinalDestination.BotanicalAtlas,
                    botanicalAtlas = if (it.botanicalAtlas?.let { value -> value.year == year && value.month == month && value.taxonId == taxonId && value.phenophase == phenophase && value.ecologyStatus == ecologyStatus && value.offset == offset } == true) it.botanicalAtlas else null,
                    error = null,
                )
            }
            runCatching { repository.loadBotanicalAtlas(locationId, year, month, taxonId, phenophase, ecologyStatus, offset) }
                .onSuccess { result ->
                    _state.update { current ->
                        if (current.longitudinalDestination != LongitudinalDestination.BotanicalAtlas) current else current.copy(
                            botanicalAtlas = result.value,
                            isLongitudinalLoading = false,
                            longitudinalDestination = null,
                            isOffline = result.fromCache,
                        )
                    }
                }
                .onFailure { error ->
                    _state.update { current ->
                        if (current.longitudinalDestination != LongitudinalDestination.BotanicalAtlas) current else current.copy(
                            isLongitudinalLoading = false,
                            longitudinalDestination = null,
                            error = error.userMessage(),
                        )
                    }
                }
        }
    }

    fun closeBotanicalAtlas() {
        botanicalAtlasPlaceId = null
        _state.update {
            it.copy(
                botanicalAtlas = null,
                isLongitudinalLoading = if (it.longitudinalDestination == LongitudinalDestination.BotanicalAtlas) false else it.isLongitudinalLoading,
                longitudinalDestination = it.longitudinalDestination.takeUnless { target -> target == LongitudinalDestination.BotanicalAtlas },
            )
        }
    }

    fun openPersonalCoverage(hikeId: String, placeName: String) {
        personalCoverageHikeId = hikeId
        viewModelScope.launch {
            _state.update {
                it.copy(
                    personalCoverage = null,
                    coveragePlaceName = placeName,
                    isLongitudinalLoading = true,
                    longitudinalDestination = LongitudinalDestination.PersonalCoverage,
                    error = null,
                )
            }
            runCatching { repository.loadPersonalCoverage(hikeId) }
                .onSuccess { result ->
                    _state.update { current ->
                        if (current.longitudinalDestination != LongitudinalDestination.PersonalCoverage) current else current.copy(
                            personalCoverage = result.value,
                            isLongitudinalLoading = false,
                            longitudinalDestination = null,
                            isOffline = result.fromCache,
                        )
                    }
                }
                .onFailure { error ->
                    _state.update { current ->
                        if (current.longitudinalDestination != LongitudinalDestination.PersonalCoverage) current else current.copy(
                            isLongitudinalLoading = false,
                            longitudinalDestination = null,
                            error = error.userMessage(),
                        )
                    }
                }
        }
    }

    fun closePersonalCoverage() {
        personalCoverageHikeId = null
        _state.update {
            it.copy(
                personalCoverage = null,
                coveragePlaceName = "",
                isLongitudinalLoading = if (it.longitudinalDestination == LongitudinalDestination.PersonalCoverage) false else it.isLongitudinalLoading,
                longitudinalDestination = it.longitudinalDestination.takeUnless { target -> target == LongitudinalDestination.PersonalCoverage },
            )
        }
    }

    fun closeLongitudinalScreens() {
        _state.update(AppState::withoutLongitudinalScreens)
    }

    fun setPlaceRiverPeriod(periodDays: Int) {
        val normalized = if (periodDays >= 30) 30 else 7
        val profile = _state.value.placeProfile ?: return
        if (_state.value.isRiverGaugeLoading || _state.value.riverPeriodDays == normalized) return
        viewModelScope.launch {
            _state.update { it.copy(riverPeriodDays = normalized, isRiverGaugeLoading = true) }
            runCatching { repository.loadRiverGauges(profile, normalized) }
                .onSuccess { gauges ->
                    _state.update { current ->
                        if (current.placeProfile?.locationId != profile.locationId || current.riverPeriodDays != normalized) {
                            current
                        } else {
                            current.copy(
                                placeProfile = current.placeProfile.copy(riverGauges = gauges),
                                isRiverGaugeLoading = false,
                            )
                        }
                    }
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(isRiverGaugeLoading = false, error = error.userMessage())
                    }
                }
        }
    }

    fun setRiverGaugeEnabled(siteId: String, enabled: Boolean) {
        repository.setRiverGaugeEnabled(siteId, enabled)
        _state.update {
            it.copy(
                riverGaugeOptions = repository.riverGauges(),
                riverGaugeSettingsError = null,
            )
        }
    }

    fun addRiverGauge(value: String) {
        if (_state.value.isAddingRiverGauge) return
        viewModelScope.launch {
            _state.update { it.copy(isAddingRiverGauge = true, riverGaugeSettingsError = null) }
            runCatching { repository.addRiverGauge(value) }
                .onSuccess { gauge ->
                    _state.update {
                        it.copy(
                            riverGaugeOptions = repository.riverGauges(),
                            isAddingRiverGauge = false,
                            riverGaugeSettingsError = null,
                            notice = "Monitoring ${gauge.name}.",
                        )
                    }
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(
                            isAddingRiverGauge = false,
                            riverGaugeSettingsError = error.userMessage(),
                        )
                    }
                }
        }
    }

    fun findRiverGaugesNear(location: HikeLocation) {
        if (_state.value.isNearbyRiverGaugeLoading) return
        viewModelScope.launch {
            _state.update {
                it.copy(
                    nearbyRiverGauges = emptyList(),
                    nearbyRiverGaugeLocationName = location.name,
                    isNearbyRiverGaugeLoading = true,
                    nearbyRiverGaugeError = null,
                )
            }
            runCatching { repository.findNearbyRiverGauges(location) }
                .onSuccess { gauges ->
                    _state.update {
                        it.copy(
                            nearbyRiverGauges = gauges,
                            isNearbyRiverGaugeLoading = false,
                            nearbyRiverGaugeError = null,
                        )
                    }
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(
                            nearbyRiverGauges = emptyList(),
                            isNearbyRiverGaugeLoading = false,
                            nearbyRiverGaugeError = error.userMessage(),
                        )
                    }
                }
        }
    }

    fun addDiscoveredRiverGauge(gauge: RiverGauge) {
        val monitored = repository.addDiscoveredRiverGauge(gauge)
        _state.update {
            it.copy(
                riverGaugeOptions = repository.riverGauges(),
                riverGaugeSettingsError = null,
                notice = "Monitoring ${monitored.name}.",
            )
        }
    }

    fun clearNearbyRiverGaugeSearch() {
        _state.update {
            it.copy(
                nearbyRiverGauges = emptyList(),
                nearbyRiverGaugeLocationName = null,
                isNearbyRiverGaugeLoading = false,
                nearbyRiverGaugeError = null,
            )
        }
    }

    fun removeRiverGauge(siteId: String) {
        repository.removeRiverGauge(siteId)
        _state.update {
            it.copy(
                riverGaugeOptions = repository.riverGauges(),
                riverGaugeSettingsError = null,
            )
        }
    }

    fun clearRiverGaugeSettingsError() {
        _state.update { it.copy(riverGaugeSettingsError = null) }
    }

    fun openFieldBriefing(locationId: String) {
        fieldBriefingLocationId = locationId
        viewModelScope.launch {
            _state.update {
                it.copy(
                    isLongitudinalLoading = true,
                    longitudinalDestination = LongitudinalDestination.FieldBriefing,
                    fieldBriefing = null,
                    error = null,
                )
            }
            runCatching { repository.loadFieldBriefing(locationId) }
                .onSuccess { result ->
                    _state.update { current ->
                        if (current.longitudinalDestination != LongitudinalDestination.FieldBriefing) current else current.copy(
                            fieldBriefing = result.value,
                            isLongitudinalLoading = false,
                            longitudinalDestination = null,
                            isOffline = result.fromCache,
                        )
                    }
                }
                .onFailure { error ->
                    _state.update { current ->
                        if (current.longitudinalDestination != LongitudinalDestination.FieldBriefing) current else current.copy(
                            isLongitudinalLoading = false,
                            longitudinalDestination = null,
                            error = error.userMessage(),
                        )
                    }
                }
        }
    }

    fun filterFieldBriefing(iconicTaxa: List<String>) {
        val locationId = fieldBriefingLocationId ?: _state.value.fieldBriefing?.areaId ?: return
        val targetDate = _state.value.fieldBriefing?.targetDate ?: LocalDate.now().toString()
        viewModelScope.launch {
            _state.update { it.copy(isLongitudinalLoading = true, error = null) }
            runCatching { repository.loadFieldBriefing(locationId, targetDate, iconicTaxa) }
                .onSuccess { result ->
                    _state.update {
                        it.copy(
                            fieldBriefing = result.value,
                            isLongitudinalLoading = false,
                            isOffline = result.fromCache,
                        )
                    }
                }
                .onFailure { error ->
                    _state.update { it.copy(isLongitudinalLoading = false, error = error.userMessage()) }
                }
        }
    }

    fun closeFieldBriefing() {
        fieldBriefingLocationId = null
        _state.update {
            it.copy(
                fieldBriefing = null,
                isLongitudinalLoading = if (it.longitudinalDestination == LongitudinalDestination.FieldBriefing) false else it.isLongitudinalLoading,
                longitudinalDestination = it.longitudinalDestination
                    .takeUnless { target -> target == LongitudinalDestination.FieldBriefing },
            )
        }
    }

    fun openBriefingSightingsMap(item: BriefingItem) {
        val briefing = _state.value.fieldBriefing ?: return
        val taxonId = item.taxonId ?: return
        val nearby = NearbySpecies(
            areaId = briefing.areaId,
            areaName = briefing.areaName,
            latitude = briefing.latitude,
            longitude = briefing.longitude,
            radiusKm = briefing.radiusKm,
            targetDate = briefing.targetDate,
            periodLabel = briefing.periodLabel,
            iconicTaxon = null,
            resultLimit = 50,
            dataDensity = "",
            dataDensityMessage = "",
            sourceGuidance = "Reporting frequency is not a probability of encounter.",
            fromCache = false,
            progress = DiscoveryProgress(0, 0, 0),
            taxa = emptyList(),
        )
        val taxon = item.toDiscoveryTaxon().copy(taxonId = taxonId)
        openNearbySightingsMap(nearby, taxon)
    }

    fun openHikeComparison(hikeId: String, otherHikeId: String) {
        viewModelScope.launch {
            _state.update {
                it.copy(
                    isLongitudinalLoading = true,
                    longitudinalDestination = LongitudinalDestination.Comparison,
                    hikeComparison = null,
                    error = null,
                )
            }
            runCatching { repository.loadHikeComparison(hikeId, otherHikeId) }
                .onSuccess { result ->
                    _state.update { current ->
                        if (current.longitudinalDestination != LongitudinalDestination.Comparison) current else current.copy(
                            hikeComparison = result.value,
                            isLongitudinalLoading = false,
                            longitudinalDestination = null,
                            isOffline = result.fromCache,
                        )
                    }
                }
                .onFailure { error ->
                    _state.update { current ->
                        if (current.longitudinalDestination != LongitudinalDestination.Comparison) current else current.copy(
                            isLongitudinalLoading = false,
                            longitudinalDestination = null,
                            error = error.userMessage(),
                        )
                    }
                }
        }
    }

    fun closeHikeComparison() {
        _state.update {
            it.copy(
                hikeComparison = null,
                isLongitudinalLoading = if (it.longitudinalDestination == LongitudinalDestination.Comparison) false else it.isLongitudinalLoading,
                longitudinalDestination = it.longitudinalDestination
                    .takeUnless { target -> target == LongitudinalDestination.Comparison },
            )
        }
    }

    fun pauseTracking() {
        runCatching { HikeTrackingService.pause(appContext) }
            .onFailure { error -> _state.update { it.copy(error = error.userMessage()) } }
    }

    fun resumeTracking() {
        runCatching { HikeTrackingService.resume(appContext) }
            .onFailure { error -> _state.update { it.copy(error = error.userMessage()) } }
    }

    fun openTrackingFromNotification(confirmEnd: Boolean, confirmPause: Boolean) {
        _state.update { state ->
            state.copy(
                trackingOpenRequestToken = state.trackingOpenRequestToken + 1,
                trackingEndRequestToken = if (confirmEnd) {
                    state.trackingEndRequestToken + 1
                } else {
                    state.trackingEndRequestToken
                },
                trackingPauseRequestToken = if (confirmPause) {
                    state.trackingPauseRequestToken + 1
                } else {
                    state.trackingPauseRequestToken
                },
            )
        }
    }

    fun consumeTrackingOpenRequest(token: Long) {
        _state.update { state ->
            if (state.trackingOpenRequestToken == token) {
                state.copy(trackingOpenRequestToken = 0L)
            } else {
                state
            }
        }
    }

    fun consumeTrackingEndRequest(token: Long) {
        _state.update { state ->
            if (state.trackingEndRequestToken == token) {
                state.copy(trackingEndRequestToken = 0L)
            } else {
                state
            }
        }
    }

    fun consumeTrackingPauseRequest(token: Long) {
        _state.update { state ->
            if (state.trackingPauseRequestToken == token) {
                state.copy(trackingPauseRequestToken = 0L)
            } else {
                state
            }
        }
    }

    fun finishTracking(onFinished: (Hike, HikeLocationSuggestion?) -> Unit) {
        viewModelScope.launch {
            _state.update { it.copy(isFinalizingTracking = true, error = null) }
            runCatching {
                val paused = trackingRepository.current()
                    ?: error("There is no hike recording to finish.")
                check(paused.status == TrackingStatus.PAUSED) { "Pause the hike before ending it." }
                val finalizing = trackingRepository.markFinalizing()
                val tcxFile = if (finalizing.pointCount >= 2) {
                    trackingRepository.generateTcx(finalizing.sessionId)
                } else {
                    null
                }
                val allRouteSegments = finalizing.routeSegments.map { segment ->
                    segment.map { point -> RoutePoint(point.latitude, point.longitude) }
                }
                val routeSegments = allRouteSegments
                    .filter { it.size >= 2 }
                val cachedLocations = _state.value.hikeLocations
                val locations = if (cachedLocations.any { it.latitude != null && it.longitude != null }) {
                    cachedLocations
                } else {
                    val stateCode = _state.value.locationLibraryStateCode
                    val loaded = stateCode?.let {
                        runCatching { repository.loadHikeLocations(it) }.getOrNull()
                    }
                    loaded?.also { result ->
                        _state.update { it.copy(hikeLocations = result.value, isOffline = result.fromCache) }
                    }?.value.orEmpty()
                }
                val locationSuggestion = suggestHikeLocation(allRouteSegments, locations)
                val durationSeconds = ((finalizing.activeElapsedMs + 500L) / 1_000L).coerceAtLeast(0L)
                val distanceMiles = (finalizing.distanceMeters / 1_609.344).coerceAtLeast(0.0)
                val startedAt = Instant.ofEpochMilli(finalizing.startedAtEpochMs).toString()
                val route = tcxFile?.let { file ->
                    RecordedRouteUpload(
                        file = file,
                        startedAt = startedAt,
                        durationSeconds = durationSeconds,
                        distanceMiles = distanceMiles,
                        pointCount = finalizing.pointCount,
                        routeSegments = routeSegments,
                    )
                }
                val created = repository.createRecordedHike(
                    hikeId = finalizing.hikeId,
                    draft = HikeDraft(
                        title = "Untitled hike",
                        hikeDate = finalizing.hikeDate,
                        distanceMiles = distanceMiles,
                        locationName = "",
                        notes = "",
                    ),
                    route = route,
                ).copy(
                    durationSeconds = durationSeconds,
                    routeStartedAt = startedAt,
                    routeSegments = routeSegments,
                )
                trackingRepository.markFinished(tcxFile?.absolutePath)
                if (tcxFile == null) trackingRepository.clearFinished(finalizing.hikeId)
                created to locationSuggestion
            }.onSuccess { (created, locationSuggestion) ->
                _state.update { state ->
                    val updatedHikes = listOf(created) + state.hikes.filterNot { it.id == created.id }
                    val celebration = buildHikeMilestoneCelebration(
                        previousHikes = state.hikes,
                        updatedHikes = updatedHikes,
                        savedHike = created,
                    )
                    state.copy(
                        hikes = updatedHikes,
                        isFinalizingTracking = false,
                        notice = if (celebration != null) {
                            null
                        } else if (created.routeSegments.isEmpty()) {
                            "Hike saved. GPS did not collect enough points to draw a route."
                        } else {
                            "Hike saved on this phone. Give it a name and location."
                        },
                        celebration = celebration ?: state.celebration,
                    )
                }
                loadHikeLocations()
                onFinished(created, locationSuggestion)
            }.onFailure { error ->
                runCatching { trackingRepository.failFinalization(error.userMessage()) }
                _state.update {
                    it.copy(
                        isFinalizingTracking = false,
                        error = "The hike is still paused and safe on this phone. ${error.userMessage()}",
                    )
                }
            }
        }
    }

    fun discardTracking(onDiscarded: () -> Unit) {
        viewModelScope.launch {
            _state.update { it.copy(isFinalizingTracking = true, error = null) }
            val hikeId = _state.value.tracking?.hikeId
            runCatching {
                trackingRepository.discard()
                if (hikeId != null) repository.discardRecordingFieldMarks(hikeId)
            }
                .onSuccess {
                    _state.update {
                        it.copy(
                            tracking = null,
                            isFinalizingTracking = false,
                            notice = "Hike discarded.",
                        )
                    }
                    onDiscarded()
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(
                            isFinalizingTracking = false,
                            error = "The hike is still paused. ${error.userMessage()}",
                        )
                    }
                }
        }
    }

    fun saveHike(draft: HikeDraft, routeUri: Uri?, editingId: String?, onSaved: () -> Unit) {
        viewModelScope.launch {
            _state.update { it.copy(isRefreshing = true, error = null) }
            runCatching {
                if (editingId == null) {
                    repository.createHike(draft).also { created ->
                        routeUri?.let { repository.uploadRoute(created.id, it) }
                    }
                }
                else {
                    repository.updateHike(editingId, draft)
                    null
                }
            }.onSuccess { created ->
                val savedId = created?.id ?: editingId.orEmpty()
                _state.update { state ->
                    val previous = state.journal?.takeIf { it.id == savedId }
                        ?: state.hikes.firstOrNull { it.id == savedId }
                    val saved = created ?: previous?.copy(
                        title = draft.title,
                        hikeDate = draft.hikeDate,
                        distanceMiles = draft.distanceMiles,
                        locationName = draft.locationName,
                        notes = draft.notes,
                        syncState = "queued",
                    )
                    val updatedHikes = saved?.let { hike ->
                        listOf(hike) + state.hikes.filterNot { it.id == hike.id }
                    } ?: state.hikes
                    val celebration = saved?.let { hike ->
                        buildHikeMilestoneCelebration(
                            previousHikes = state.hikes,
                            updatedHikes = updatedHikes,
                            savedHike = hike,
                        )
                    }
                    state.copy(
                        hikes = updatedHikes,
                        journal = saved?.let { hike ->
                            if (state.journal?.id == hike.id) hike else state.journal
                        } ?: state.journal,
                        isRefreshing = false,
                        notice = if (celebration != null) {
                            null
                        } else {
                            saved?.let { hike ->
                                buildHikeSaveNotice(hike, updatedHikes, state.species, state.speciesQuests)
                            } ?: state.notice
                        },
                        celebration = celebration ?: state.celebration,
                    )
                }
                onSaved()
                if (editingId != null) openHike(savedId, forceRefresh = true)
            }.onFailure { error ->
                _state.update { it.copy(isRefreshing = false, error = error.userMessage()) }
            }
        }
    }

    fun setArchived(hike: Hike) {
        viewModelScope.launch {
            runCatching { repository.setArchived(hike.id, !hike.isArchived) }
                .onSuccess {
                    if (_state.value.journal?.id == hike.id) openHike(hike.id, forceRefresh = true)
                    refreshLibrary()
                }
                .onFailure { error -> _state.update { it.copy(error = error.userMessage()) } }
        }
    }

    fun deleteHike(hike: Hike, onDeleted: () -> Unit) {
        viewModelScope.launch {
            _state.update { it.copy(deletingHikeId = hike.id, error = null, notice = null) }
            val remoteDeletionAllowed = _state.value.syncStatus.connected
            runCatching {
                repository.deleteHike(
                    hikeId = hike.id,
                    remoteDeletionAllowed = remoteDeletionAllowed,
                )
            }
                .onSuccess { deletionResult: HikeDeletionResult ->
                    _state.update { state ->
                        val deletedHikeIds = setOf(hike.id)
                        val publishItems = state.publishQueue.items.filterNot { it.hikeId == hike.id }
                        state.copy(
                            hikes = state.hikes.filterNot { it.id == hike.id },
                            journal = state.journal?.takeUnless { it.id == hike.id },
                            openingHikeId = state.openingHikeId?.takeUnless { it == hike.id },
                            species = state.species.mapNotNull { it.withoutHikes(deletedHikeIds) },
                            speciesDetail = null,
                            nearbySpecies = null,
                            speciesQuests = state.speciesQuests.map { quest ->
                                if (quest.linkedHikeId == hike.id) quest.copy(linkedHikeId = null) else quest
                            },
                            questMapQuest = null,
                            questMapNearby = null,
                            questMapTaxon = null,
                            questSightingsMap = null,
                            sightings = state.sightings.filterNot { it.hikeId == hike.id },
                            reviewQueue = state.reviewQueue.filterNot { it.hikeId == hike.id },
                            publishQueue = PublishQueue(
                                connected = state.publishQueue.connected,
                                readyCount = publishItems.count { it.state == "ready" },
                                needsAttentionCount = publishItems.count { it.state == "needs_attention" },
                                postedCount = publishItems.count { it.state == "posted" },
                                items = publishItems,
                            ),
                            badgesHydrated = false,
                            deletingHikeId = null,
                            error = deletionResult.warning,
                            notice = deletionResult.notice,
                        )
                    }
                    onDeleted()
                }
                .onFailure { error ->
                    _state.update { it.copy(deletingHikeId = null, error = error.userMessage(), notice = null) }
                }
        }
    }

    fun uploadPhotos(
        hikeId: String,
        uris: List<Uri>,
        caption: String,
        queueForReview: Boolean,
        prioritizeForIdentification: Boolean = false,
        onUploaded: (Photo) -> Unit = {},
    ) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            var photoToIdentify: String? = null
            if (!PhotoTransferService.beginImport(appContext)) {
                _state.update {
                    it.copy(error = "Wait for sign-out to finish before importing photos.")
                }
                return@launch
            }
            try {
                _state.update { it.copy(uploadCurrent = 0, uploadTotal = uris.size, error = null) }
                for ((index, uri) in uris.withIndex()) {
                    val result = runCatching {
                        repository.uploadPhoto(
                            hikeId,
                            uri,
                            caption,
                            queueForReview,
                            scheduleSync = index == 0,
                        )
                    }
                    if (result.isFailure) {
                        _state.update {
                            it.copy(
                                uploadCurrent = 0,
                                uploadTotal = 0,
                                prioritizingPhotoId = null,
                                error = result.exceptionOrNull().userMessage(),
                            )
                        }
                        return@launch
                    }
                    val savedPhoto = result.getOrThrow()
                    PhotoTransferService.photoStaged()
                    if (prioritizeForIdentification && photoToIdentify == null && !savedPhoto.isVideo) {
                        photoToIdentify = savedPhoto.id
                        _state.update { it.copy(prioritizingPhotoId = savedPhoto.id) }
                    }
                    _state.update { state ->
                        val journal = state.journal?.takeIf { it.id == hikeId }
                        state.copy(
                            journal = journal?.copy(
                                photos = journal.photos.filterNot { it.id == savedPhoto.id } + savedPhoto,
                                photoCount = journal.photos.count { it.id != savedPhoto.id } + 1,
                                coverUrl = journal.coverUrl.ifBlank { savedPhoto.url },
                            ) ?: state.journal,
                            hikes = state.hikes.map { hike ->
                                if (hike.id == hikeId) {
                                    hike.copy(
                                        photoCount = hike.photoCount + 1,
                                        coverUrl = hike.coverUrl.ifBlank { savedPhoto.url },
                                    )
                                } else {
                                    hike
                                }
                            },
                            uploadCurrent = index + 1,
                        )
                    }
                    onUploaded(savedPhoto)
                }
            } finally {
                PhotoTransferService.endImport()
                repository.scheduleSync()
            }
            _state.update { it.copy(uploadCurrent = 0, uploadTotal = 0) }
            if (photoToIdentify != null) {
                runCatching { repository.syncPhotoNow(photoToIdentify) }
                    .onSuccess { refreshJournalAfterSync(hikeId) }
                    .onFailure { error -> _state.update { it.copy(error = error.userMessage()) } }
                _state.update { it.copy(prioritizingPhotoId = null) }
            } else {
                openHike(hikeId, forceRefresh = true)
            }
        }
    }

    fun queuePhotosForSpeciesReview(photos: List<Photo>) {
        val eligible = photos
            .filterNot { it.contentType.startsWith("video/", ignoreCase = true) }
            .distinctBy { it.id }
        if (eligible.isEmpty()) return
        viewModelScope.launch {
            _state.update {
                it.copy(
                    reviewUpdateId = "batch",
                    error = null,
                    notice = null,
                )
            }
            val enqueueResult = runCatching {
                repository.setSpeciesReviewBatch(
                    eligible.map { photo ->
                        SpeciesReviewSelection(
                            photoId = photo.id,
                            hikeId = photo.hikeId ?: _state.value.journal?.id ?: "everyday",
                        )
                    },
                )
            }
            if (enqueueResult.isFailure) {
                // The batch is atomic, but an earlier queued change may still need a worker.
                repository.scheduleSync()
                _state.update {
                    it.copy(
                        reviewUpdateId = null,
                        isSyncing = false,
                        error = enqueueResult.exceptionOrNull()?.userMessage(),
                    )
                }
                return@launch
            }

            val selectedIds = eligible.mapTo(hashSetOf()) { it.id }
            val addedNotice = "Added ${eligible.size} photo${if (eligible.size == 1) "" else "s"} to species review."
            _state.update { state ->
                state.copy(
                    journal = state.journal?.copy(
                        photos = state.journal.photos.map { photo ->
                            if (photo.id in selectedIds) {
                                photo.copy(
                                    processingStatus = "in_review",
                                    syncState = if (photo.syncState == "synced") "queued" else photo.syncState,
                                )
                            } else {
                                photo
                            }
                        },
                    ),
                    reviewQueue = emptyList(),
                    reviewUpdateId = null,
                    notice = "$addedNotice Syncing automatically in the background…",
                )
            }

            _state.update { state ->
                state.copy(
                    isSyncing = false,
                    notice = "$addedNotice Automatic sync will keep retrying in the background.",
                )
            }
        }
    }

    suspend fun inspectMediaLocations(uris: List<Uri>): MediaLocationSummary =
        repository.inspectMediaLocations(uris)

    fun updateCaption(photo: Photo, caption: String) {
        val hikeId = _state.value.journal
            ?.takeIf { journal -> journal.photos.any { it.id == photo.id } }
            ?.id
            ?: photo.hikeId
            ?: "everyday"
        viewModelScope.launch {
            runCatching { repository.updateCaption(photo.id, hikeId, caption) }
                .onSuccess {
                    updatePhotoState(photo.id) { existing ->
                        existing.copy(
                            caption = caption.trim(),
                            syncState = if (existing.syncState == "synced") "queued" else existing.syncState,
                        )
                    }
                }
                .onFailure { error -> _state.update { it.copy(error = error.userMessage()) } }
        }
    }

    fun setSpeciesReview(photo: Photo, queued: Boolean) {
        val hikeId = _state.value.journal
            ?.takeIf { journal -> journal.photos.any { it.id == photo.id } }
            ?.id
            ?: photo.hikeId
            ?: "everyday"
        viewModelScope.launch {
            _state.update { it.copy(reviewUpdateId = photo.id, error = null) }
            runCatching { repository.setSpeciesReview(photo.id, hikeId, queued) }
                .onSuccess {
                    updatePhotoState(photo.id) { existing ->
                        existing.copy(
                            processingStatus = if (queued) "in_review" else "ready",
                            syncState = if (existing.syncState == "synced") "queued" else existing.syncState,
                        )
                    }
                    _state.update { it.copy(reviewQueue = emptyList(), reviewUpdateId = null) }
                }
                .onFailure { error ->
                    _state.update { it.copy(reviewUpdateId = null, error = error.userMessage()) }
                }
        }
    }

    fun assignKnownSpecies(photo: Photo, species: SpeciesRecord, onAssigned: () -> Unit) {
        assignSpeciesTag(
            photo = photo,
            commonName = species.commonName,
            scientificName = species.scientificName,
            taxonId = species.taxonId,
            wikipediaUrl = species.wikipediaUrl,
            wikipediaSummary = species.wikipediaSummary,
            onSaved = onAssigned,
            noticeName = species.commonName.ifBlank { species.scientificName },
            celebrationSpecies = species,
        )
    }

    fun assignCustomSpecies(
        photo: Photo,
        commonName: String,
        scientificName: String,
        onAssigned: () -> Unit,
    ) {
        assignSpeciesTag(
            photo = photo,
            commonName = commonName,
            scientificName = scientificName,
            taxonId = null,
            wikipediaUrl = "",
            wikipediaSummary = "",
            onSaved = onAssigned,
            noticeName = commonName.ifBlank { scientificName },
            celebrationSpecies = null,
        )
    }

    private fun assignSpeciesTag(
        photo: Photo,
        commonName: String,
        scientificName: String,
        taxonId: Long?,
        wikipediaUrl: String,
        wikipediaSummary: String,
        onSaved: () -> Unit,
        noticeName: String,
        celebrationSpecies: SpeciesRecord?,
    ) {
        val hikeId = _state.value.journal
            ?.takeIf { journal -> journal.photos.any { it.id == photo.id } }
            ?.id
            ?: photo.hikeId
            ?: "everyday"
        viewModelScope.launch {
            _state.update { it.copy(speciesAssignmentId = photo.id, error = null, notice = null) }
            runCatching {
                if (celebrationSpecies != null) {
                    repository.assignKnownSpecies(photo.id, hikeId, celebrationSpecies)
                } else {
                    repository.assignCustomSpecies(photo.id, hikeId, commonName.trim(), scientificName.trim())
                }
            }
                .onSuccess {
                    val label = SpeciesLabel(
                        commonName = commonName.trim(),
                        scientificName = scientificName.trim(),
                        status = "confirmed",
                        isPrimary = true,
                        taxonId = taxonId,
                        wikipediaUrl = wikipediaUrl,
                        wikipediaSummary = wikipediaSummary,
                        confidence = "confident",
                        provenance = if (celebrationSpecies != null) "known_species" else "user",
                    )
                    updatePhotoState(photo.id) { existing ->
                        existing.copy(
                            processingStatus = "ready",
                            syncState = if (existing.syncState == "synced") "queued" else existing.syncState,
                            species = listOf(label) + existing.species.filterNot { it.isPrimary },
                        )
                    }
                    _state.update { state ->
                        val celebration = celebrationSpecies?.let {
                            buildKnownSpeciesRediscoveryCelebration(it, photo)
                        }
                        state.copy(
                            reviewQueue = state.reviewQueue.filterNot { it.photo.id == photo.id },
                            speciesAssignmentId = null,
                            badgesHydrated = false,
                            notice = if (celebration != null) {
                                null
                            } else {
                                "Saved ID: $noticeName. " +
                                    if (state.isOffline) "Saved for sync." else "Ready to publish."
                            },
                            celebration = celebration ?: state.celebration,
                        )
                    }
                    onSaved()
                }
                .onFailure { error ->
                    _state.update { it.copy(speciesAssignmentId = null, error = error.userMessage()) }
                }
        }
    }

    fun removeSpecies(photo: Photo, onRemoved: () -> Unit) {
        val hikeId = _state.value.journal
            ?.takeIf { journal -> journal.photos.any { it.id == photo.id } }
            ?.id
            ?: photo.hikeId
            ?: "everyday"
        viewModelScope.launch {
            _state.update { it.copy(speciesAssignmentId = photo.id, error = null, notice = null) }
            runCatching { repository.removeSpecies(photo.id, hikeId) }
                .onSuccess {
                    updatePhotoState(photo.id) { existing ->
                        existing.copy(
                            processingStatus = "ready",
                            syncState = if (existing.syncState == "synced") "queued" else existing.syncState,
                            species = existing.species.filterNot { it.isPrimary },
                        )
                    }
                    _state.update { state ->
                        state.copy(
                            reviewQueue = state.reviewQueue.filterNot { it.photo.id == photo.id },
                            speciesAssignmentId = null,
                            badgesHydrated = false,
                            notice = "Removed the species ID. " + if (state.isOffline) "Saved for sync." else "Saved.",
                        )
                    }
                    onRemoved()
                }
                .onFailure { error ->
                    _state.update { it.copy(speciesAssignmentId = null, error = error.userMessage()) }
                }
        }
    }

    fun setHikeCover(photo: Photo, selected: Boolean) {
        val journal = _state.value.journal ?: return
        if (journal.isStandalone || journal.photos.none { it.id == photo.id }) return
        val coverPhotoId = photo.id.takeIf { selected }
        val fallbackCover = journal.photos.maxByOrNull {
            "${it.takenAt.orEmpty()}|${it.createdAt.orEmpty()}"
        }?.url.orEmpty()
        val coverUrl = if (selected) photo.url else fallbackCover
        val previousCoverPhotoId = journal.coverPhotoId
        val previousCoverUrl = journal.coverUrl
        val previousArchiveCover = _state.value.hikes.firstOrNull { it.id == journal.id }
        // Reflect the durable local intent immediately. Queueing and remote sync happen in the
        // background; if local persistence fails, the guarded failure path restores this state.
        _state.update { state ->
            state.copy(
                journal = state.journal?.takeIf { it.id == journal.id }?.copy(
                    coverPhotoId = coverPhotoId,
                    coverUrl = coverUrl,
                    syncState = if (journal.syncState == "synced") "queued" else journal.syncState,
                ) ?: state.journal,
                hikes = state.hikes.map { hike ->
                    if (hike.id == journal.id) {
                        hike.copy(
                            coverPhotoId = coverPhotoId,
                            coverUrl = coverUrl,
                            syncState = if (hike.syncState == "synced") "queued" else hike.syncState,
                        )
                    } else {
                        hike
                    }
                },
                coverUpdateId = photo.id,
                error = null,
            )
        }
        viewModelScope.launch {
            runCatching { repository.setHikeCover(journal.id, coverPhotoId, coverUrl) }
                .onSuccess {
                    _state.update { state ->
                        if (state.coverUpdateId == photo.id) state.copy(coverUpdateId = null) else state
                    }
                }
                .onFailure { error ->
                    _state.update { state ->
                        if (state.coverUpdateId != photo.id) return@update state
                        state.copy(
                            journal = state.journal?.takeIf { it.id == journal.id }?.copy(
                                coverPhotoId = previousCoverPhotoId,
                                coverUrl = previousCoverUrl,
                                syncState = journal.syncState,
                            ) ?: state.journal,
                            hikes = state.hikes.map { hike ->
                                if (hike.id == journal.id && previousArchiveCover != null) {
                                    hike.copy(
                                        coverPhotoId = previousArchiveCover.coverPhotoId,
                                        coverUrl = previousArchiveCover.coverUrl,
                                        syncState = previousArchiveCover.syncState,
                                    )
                                } else {
                                    hike
                                }
                            },
                            coverUpdateId = null,
                            error = error.userMessage(),
                        )
                    }
                }
        }
    }

    fun deletePhoto(photo: Photo) {
        val hikeId = _state.value.journal
            ?.takeIf { journal -> journal.photos.any { it.id == photo.id } }
            ?.id
            ?: photo.hikeId
            ?: "everyday"
        viewModelScope.launch {
            runCatching { repository.deletePhoto(photo.id, hikeId) }
                .onSuccess { removePhotoState(photo.id) }
                .onFailure { error -> _state.update { it.copy(error = error.userMessage()) } }
        }
    }

    fun updateConnection(serverUrl: String, pairingKey: String) {
        viewModelScope.launch {
            _state.update { it.copy(isAuthLoading = true, error = null) }
            runCatching { repository.updateConnection(serverUrl, pairingKey) }
                .onSuccess { review ->
                    if (review != null) {
                        _state.update {
                            it.copy(
                                isAuthLoading = false,
                                error = "Sync or keep the pending work on its current server before changing connections. " +
                                    review.summary(),
                            )
                        }
                        return@onSuccess
                    }
                    mapDataValidated = false
                    _state.value = AppState(
                        authRequired = BuildConfig.GOOGLE_AUTH_ENABLED,
                        authAccount = repository.authAccount,
                        isLoading = false,
                        locationLibraryStateCode = repository.selectedLocationStateCode,
                        fieldChecklists = repository.loadFieldChecklists(),
                    )
                    if (repository.authAccount != null || !BuildConfig.GOOGLE_AUTH_ENABLED) {
                        refreshCompanionConfig()
                        refreshLibrary(initial = true)
                    }
                }
                .onFailure { error ->
                    _state.update { it.copy(isAuthLoading = false, error = error.userMessage()) }
                }
        }
    }

    fun syncNow() {
        viewModelScope.launch {
            _state.update { it.copy(isSyncing = true, error = null) }
            runCatching { repository.syncNow() }
                .onSuccess {
                    _state.update { state -> state.copy(isSyncing = false) }
                    refreshLibrary()
                    _state.value.journal?.id?.let { openHike(it, forceRefresh = true) }
                }
                .onFailure { error ->
                    _state.update { it.copy(isSyncing = false, error = error.userMessage()) }
                }
        }
    }

    fun retrySyncAttention() {
        viewModelScope.launch {
            repository.retryAttention()
            syncNow()
        }
    }

    fun discardSyncAttention() {
        viewModelScope.launch {
            runCatching { repository.discardSyncAttention() }
                .onSuccess {
                    refreshLibrary()
                    loadBadgeProgress(force = true)
                    loadSightings(force = true)
                    loadReviewQueue(force = true)
                    loadPublishQueue(force = true)
                }
                .onFailure { error -> _state.update { it.copy(error = error.userMessage()) } }
        }
    }

    fun clearError() {
        _state.update { it.copy(error = null) }
    }

    fun clearNotice() {
        _state.update { it.copy(notice = null) }
    }

    private suspend fun requestAndRecordRecommendation(photoId: String): ReviewItem = coroutineScope {
        val owner = identificationRevealOwner(repository)
        val visibleGuide = _state.value.species.takeIf { it.isNotEmpty() }?.identificationIdentities()
        val fallbackBaseline = if (visibleGuide == null && owner != null) async {
            withTimeoutOrNull(3_000L) { repository.captureIdentificationBaseline() }
        } else null
        try {
            val item = repository.requestReviewRecommendation(photoId)
            val reveal = item.singleIdentificationReveal()
            if (reveal != null && owner != null && owner == identificationRevealOwner(repository)) {
                val snapshot = reveal.withKnownSpecies(visibleGuide ?: fallbackBaseline?.await())
                if (identificationReveals.record(owner, snapshot)) showNextIdentificationReveal()
            }
            item
        } finally {
            fallbackBaseline?.cancel()
        }
    }

    private fun showNextIdentificationReveal() {
        viewModelScope.launch {
            identificationRevealMutex.withLock {
                if (_state.value.celebration != null) return@withLock
                val owner = identificationRevealOwner(repository) ?: return@withLock
                val pending = identificationReveals.pending(owner)
                if (pending.isEmpty()) return@withLock
                var fallbackSpecies: List<SpeciesRecord>? = null
                for (reveal in pending) {
                    // New releases capture the known taxa before identification, so a
                    // later Accept ID cannot turn an unread possible discovery into a known ID.
                    val species = if (reveal.knownAtRequest != null) emptyList() else {
                        fallbackSpecies ?: (
                            _state.value.species.takeIf { it.isNotEmpty() }
                                ?: try {
                                    (repository.loadCachedSpecies() ?: repository.loadSpecies()).value
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    continue
                                }
                            ).also { fallbackSpecies = it }
                    }
                    if (owner != identificationRevealOwner(repository)) return@withLock
                    val celebration = buildIdentificationCelebration(reveal, species)
                    if (celebration == null) {
                        identificationReveals.acknowledge(owner, reveal.id)
                    } else {
                        _state.update { state ->
                            if (state.celebration == null) state.copy(celebration = celebration) else state
                        }
                        return@withLock
                    }
                }
            }
        }
    }

    fun dismissCelebration() {
        val celebration = _state.value.celebration
        val owner = identificationRevealOwner(repository)
        viewModelScope.launch {
            identificationRevealMutex.withLock {
                if (celebration?.kind == CelebrationKind.Identification && owner != null) {
                    identificationReveals.acknowledge(owner, celebration.id)
                }
                _state.update { state ->
                    if (state.celebration?.id == celebration?.id) state.copy(celebration = null) else state
                }
                identificationRevealOwner(repository)?.let(::showNextConfirmedCelebrationLocked)
            }
            showNextIdentificationReveal()
        }
    }

    private fun updatePhotoState(photoId: String, update: (Photo) -> Photo) {
        _state.update { state ->
            fun updateSpecies(record: SpeciesRecord): SpeciesRecord = record.copy(
                encounters = record.encounters.map { encounter ->
                    if (encounter.photo.id == photoId) encounter.copy(photo = update(encounter.photo)) else encounter
                },
            )
            state.copy(
                journal = state.journal?.copy(
                    photos = state.journal.photos.map { photo ->
                        if (photo.id == photoId) update(photo) else photo
                    },
                ),
                species = state.species.map(::updateSpecies),
                speciesDetail = state.speciesDetail?.let(::updateSpecies),
                reviewQueue = state.reviewQueue.map { item ->
                    if (item.photo.id == photoId) item.copy(photo = update(item.photo)) else item
                },
                publishQueue = state.publishQueue.copy(
                    items = state.publishQueue.items.map { item ->
                        if (item.photo.id == photoId) item.copy(photo = update(item.photo)) else item
                    },
                ),
            )
        }
    }

    private fun removePhotoState(photoId: String) {
        _state.update { state ->
            fun updateSpecies(record: SpeciesRecord): SpeciesRecord = record.copy(
                encounters = record.encounters.filterNot { it.photo.id == photoId },
            )
            val journal = state.journal
            val removedPhoto = journal?.photos?.firstOrNull { it.id == photoId }
            val remainingPhotos = journal?.photos.orEmpty().filterNot { it.id == photoId }
            val removedCover = journal?.coverPhotoId == photoId
            val removedImplicitCover = journal?.coverPhotoId == null && journal?.coverUrl == removedPhoto?.url
            val coverNeedsReplacement = removedCover || removedImplicitCover
            val replacementCoverUrl = remainingPhotos.maxByOrNull {
                "${it.takenAt.orEmpty()}|${it.createdAt.orEmpty()}"
            }?.url.orEmpty()
            state.copy(
                journal = journal?.let {
                    journal.copy(
                        photos = remainingPhotos,
                        photoCount = remainingPhotos.size,
                        coverPhotoId = journal.coverPhotoId.takeUnless { it == photoId },
                        coverUrl = if (coverNeedsReplacement) replacementCoverUrl else journal.coverUrl,
                    )
                },
                hikes = state.hikes.map { hike ->
                    if (hike.id == journal?.id) {
                        hike.copy(
                            photoCount = (hike.photoCount - 1).coerceAtLeast(0),
                            coverPhotoId = hike.coverPhotoId.takeUnless { it == photoId },
                            coverUrl = if (coverNeedsReplacement) replacementCoverUrl else hike.coverUrl,
                        )
                    } else {
                        hike
                    }
                },
                species = state.species.map(::updateSpecies),
                speciesDetail = state.speciesDetail?.let(::updateSpecies),
                reviewQueue = state.reviewQueue.filterNot { it.photo.id == photoId },
                publishQueue = state.publishQueue.copy(
                    items = state.publishQueue.items.filterNot { it.photo.id == photoId },
                ),
            )
        }
    }
}

private fun fieldMarkLabel(markType: String): String = when (markType) {
    "wildlife" -> "Wildlife"
    "plant" -> "Plant"
    "trail_condition" -> "Trail condition"
    "bridge" -> "Bridge"
    "boardwalk" -> "Boardwalk"
    "water" -> "Water"
    "campsite" -> "Campsite"
    "hazard" -> "Hazard"
    else -> "Note"
}

private fun Throwable?.userMessage(): String =
    this?.message?.takeIf { it.isNotBlank() } ?: "HikeJournal could not complete that request."

internal fun mergeHikeLoadProgress(current: Hike?, incoming: Hike): Hike {
    if (current == null || current.id != incoming.id) return incoming
    return incoming.copy(
        durationSeconds = incoming.durationSeconds ?: current.durationSeconds,
        routeStartedAt = incoming.routeStartedAt ?: current.routeStartedAt,
        coverUrl = incoming.coverUrl.ifBlank { current.coverUrl },
        coverPhotoId = incoming.coverPhotoId ?: current.coverPhotoId,
        photoCount = maxOf(current.photoCount, incoming.photoCount),
        speciesCount = maxOf(current.speciesCount, incoming.speciesCount),
        photos = if (incoming.photos.size >= current.photos.size) incoming.photos else current.photos,
        routeSegments = incoming.routeSegments.ifEmpty { current.routeSegments },
    )
}

private fun NearbySpecies.asMapContext(): FieldQuest = FieldQuest(
    id = "",
    title = "Nearby field list",
    status = "active",
    linkedHikeId = null,
    areaId = areaId,
    areaName = areaName,
    latitude = latitude,
    longitude = longitude,
    radiusKm = radiusKm,
    targetDate = targetDate,
    periodLabel = periodLabel,
    iconicTaxon = iconicTaxon,
    progress = progress,
    taxa = taxa,
)
