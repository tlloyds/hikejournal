import Combine
import Foundation
import HikeJournalDomain
import HikeJournalPersistence

@MainActor
final class JournalStore: ObservableObject {
    @Published private(set) var hikes: [Hike] = []
    @Published private(set) var details: [String: Hike] = [:]
    @Published private(set) var species: [SpeciesRecord] = []
    @Published private(set) var sightings: [Sighting] = []
    @Published private(set) var routes: [MapRoute] = []
    @Published private(set) var locations: [HikeLocation] = []
    @Published private(set) var quests: [FieldQuest] = []
    @Published private(set) var fieldChecklists: [FieldChecklist] = []
    @Published private(set) var fieldChecklistPendingOperationCount = 0
    @Published private(set) var fieldChecklistLastSyncedAt: Date?
    @Published private(set) var inatUpdateJob: InatUpdateJob?
    @Published private(set) var inatUpdatePendingDecisionCount = 0
    @Published private(set) var isInatUpdateLoading = false
    @Published private(set) var inatUpdateMessage: String?
    @Published private(set) var secondLookSnapshot = SecondLookSnapshot(candidates: [], questions: [])
    @Published private(set) var secondLookPendingOperationCount = 0
    @Published private(set) var isSecondLookLoading = false
    @Published private(set) var blindSpotsSnapshot = BlindSpotsSnapshot(suggestions: [], guidance: "")
    @Published private(set) var blindSpotsPendingOperationCount = 0
    @Published private(set) var isBlindSpotsLoading = false
    @Published private(set) var trailMedalHistory: TrailMedalHistorySnapshot?
    @Published private(set) var yearbookSnapshot: YearbookSnapshot?
    @Published private(set) var isYearbookLoading = false
    @Published private(set) var discoveryAreas: [DiscoveryArea] = []
    @Published private(set) var nearbySpecies: NearbySpecies?
    @Published private(set) var reviewItems: [ReviewItem] = []
    @Published private(set) var publishQueue: PublishQueue?
    @Published private(set) var reviewBatchStatus: ReviewBatchStatus?
    @Published private(set) var publishBatchStatus: PublishBatchStatus?
    @Published private(set) var isReviewBatchWorking = false
    @Published private(set) var isPublishBatchWorking = false
    @Published private(set) var isRefreshingHikes = false
    @Published private(set) var isPreparingAccount = false
    @Published private(set) var activeLoads: Set<String> = []
    @Published private(set) var showingCachedData = false
    @Published private(set) var statusMessage: String?
    @Published private(set) var errorMessage: String?
    @Published private(set) var fieldGuideStatusMessage: String?
    @Published private(set) var fieldGuideErrorMessage: String?
    @Published private(set) var pendingCelebration: FieldCelebration?

    private let authentication: AuthenticationStore
    private let api: any HikeJournalFeatureAPI
    private let offlineStores: OfflineStoreCoordinator?
    private weak var sync: SyncStore?
    private var phaseObservation: AnyCancellable?
    private var accountTask: Task<Void, Never>?
    private var loadedAccountIdentity: String?
    private var started = false

    init(
        authentication: AuthenticationStore,
        api: any HikeJournalFeatureAPI,
        offlineStores: OfflineStoreCoordinator?,
        sync: SyncStore? = nil
    ) {
        self.authentication = authentication
        self.api = api
        self.offlineStores = offlineStores
        self.sync = sync
        phaseObservation = authentication.$phase
            .removeDuplicates()
            .sink { [weak self] phase in
                Task { @MainActor [weak self] in
                    guard let self, self.started else { return }
                    await self.accountChanged(phase)
                }
            }
    }

    deinit {
        accountTask?.cancel()
    }

    func start() async {
        if !started {
            started = true
            await accountChanged(authentication.phase)
        }
        await accountTask?.value
    }

    func dismissCelebration() {
        pendingCelebration = nil
    }

    func refreshHikes() async {
        guard let context = await accountContext() else {
            clearAccountData()
            return
        }
        guard !isRefreshingHikes else { return }
        isRefreshingHikes = true
        errorMessage = nil
        defer { isRefreshingHikes = false }

        let cached: [Hike]? = await cachedValue(
            [Hike].self,
            database: context.database,
            namespace: Cache.hikes,
            key: "all"
        )
        if let cached {
            hikes = await applyingPendingOperations(to: cached, database: context.database)
            showingCachedData = true
        }
        do {
            let remote = try await api.hikes()
            try await cache(
                remote,
                database: context.database,
                namespace: Cache.hikes,
                key: "all",
                lifetime: 5 * 60
            )
            hikes = await applyingPendingOperations(to: remote, database: context.database)
            showingCachedData = false
            statusMessage = nil
        } catch is CancellationError {
            return
        } catch {
            if cached != nil {
                statusMessage = "Showing the journal saved on this iPhone."
            } else {
                errorMessage = readable(error)
            }
        }
    }

    func loadHike(id: String, force: Bool = false) async {
        guard let context = await accountContext() else { return }
        let loadKey = "hike:\(id)"
        guard activeLoads.insert(loadKey).inserted else { return }
        defer { activeLoads.remove(loadKey) }
        errorMessage = nil

        let cached: Hike? = await cachedValue(
            Hike.self,
            database: context.database,
            namespace: Cache.hike,
            key: id,
            requireFresh: false
        )
        let pendingOperations = (try? await context.database.operations(forHikeID: id)) ?? []
        let pendingDisplay = applyingPendingOperations(
            to: cached.map { [$0] } ?? [],
            operations: pendingOperations
        )
        if let pending = pendingDisplay.first(where: { $0.id == id }) {
            details[id] = pending
        } else if let cached {
            details[id] = cached
        }
        let hasPendingCreate = pendingOperations.contains {
            $0.kind == .createHike && $0.entityID == id
        }
        let preservedWeather = details[id]?.weather ?? hikes.first { $0.id == id }?.weather
        if !force,
           let resource = try? await context.database.cachedResource(namespace: Cache.hike, key: id),
           resource.isFresh(at: Date()),
           cached != nil {
            return
        }

        do {
            async let headerRequest = api.hike(id: id)
            async let routeRequest = api.hikeRoute(id: id)
            let photos = try await allPhotos(hikeID: id)
            let header = try await headerRequest
            let route = try await routeRequest
            let detail = header.withDetails(
                photos: photos,
                routeSegments: route.routeSegments,
                durationSeconds: route.durationSeconds ?? header.durationSeconds,
                routeStartedAt: route.startedAt ?? header.routeStartedAt,
                distanceMiles: route.distanceMiles ?? header.distanceMiles
            )
            // The detail endpoint intentionally returns the lightweight hike
            // shape while route/photos load. Keep weather already visible from
            // the list or cached detail when that response omits it; otherwise
            // the Conditions section vanishes as soon as async content lands.
            let mergedDetail = detail.weather == nil
                ? (preservedWeather.map { detail.withWeather($0) } ?? detail)
                : detail
            let displayedDetail = applyingPendingOperations(
                to: [mergedDetail],
                operations: pendingOperations
            ).first ?? mergedDetail
            try await cache(
                displayedDetail,
                database: context.database,
                namespace: Cache.hike,
                key: id,
                lifetime: 10 * 60
            )
            details[id] = displayedDetail
        } catch is CancellationError {
            return
        } catch {
            if hasPendingCreate {
                statusMessage = "This outing is still syncing from this iPhone."
            } else if cached != nil {
                statusMessage = "This journal is offline; showing its last saved copy."
            } else {
                errorMessage = readable(error)
            }
        }
    }

    func refreshFieldGuide() async {
        guard let context = await accountContext() else { return }
        let loadKey = "field-guide"
        guard activeLoads.insert(loadKey).inserted else { return }
        defer { activeLoads.remove(loadKey) }
        fieldGuideErrorMessage = nil
        fieldGuideStatusMessage = nil
        let cachedSpecies: [SpeciesRecord]? = await cachedValue(
            [SpeciesRecord].self,
            database: context.database,
            namespace: Cache.species,
            key: "all"
        )
        let cachedSightings: [Sighting]? = await cachedValue(
            [Sighting].self,
            database: context.database,
            namespace: Cache.sightings,
            key: "all"
        )
        if let cachedSpecies { species = cachedSpecies }
        if let cachedSightings { sightings = cachedSightings }

        var speciesLoaded = false
        var sightingsLoaded = false
        do {
            let remoteSpecies = try await api.species()
            species = remoteSpecies
            speciesLoaded = true
            try await cache(
                remoteSpecies,
                database: context.database,
                namespace: Cache.species,
                key: "all",
                lifetime: 60 * 60
            )
        } catch is CancellationError {
            return
        } catch {
            fieldGuideErrorMessage = readable(error)
        }
        do {
            let remoteSightings = try await api.sightings()
            sightings = remoteSightings
            sightingsLoaded = true
            try await cache(
                remoteSightings,
                database: context.database,
                namespace: Cache.sightings,
                key: "all",
                lifetime: 10 * 60
            )
        } catch is CancellationError {
            return
        } catch {
            if fieldGuideErrorMessage == nil {
                fieldGuideErrorMessage = readable(error)
            }
        }
        if !speciesLoaded || !sightingsLoaded {
            if cachedSpecies != nil || cachedSightings != nil {
                fieldGuideStatusMessage = "Field Guide is showing its saved offline copy."
            }
        } else {
            fieldGuideStatusMessage = nil
        }
    }

    func refreshMap() async {
        guard let context = await accountContext() else { return }
        let loadKey = "map"
        guard activeLoads.insert(loadKey).inserted else { return }
        defer { activeLoads.remove(loadKey) }
        let cachedRoutes: [MapRoute]? = await cachedValue(
            [MapRoute].self,
            database: context.database,
            namespace: Cache.routes,
            key: "all"
        )
        let cachedSightings: [Sighting]? = await cachedValue(
            [Sighting].self,
            database: context.database,
            namespace: Cache.sightings,
            key: "all"
        )
        if let cachedRoutes { routes = cachedRoutes }
        if let cachedSightings { sightings = cachedSightings }
        do {
            async let routeRequest = api.mapRoutes()
            async let sightingRequest = api.sightings()
            let (remoteRoutes, remoteSightings) = try await (routeRequest, sightingRequest)
            routes = remoteRoutes
            sightings = remoteSightings
            try await cache(remoteRoutes, database: context.database, namespace: Cache.routes, key: "all", lifetime: 10 * 60)
            try await cache(remoteSightings, database: context.database, namespace: Cache.sightings, key: "all", lifetime: 10 * 60)
        } catch is CancellationError {
            return
        } catch {
            if cachedRoutes == nil && cachedSightings == nil { errorMessage = readable(error) }
            else { statusMessage = "Map points and routes are from the saved offline copy." }
        }
    }

    func loadLocations(state: String, force: Bool = false) async {
        guard let context = await accountContext() else { return }
        let normalized = normalizeUSStateCode(state) ?? "FL"
        let cacheKey = normalized.lowercased()
        let cached: [HikeLocation]? = await cachedValue(
            [HikeLocation].self,
            database: context.database,
            namespace: Cache.locations,
            key: cacheKey
        )
        if let cached { locations = cached }
        let cachedNeedsCoordinateRefresh = cached?.contains { location in
            !location.isUserPlace && (location.latitude == nil || location.longitude == nil)
        } ?? false
        if !force,
           !cachedNeedsCoordinateRefresh,
           let resource = try? await context.database.cachedResource(namespace: Cache.locations, key: cacheKey),
           resource.isFresh(at: Date()), cached != nil { return }
        do {
            let remote = try await api.hikeLocations(state: normalized)
            locations = remote
            try await cache(remote, database: context.database, namespace: Cache.locations, key: cacheKey, lifetime: 24 * 60 * 60)
        } catch {
            if cached == nil { errorMessage = readable(error) }
        }
    }

    @discardableResult
    func createLocation(
        name: String,
        latitude: Double,
        longitude: Double
    ) async -> HikeLocation? {
        let cleanName = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleanName.isEmpty,
              (-90...90).contains(latitude),
              (-180...180).contains(longitude) else {
            errorMessage = "Enter a place name and valid decimal coordinates."
            return nil
        }
        do {
            let location = try await api.createHikeLocation(
                name: cleanName,
                latitude: latitude,
                longitude: longitude
            )
            locations.removeAll { $0.id == location.id }
            locations.insert(location, at: 0)
            statusMessage = "“\(location.name)” is ready for place planning."
            return location
        } catch is CancellationError {
            return nil
        } catch {
            errorMessage = readable(error)
            return nil
        }
    }

    func loadQuests() async {
        guard let context = await accountContext() else { return }
        let cached: [FieldQuest]? = await cachedValue(
            [FieldQuest].self,
            database: context.database,
            namespace: Cache.quests,
            key: "all"
        )
        if let cached { quests = cached }
        do {
            let remote = try await api.quests()
            quests = remote
            try await cache(remote, database: context.database, namespace: Cache.quests, key: "all", lifetime: 5 * 60)
        } catch {
            if cached == nil { errorMessage = readable(error) }
        }
    }

    func refreshFieldChecklists() async {
        guard let context = await accountContext() else { return }
        let cached: [FieldChecklist]? = await cachedValue(
            [FieldChecklist].self,
            database: context.database,
            namespace: Cache.fieldChecklists,
            key: "all"
        )
        if let cached { fieldChecklists = cached }
        fieldChecklistLastSyncedAt = await cachedValue(
            Date.self,
            database: context.database,
            namespace: Cache.fieldChecklists,
            key: "last-sync"
        )
        await syncFieldChecklistOperations(database: context.database)
        await syncInatUpdateDecisions(database: context.database)
    }

    func refreshInatUpdateCheck() async {
        guard let context = await accountContext() else { return }
        if let cached = await cachedValue(InatUpdateJob.self, database: context.database, namespace: Cache.inatUpdates, key: "job") {
            inatUpdateJob = cached
        }
        isInatUpdateLoading = true
        defer { isInatUpdateLoading = false }
        await syncInatUpdateDecisions(database: context.database)
        do {
            var job = try await api.startInatUpdateCheck()
            inatUpdateJob = job
            while job.status == "running" {
                try Task.checkCancellation()
                try await cache(job, database: context.database, namespace: Cache.inatUpdates, key: "job", lifetime: 60 * 60 * 24 * 365 * 10)
                job = try await api.continueInatUpdateCheck(jobID: job.id)
                inatUpdateJob = job
            }
            try await cache(job, database: context.database, namespace: Cache.inatUpdates, key: "job", lifetime: 60 * 60 * 24 * 365 * 10)
            inatUpdateMessage = job.error
        } catch is CancellationError {
            return
        } catch {
            inatUpdateMessage = "The comparison is saved on this iPhone. Reconnect to check linked iNaturalist posts."
        }
    }

    func loadInatUpdateCache() async {
        guard let context = await accountContext() else { return }
        inatUpdateJob = await cachedValue(
            InatUpdateJob.self,
            database: context.database,
            namespace: Cache.inatUpdates,
            key: "job"
        )
        inatUpdatePendingDecisionCount = (await cachedValue(
            [InatUpdateDecisionRequest].self,
            database: context.database,
            namespace: Cache.inatUpdates,
            key: "pending"
        ) ?? []).count
    }

    func continueInatUpdateCheck() async {
        guard let context = await accountContext(), let jobID = inatUpdateJob?.id else { return }
        isInatUpdateLoading = true
        defer { isInatUpdateLoading = false }
        await syncInatUpdateDecisions(database: context.database)
        do {
            var job = try await api.continueInatUpdateCheck(jobID: jobID)
            inatUpdateJob = job
            while job.status == "running" {
                try Task.checkCancellation()
                try await cache(job, database: context.database, namespace: Cache.inatUpdates, key: "job", lifetime: 60 * 60 * 24 * 365 * 10)
                job = try await api.continueInatUpdateCheck(jobID: job.id)
                inatUpdateJob = job
            }
            try await cache(job, database: context.database, namespace: Cache.inatUpdates, key: "job", lifetime: 60 * 60 * 24 * 365 * 10)
            inatUpdateMessage = job.error
        } catch is CancellationError {
            return
        } catch {
            inatUpdateMessage = "The remaining check is saved and will resume when connected."
        }
    }

    func decideInatUpdate(_ candidate: InatUpdateCandidate, decision: String) async {
        guard let context = await accountContext(), let job = inatUpdateJob else { return }
        let request = InatUpdateDecisionRequest(
            jobID: job.id,
            observationID: candidate.observationID,
            operationID: UUID().uuidString.lowercased(),
            decision: decision
        )
        var pending = await cachedValue(
            [InatUpdateDecisionRequest].self,
            database: context.database,
            namespace: Cache.inatUpdates,
            key: "pending"
        ) ?? []
        pending.append(request)
        do {
            try await cache(pending, database: context.database, namespace: Cache.inatUpdates, key: "pending", lifetime: 60 * 60 * 24 * 365 * 10)
            inatUpdatePendingDecisionCount = pending.count
            inatUpdateJob = locallyDecided(job, candidateID: candidate.id, decision: decision)
            try await cache(inatUpdateJob!, database: context.database, namespace: Cache.inatUpdates, key: "job", lifetime: 60 * 60 * 24 * 365 * 10)
            await syncInatUpdateDecisions(database: context.database)
        } catch {
            inatUpdateMessage = "Your decision could not be saved on this iPhone. Keep this screen open and try again."
        }
    }

    func decideInatUpdates(_ candidates: [InatUpdateCandidate], decision: String) async {
        for candidate in candidates {
            await decideInatUpdate(candidate, decision: decision)
        }
    }

    func loadSecondLook() async {
        guard let context = await accountContext() else { return }
        if let cached = await cachedValue(
            SecondLookSnapshot.self,
            database: context.database,
            namespace: Cache.secondLook,
            key: "snapshot"
        ) {
            secondLookSnapshot = cached
        }
        await syncSecondLookOperations(database: context.database)
        isSecondLookLoading = true
        defer { isSecondLookLoading = false }
        do {
            let snapshot = try await api.secondLook()
            secondLookSnapshot = snapshot
            try await cache(snapshot, database: context.database, namespace: Cache.secondLook, key: "snapshot", lifetime: 60 * 60 * 24 * 365 * 10)
            fieldGuideStatusMessage = nil
        } catch {
            fieldGuideStatusMessage = "Second Look is showing its saved copy. Changes will retry when connected."
        }
    }

    func decideSecondLook(
        _ candidate: SecondLookCandidate,
        decision: String,
        question: String = "",
        replacement: SpeciesRecord? = nil
    ) async {
        guard let context = await accountContext() else { return }
        let request = SecondLookDecisionRequest(
            operationID: UUID().uuidString.lowercased(),
            expectedRevision: candidate.relatedRevision,
            decision: decision,
            taxonID: replacement?.taxonId,
            speciesTaxonID: replacement?.assignmentTaxa.first(where: { $0.rank == "species" })?.taxonId,
            rank: replacement?.rank,
            iconicTaxonName: replacement?.iconicTaxonName,
            commonName: replacement?.commonName,
            scientificName: replacement?.scientificName,
            question: question.isEmpty ? nil : question,
            note: ""
        )
        var pending = await cachedValue(
            [PendingSecondLookDecision].self,
            database: context.database,
            namespace: Cache.secondLook,
            key: "decisions"
        ) ?? []
        pending.append(PendingSecondLookDecision(candidateID: candidate.id, request: request))
        do {
            try await cache(pending, database: context.database, namespace: Cache.secondLook, key: "decisions", lifetime: 60 * 60 * 24 * 365 * 10)
            secondLookSnapshot = SecondLookSnapshot(
                candidates: secondLookSnapshot.candidates.filter { $0.id != candidate.id },
                questions: secondLookSnapshot.questions
            )
            try await cache(secondLookSnapshot, database: context.database, namespace: Cache.secondLook, key: "snapshot", lifetime: 60 * 60 * 24 * 365 * 10)
            await syncSecondLookOperations(database: context.database)
        } catch {
            fieldGuideErrorMessage = "This decision could not be saved on this iPhone. Keep this screen open and try again."
        }
    }

    func createResearchQuestion(
        question: String,
        photoID: String,
        observationID: String? = nil,
        hikeID: String? = nil,
        tentativeTaxonID: Int64? = nil,
        tentativeName: String = "",
        evidence: String = "",
        withdrawConfirmation: Bool = false
    ) async {
        guard let context = await accountContext() else { return }
        let request = ResearchQuestionCreateRequest(
            operationID: UUID().uuidString.lowercased(),
            questionID: UUID().uuidString.lowercased(),
            question: question,
            observationID: observationID,
            photoID: photoID,
            hikeID: hikeID,
            tentativeTaxonID: tentativeTaxonID,
            tentativeName: tentativeName,
            evidence: evidence,
            withdrawConfirmation: withdrawConfirmation
        )
        var pending = await cachedValue(
            [ResearchQuestionCreateRequest].self,
            database: context.database,
            namespace: Cache.secondLook,
            key: "creates"
        ) ?? []
        pending.append(request)
        do {
            try await cache(pending, database: context.database, namespace: Cache.secondLook, key: "creates", lifetime: 60 * 60 * 24 * 365 * 10)
            secondLookPendingOperationCount += 1
            await syncSecondLookOperations(database: context.database)
        } catch {
            fieldGuideErrorMessage = "The research question could not be saved on this iPhone."
        }
    }

    func updateResearchQuestion(id: String, action: String, photoID: String? = nil, note: String = "", snoozedUntil: String? = nil) async {
        guard let context = await accountContext() else { return }
        let request = ResearchQuestionUpdateRequest(
            operationID: UUID().uuidString.lowercased(),
            action: action,
            photoID: photoID,
            resolutionNote: note,
            snoozedUntil: snoozedUntil
        )
        var pending = await cachedValue(
            [PendingResearchQuestionUpdate].self,
            database: context.database,
            namespace: Cache.secondLook,
            key: "updates"
        ) ?? []
        pending.append(PendingResearchQuestionUpdate(questionID: id, request: request))
        do {
            try await cache(pending, database: context.database, namespace: Cache.secondLook, key: "updates", lifetime: 60 * 60 * 24 * 365 * 10)
            secondLookPendingOperationCount += 1
            await syncSecondLookOperations(database: context.database)
        } catch {
            fieldGuideErrorMessage = "The research question change could not be saved on this iPhone."
        }
    }

    private func syncYearbookEdits(database: OfflineDatabase) async {
        var pending = await cachedValue([PendingYearbookEdit].self, database: database, namespace: Cache.yearbook, key: "pending") ?? []
        guard !pending.isEmpty else { return }
        var sent = false
        while let edit = pending.first {
            do {
                try await api.saveYearbookEdits(periodType: edit.periodType, periodStart: edit.periodStart, request: edit.request)
                pending.removeFirst()
                sent = true
                try await cache(pending, database: database, namespace: Cache.yearbook, key: "pending", lifetime: 60 * 60 * 24 * 365 * 10)
            } catch {
                break
            }
        }
        if sent, let current = yearbookSnapshot {
            do {
                let refreshed = try await api.yearbook(periodType: current.period.type, periodStart: current.period.start)
                yearbookSnapshot = refreshed
                try await cache(
                    refreshed,
                    database: database,
                    namespace: Cache.yearbook,
                    key: yearbookKey(periodType: refreshed.period.type, periodStart: refreshed.period.start),
                    lifetime: 60 * 60 * 24 * 365 * 10
                )
            } catch {}
        }
    }

    private func yearbookKey(periodType: String, periodStart: String) -> String {
        periodType + ":" + periodStart
    }

    private func syncSecondLookOperations(database: OfflineDatabase) async {
        var decisions = await cachedValue([PendingSecondLookDecision].self, database: database, namespace: Cache.secondLook, key: "decisions") ?? []
        var creates = await cachedValue([ResearchQuestionCreateRequest].self, database: database, namespace: Cache.secondLook, key: "creates") ?? []
        var updates = await cachedValue([PendingResearchQuestionUpdate].self, database: database, namespace: Cache.secondLook, key: "updates") ?? []
        secondLookPendingOperationCount = decisions.count + creates.count + updates.count
        while let item = decisions.first {
            do {
                _ = try await api.decideSecondLook(candidateID: item.candidateID, request: item.request)
                decisions.removeFirst()
                try await cache(decisions, database: database, namespace: Cache.secondLook, key: "decisions", lifetime: 60 * 60 * 24 * 365 * 10)
            } catch let APIClientError.server(statusCode, _, _) where statusCode == 409 || statusCode == 404 {
                decisions.removeFirst()
                try? await cache(decisions, database: database, namespace: Cache.secondLook, key: "decisions", lifetime: 60 * 60 * 24 * 365 * 10)
                fieldGuideStatusMessage = "A related photo changed while this was offline. Refresh Second Look before deciding."
            } catch {
                break
            }
        }
        while let item = creates.first {
            do {
                _ = try await api.createResearchQuestion(item)
                creates.removeFirst()
                try await cache(creates, database: database, namespace: Cache.secondLook, key: "creates", lifetime: 60 * 60 * 24 * 365 * 10)
            } catch {
                break
            }
        }
        while let item = updates.first {
            do {
                _ = try await api.updateResearchQuestion(id: item.questionID, request: item.request)
                updates.removeFirst()
                try await cache(updates, database: database, namespace: Cache.secondLook, key: "updates", lifetime: 60 * 60 * 24 * 365 * 10)
            } catch let APIClientError.server(statusCode, _, _) where statusCode == 404 || statusCode == 409 {
                updates.removeFirst()
                try? await cache(updates, database: database, namespace: Cache.secondLook, key: "updates", lifetime: 60 * 60 * 24 * 365 * 10)
                fieldGuideStatusMessage = "A research question changed while this was offline. Refresh before retrying."
            } catch {
                break
            }
        }
        secondLookPendingOperationCount = decisions.count + creates.count + updates.count
    }

    func loadBlindSpots() async {
        guard let context = await accountContext() else { return }
        if let cached = await cachedValue(BlindSpotsSnapshot.self, database: context.database, namespace: Cache.blindSpots, key: "snapshot") {
            blindSpotsSnapshot = cached
        }
        await syncBlindSpotOperations(database: context.database)
        isBlindSpotsLoading = true
        defer { isBlindSpotsLoading = false }
        do {
            let snapshot = try await api.blindSpots()
            blindSpotsSnapshot = snapshot
            try await cache(snapshot, database: context.database, namespace: Cache.blindSpots, key: "snapshot", lifetime: 60 * 60 * 24 * 365 * 10)
        } catch {
            fieldGuideStatusMessage = "Field Guide suggestions are showing their saved copy. Changes will retry when connected."
        }
    }

    func loadTrailMedalHistory() async {
        guard let context = await accountContext() else { return }
        if let cached = await cachedValue(TrailMedalHistorySnapshot.self, database: context.database, namespace: Cache.trailMedals, key: "history") {
            trailMedalHistory = cached
        }
        do {
            _ = try await api.trailMedals() // Read-only inference is the dry-run preview.
            _ = try await api.reconcileTrailMedals(dryRun: false)
            let snapshot = try await api.trailMedals()
            trailMedalHistory = snapshot
            try await cache(snapshot, database: context.database, namespace: Cache.trailMedals, key: "history", lifetime: 60 * 60 * 24 * 365 * 10)
        } catch {
            fieldGuideStatusMessage = "Trail Medal history is showing its saved copy. Reconciliation will retry when connected."
        }
    }

    func loadYearbook(periodType: String, periodStart: String) async {
        guard let context = await accountContext() else { return }
        let key = yearbookKey(periodType: periodType, periodStart: periodStart)
        if let cached = await cachedValue(YearbookSnapshot.self, database: context.database, namespace: Cache.yearbook, key: key) {
            yearbookSnapshot = cached
        }
        isYearbookLoading = true
        defer { isYearbookLoading = false }
        await syncYearbookEdits(database: context.database)
        do {
            let snapshot = try await api.yearbook(periodType: periodType, periodStart: periodStart)
            yearbookSnapshot = snapshot
            try await cache(snapshot, database: context.database, namespace: Cache.yearbook, key: key, lifetime: 60 * 60 * 24 * 365 * 10)
        } catch {
            fieldGuideStatusMessage = "Yearbook is showing its saved edition. Changes will retry when connected."
        }
    }

    func saveYearbookEdits(
        snapshot: YearbookSnapshot,
        coverPhotoID: String?,
        hiddenPhotoIDs: [String],
        note: String
    ) async {
        guard let context = await accountContext() else { return }
        let request = YearbookEditRequest(
            coverPhotoID: coverPhotoID,
            hiddenPhotoIDs: Array(Set(hiddenPhotoIDs)).sorted(),
            note: String(note.prefix(500))
        )
        let edit = PendingYearbookEdit(periodType: snapshot.period.type, periodStart: snapshot.period.start, request: request)
        var pending = await cachedValue([PendingYearbookEdit].self, database: context.database, namespace: Cache.yearbook, key: "pending") ?? []
        pending.removeAll { $0.id == edit.id }
        pending.append(edit)
        do {
            try await cache(pending, database: context.database, namespace: Cache.yearbook, key: "pending", lifetime: 60 * 60 * 24 * 365 * 10)
            var updated = snapshot
            updated.cover.photoID = coverPhotoID
            updated.cover.note = request.note
            updated.hiddenPhotoIDs = request.hiddenPhotoIDs
            var photosByID: [String: YearbookPhoto] = [:]
            for photo in snapshot.photos + snapshot.hiddenPhotos { photosByID[photo.photoID] = photo }
            let allPhotos = Array(photosByID.values)
            updated.photos = allPhotos.filter { !request.hiddenPhotoIDs.contains($0.photoID) }
            updated.hiddenPhotos = allPhotos.filter { request.hiddenPhotoIDs.contains($0.photoID) }
            yearbookSnapshot = updated
            try await cache(
                updated,
                database: context.database,
                namespace: Cache.yearbook,
                key: yearbookKey(periodType: snapshot.period.type, periodStart: snapshot.period.start),
                lifetime: 60 * 60 * 24 * 365 * 10
            )
            await syncYearbookEdits(database: context.database)
        } catch {
            fieldGuideStatusMessage = "Your Yearbook edits are saved on this device and will retry when connected."
        }
    }

    func updatePhotoViewReview(photoID: String, checked: Bool, viewTags: [String], note: String = "") async {
        guard let context = await accountContext() else { return }
        let request = PhotoViewReviewRequest(checked: checked, viewTags: Array(Set(viewTags)).sorted(), note: note)
        var pending = await cachedValue([PendingPhotoViewReview].self, database: context.database, namespace: Cache.blindSpots, key: "photo-reviews") ?? []
        pending.removeAll { $0.photoID == photoID }
        pending.append(PendingPhotoViewReview(photoID: photoID, request: request))
        do {
            try await cache(pending, database: context.database, namespace: Cache.blindSpots, key: "photo-reviews", lifetime: 60 * 60 * 24 * 365 * 10)
            blindSpotsSnapshot = BlindSpotsSnapshot(
                suggestions: blindSpotsSnapshot.suggestions.map { suggestion in
                    var copy = suggestion
                    // Replace the reviewed evidence in each suggestion while preserving
                    // all other tags and photos on the cached screen.
                    copy = BlindSpotSuggestion(
                        subjectKey: suggestion.subjectKey,
                        gapType: suggestion.gapType,
                        title: suggestion.title,
                        reason: suggestion.reason,
                        nextAction: suggestion.nextAction,
                        photoCount: suggestion.photoCount,
                        visitCount: suggestion.visitCount,
                        photos: suggestion.photos.map { photo in
                            photo.id == photoID
                                ? BlindSpotPhoto(id: photo.id, url: photo.url, thumbnailURL: photo.thumbnailURL, checked: checked, viewTags: request.viewTags)
                                : photo
                        }
                    )
                    return copy
                },
                guidance: blindSpotsSnapshot.guidance
            )
            try await cache(blindSpotsSnapshot, database: context.database, namespace: Cache.blindSpots, key: "snapshot", lifetime: 60 * 60 * 24 * 365 * 10)
            blindSpotsPendingOperationCount += 1
            await syncBlindSpotOperations(database: context.database)
        } catch {
            fieldGuideErrorMessage = "The photo evidence could not be saved on this iPhone."
        }
    }

    func updateBlindSpotAction(subjectKey: String, action: String, snoozedUntil: String? = nil) async {
        guard let context = await accountContext() else { return }
        let request = BlindSpotActionRequest(action: action, snoozedUntil: snoozedUntil)
        var pending = await cachedValue([PendingBlindSpotAction].self, database: context.database, namespace: Cache.blindSpots, key: "actions") ?? []
        pending.removeAll { $0.subjectKey == subjectKey }
        pending.append(PendingBlindSpotAction(subjectKey: subjectKey, request: request))
        do {
            try await cache(pending, database: context.database, namespace: Cache.blindSpots, key: "actions", lifetime: 60 * 60 * 24 * 365 * 10)
            blindSpotsSnapshot = BlindSpotsSnapshot(
                suggestions: blindSpotsSnapshot.suggestions.filter { $0.subjectKey != subjectKey },
                guidance: blindSpotsSnapshot.guidance
            )
            try await cache(blindSpotsSnapshot, database: context.database, namespace: Cache.blindSpots, key: "snapshot", lifetime: 60 * 60 * 24 * 365 * 10)
            blindSpotsPendingOperationCount += 1
            await syncBlindSpotOperations(database: context.database)
        } catch {
            fieldGuideErrorMessage = "The Field Guide action could not be saved on this iPhone."
        }
    }

    private func syncBlindSpotOperations(database: OfflineDatabase) async {
        var reviews = await cachedValue([PendingPhotoViewReview].self, database: database, namespace: Cache.blindSpots, key: "photo-reviews") ?? []
        var actions = await cachedValue([PendingBlindSpotAction].self, database: database, namespace: Cache.blindSpots, key: "actions") ?? []
        blindSpotsPendingOperationCount = reviews.count + actions.count
        while let item = reviews.first {
            do {
                _ = try await api.updatePhotoViewReview(photoID: item.photoID, request: item.request)
                reviews.removeFirst()
                try await cache(reviews, database: database, namespace: Cache.blindSpots, key: "photo-reviews", lifetime: 60 * 60 * 24 * 365 * 10)
            } catch {
                break
            }
        }
        while let item = actions.first {
            do {
                _ = try await api.updateBlindSpotAction(subjectKey: item.subjectKey, request: item.request)
                actions.removeFirst()
                try await cache(actions, database: database, namespace: Cache.blindSpots, key: "actions", lifetime: 60 * 60 * 24 * 365 * 10)
            } catch {
                break
            }
        }
        blindSpotsPendingOperationCount = reviews.count + actions.count
    }

    private func syncInatUpdateDecisions(database: OfflineDatabase) async {
        var pending = await cachedValue(
            [InatUpdateDecisionRequest].self,
            database: database,
            namespace: Cache.inatUpdates,
            key: "pending"
        ) ?? []
        inatUpdatePendingDecisionCount = pending.count
        guard !pending.isEmpty else { return }
        while let request = pending.first {
            do {
                _ = try await api.decideInatUpdate(request)
                pending.removeFirst()
                try await cache(pending, database: database, namespace: Cache.inatUpdates, key: "pending", lifetime: 60 * 60 * 24 * 365 * 10)
                inatUpdatePendingDecisionCount = pending.count
                if let updated = try? await api.inatUpdateCheck(jobID: request.jobID) {
                    inatUpdateJob = updated
                    try? await cache(updated, database: database, namespace: Cache.inatUpdates, key: "job", lifetime: 60 * 60 * 24 * 365 * 10)
                }
            } catch let APIClientError.server(statusCode, message, _) where statusCode == 409 {
                pending.removeFirst()
                try? await cache(pending, database: database, namespace: Cache.inatUpdates, key: "pending", lifetime: 60 * 60 * 24 * 365 * 10)
                inatUpdatePendingDecisionCount = pending.count
                if let updated = try? await api.inatUpdateCheck(jobID: request.jobID) {
                    inatUpdateJob = updated
                    try? await cache(updated, database: database, namespace: Cache.inatUpdates, key: "job", lifetime: 60 * 60 * 24 * 365 * 10)
                }
                inatUpdateMessage = message.isEmpty ? "This record changed while you were offline. Refresh the comparison before deciding." : message
            } catch {
                inatUpdateMessage = "Your decision is saved on this iPhone and will retry when connected."
                break
            }
        }
    }

    private func locallyDecided(_ job: InatUpdateJob, candidateID: String, decision: String) -> InatUpdateJob {
        let results = job.results.compactMap { candidate -> InatUpdateCandidate? in
            guard candidate.id == candidateID else { return candidate }
            if decision == "keep_mine" { return nil }
            return InatUpdateCandidate(
                observationID: candidate.observationID,
                inatObservationID: candidate.inatObservationID,
                state: decision == "review_later" ? "review_later" : "pending_accept",
                changeKind: candidate.changeKind,
                photoID: candidate.photoID,
                photoURL: candidate.photoURL,
                outingTitle: candidate.outingTitle,
                outingDate: candidate.outingDate,
                local: candidate.local,
                inat: candidate.inat,
                groupedLocalRecords: candidate.groupedLocalRecords
            )
        }
        return InatUpdateJob(
            id: job.id,
            status: job.status,
            checkedCount: job.checkedCount,
            totalCount: job.totalCount,
            lastSuccessfulCheckAt: job.lastSuccessfulCheckAt,
            error: job.error,
            results: results
        )
    }

    func searchFieldChecklistSpecies(_ query: String) async throws -> [FieldChecklistSpeciesSearchResult] {
        let clean = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard clean.count >= 2 else { return [] }
        var components = URLComponents(string: "https://api.inaturalist.org/v1/taxa/autocomplete")!
        components.queryItems = [
            URLQueryItem(name: "q", value: clean),
            URLQueryItem(name: "per_page", value: "30"),
        ]
        guard let url = components.url else { return [] }
        var request = URLRequest(url: url, timeoutInterval: 12)
        request.setValue("HikeJournal/iOS", forHTTPHeaderField: "User-Agent")
        let (data, response) = try await URLSession.shared.data(for: request)
        guard let response = response as? HTTPURLResponse, (200..<300).contains(response.statusCode) else {
            throw JournalStoreError.invalidResponse("Species search is unavailable.")
        }
        let root = try JSONSerialization.jsonObject(with: data) as? [String: Any]
        let rows = root?["results"] as? [[String: Any]] ?? []
        let acceptedRanks: Set<String> = ["species", "subspecies", "variety", "form", "hybrid"]
        return rows.compactMap { row in
            guard let taxonID = row["id"] as? Int64,
                  taxonID > 0,
                  let scientificName = row["name"] as? String,
                  !scientificName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return nil }
            let rank = (row["rank"] as? String ?? "").lowercased()
            guard acceptedRanks.contains(rank) else { return nil }
            let commonName = (row["preferred_common_name"] as? String)
                .flatMap { $0.isEmpty ? nil : $0 }
                ?? scientificName
            return FieldChecklistSpeciesSearchResult(
                taxonID: taxonID,
                commonName: commonName,
                scientificName: scientificName,
                rank: rank
            )
        }
    }

    @discardableResult
    func createFieldChecklist(title: String, kind: FieldChecklistKind) async -> FieldChecklist? {
        let cleanTitle = title.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleanTitle.isEmpty else { return nil }
        let checklist = FieldChecklist(
            id: UUID().uuidString.lowercased(),
            title: cleanTitle,
            kind: kind,
            revision: 1,
            entries: [],
            deletedAt: nil
        )
        guard await saveFieldChecklists(fieldChecklists + [checklist]) else { return nil }
        return fieldChecklists.first { $0.id == checklist.id }
    }

    @discardableResult
    func saveFieldChecklists(_ requested: [FieldChecklist]) async -> Bool {
        guard let context = await accountContext() else { return false }
        let previous = fieldChecklists
        let normalized = normalizeChecklistRevisions(previous: previous, requested: requested)
        do {
            let operations = checklistOperations(previous: previous, current: normalized)
            var pending = await cachedValue(
                [FieldChecklistOperation].self,
                database: context.database,
                namespace: Cache.fieldChecklists,
                key: "pending"
            ) ?? []
            pending.append(contentsOf: operations)
            fieldChecklists = normalized
            try await cache(normalized, database: context.database, namespace: Cache.fieldChecklists, key: "all", lifetime: 60 * 60 * 24 * 365 * 10)
            try await cache(pending, database: context.database, namespace: Cache.fieldChecklists, key: "pending", lifetime: 60 * 60 * 24 * 365 * 10)
            await syncFieldChecklistOperations(database: context.database)
            return true
        } catch {
            errorMessage = readable(error)
            return false
        }
    }

    private func syncFieldChecklistOperations(database: OfflineDatabase) async {
        guard !activeLoads.contains("field-checklists") else { return }
        activeLoads.insert("field-checklists")
        defer { activeLoads.remove("field-checklists") }
        let localBeforeSync = fieldChecklists
        do {
            var pending = await cachedValue(
                [FieldChecklistOperation].self,
                database: database,
                namespace: Cache.fieldChecklists,
                key: "pending"
            ) ?? []
            fieldChecklistPendingOperationCount = pending.count
            let submitted = pending
            var results: [FieldChecklistOperationResult] = []
            if !pending.isEmpty {
                results = try await api.syncFieldChecklists(pending).results
                let acknowledged = Set(results.map(\.operationID))
                pending.removeAll { acknowledged.contains($0.operationID) }
                try await cache(pending, database: database, namespace: Cache.fieldChecklists, key: "pending", lifetime: 60 * 60 * 24 * 365 * 10)
                fieldChecklistPendingOperationCount = pending.count
            }
            let snapshot = try await api.fieldChecklists()
            let remote = snapshot.checklists.compactMap { checklist -> FieldChecklist? in
                guard checklist.deletedAt == nil else { return nil }
                return FieldChecklist(
                    id: checklist.id,
                    title: checklist.title,
                    kind: checklist.kind,
                    revision: checklist.revision,
                    entries: checklist.entries.filter { $0.deletedAt == nil }.sorted {
                        ($0.position, $0.id) < ($1.position, $1.id)
                    },
                    deletedAt: nil
                )
            }
            let conflictedListIDs: Set<String> = Set(results.compactMap { result -> String? in
                guard result.status == "conflict",
                      let operation = submitted.first(where: { $0.operationID == result.operationID }),
                      operation.type == "rename_list" || operation.type == "put_entry" else { return nil }
                return operation.targetID ?? operation.entry?.checklistID
            })
            let conflictOperationIDs = Set(results.filter {
                ["conflict", "deleted", "missing_parent", "duplicate_reference"].contains($0.status)
            }.map(\.operationID))
            let staleLocalData = localBeforeSync.filter { checklist in
                results.contains { result in
                    guard conflictOperationIDs.contains(result.operationID),
                          let operation = submitted.first(where: { $0.operationID == result.operationID }) else { return false }
                    return operation.targetID == checklist.id || operation.entry?.checklistID == checklist.id
                }
            }
            if !staleLocalData.isEmpty {
                try await cache(staleLocalData, database: database, namespace: Cache.fieldChecklistConflict, key: "recovery", lifetime: 60 * 60 * 24 * 365 * 10)
            }
            let activeRemoteIDs = Set(remote.map(\.id))
            let offlineCopies = localBeforeSync.filter { checklist in
                conflictedListIDs.contains(checklist.id) && activeRemoteIDs.contains(checklist.id)
            }.map { checklist in
                FieldChecklist(
                    id: UUID().uuidString.lowercased(),
                    title: "\(checklist.title) · offline copy",
                    kind: checklist.kind,
                    revision: 1,
                    entries: checklist.entries.enumerated().map { index, entry in
                        FieldChecklistEntry(
                            id: UUID().uuidString.lowercased(),
                            checklistID: "",
                            referenceID: entry.referenceID,
                            name: entry.name,
                            scientificName: entry.scientificName,
                            taxonID: entry.taxonID,
                            position: index,
                            revision: 1,
                            deletedAt: nil
                        )
                    },
                    deletedAt: nil
                )
            }
            fieldChecklists = remote + offlineCopies.map { checklist in
                FieldChecklist(
                    id: checklist.id,
                    title: checklist.title,
                    kind: checklist.kind,
                    revision: checklist.revision,
                    entries: checklist.entries.map { entry in
                        FieldChecklistEntry(
                            id: entry.id,
                            checklistID: checklist.id,
                            referenceID: entry.referenceID,
                            name: entry.name,
                            scientificName: entry.scientificName,
                            taxonID: entry.taxonID,
                            position: entry.position,
                            revision: entry.revision,
                            deletedAt: nil
                        )
                    },
                    deletedAt: nil
                )
            }
            try await cache(fieldChecklists, database: database, namespace: Cache.fieldChecklists, key: "all", lifetime: 60 * 60 * 24 * 365 * 10)
            fieldChecklistLastSyncedAt = Date()
            try await cache(fieldChecklistLastSyncedAt!, database: database, namespace: Cache.fieldChecklists, key: "last-sync", lifetime: 60 * 60 * 24 * 365 * 10)
            if !offlineCopies.isEmpty {
                let moreOperations = checklistOperations(previous: remote, current: fieldChecklists)
                pending.append(contentsOf: moreOperations)
                try await cache(pending, database: database, namespace: Cache.fieldChecklists, key: "pending", lifetime: 60 * 60 * 24 * 365 * 10)
                fieldGuideStatusMessage = "A competing checklist title was kept as an offline copy. Review it when convenient."
            } else if !staleLocalData.isEmpty {
                fieldGuideStatusMessage = "A checklist changed or was removed on another device. Your phone's version is preserved for review."
            }
        } catch is CancellationError {
            return
        } catch {
            fieldChecklistPendingOperationCount = (await cachedValue(
                [FieldChecklistOperation].self,
                database: database,
                namespace: Cache.fieldChecklists,
                key: "pending"
            ) ?? []).count
            fieldGuideStatusMessage = "Checklist changes remain saved on this iPhone and will retry when connected."
            if fieldChecklists.isEmpty {
                if let cached = await cachedValue([FieldChecklist].self, database: database, namespace: Cache.fieldChecklists, key: "all") {
                    fieldChecklists = cached
                }
            }
        }
    }

    private func normalizeChecklistRevisions(
        previous: [FieldChecklist],
        requested: [FieldChecklist]
    ) -> [FieldChecklist] {
        let oldByID = Dictionary(uniqueKeysWithValues: previous.map { ($0.id, $0) })
        return requested.map { checklist in
            let old = oldByID[checklist.id]
            let oldEntries = Dictionary(uniqueKeysWithValues: (old?.entries ?? []).map { ($0.id, $0) })
            let entries = checklist.entries.enumerated().map { index, entry in
                let existing = oldEntries[entry.id]
                let changed = existing.map {
                    $0.referenceID != entry.referenceID || $0.name != entry.name ||
                        $0.scientificName != entry.scientificName || $0.taxonID != entry.taxonID
                } ?? true
                return FieldChecklistEntry(
                    id: entry.id.isEmpty ? UUID().uuidString.lowercased() : entry.id,
                    checklistID: checklist.id,
                    referenceID: entry.referenceID,
                    name: entry.name,
                    scientificName: entry.scientificName,
                    taxonID: entry.taxonID,
                    position: index,
                    revision: existing.map { changed ? $0.revision + 1 : $0.revision } ?? 1,
                    deletedAt: nil
                )
            }
            let changedTitle = old.map { $0.title != checklist.title } ?? false
            return FieldChecklist(
                id: checklist.id,
                title: checklist.title,
                kind: checklist.kind,
                revision: old.map { changedTitle ? $0.revision + 1 : $0.revision } ?? max(1, checklist.revision),
                entries: entries,
                deletedAt: nil
            )
        }
    }

    private func checklistOperations(
        previous: [FieldChecklist],
        current: [FieldChecklist]
    ) -> [FieldChecklistOperation] {
        var operations: [FieldChecklistOperation] = []
        let oldByID = Dictionary(uniqueKeysWithValues: previous.map { ($0.id, $0) })
        let currentByID = Dictionary(uniqueKeysWithValues: current.map { ($0.id, $0) })
        for checklist in current {
            guard let old = oldByID[checklist.id] else {
                operations.append(FieldChecklistOperation(
                    operationID: UUID().uuidString.lowercased(), type: "create_list", targetID: nil,
                    expectedRevision: nil, title: nil,
                    list: FieldChecklistCreatePayload(id: checklist.id, title: checklist.title, kind: checklist.kind),
                    entry: nil
                ))
                for entry in checklist.entries {
                    operations.append(checklistEntryOperation("put_entry", checklist.id, entry, expectedRevision: 0))
                }
                continue
            }
            if old.title != checklist.title {
                operations.append(FieldChecklistOperation(
                    operationID: UUID().uuidString.lowercased(), type: "rename_list", targetID: checklist.id,
                    expectedRevision: old.revision, title: checklist.title, list: nil, entry: nil
                ))
            }
            let oldEntries = Dictionary(uniqueKeysWithValues: old.entries.map { ($0.id, $0) })
            let currentEntries = Dictionary(uniqueKeysWithValues: checklist.entries.map { ($0.id, $0) })
            for entry in old.entries where currentEntries[entry.id] == nil {
                operations.append(checklistEntryOperation("delete_entry", checklist.id, entry, expectedRevision: entry.revision))
            }
            for entry in checklist.entries {
                guard let oldEntry = oldEntries[entry.id] else {
                    operations.append(checklistEntryOperation("put_entry", checklist.id, entry, expectedRevision: 0))
                    continue
                }
                if oldEntry.referenceID != entry.referenceID || oldEntry.name != entry.name || oldEntry.taxonID != entry.taxonID {
                    operations.append(checklistEntryOperation("put_entry", checklist.id, entry, expectedRevision: oldEntry.revision))
                }
            }
        }
        for checklist in previous where currentByID[checklist.id] == nil {
            operations.append(FieldChecklistOperation(
                operationID: UUID().uuidString.lowercased(), type: "delete_list", targetID: checklist.id,
                expectedRevision: checklist.revision, title: nil, list: nil, entry: nil
            ))
        }
        return operations
    }

    private func checklistEntryOperation(
        _ type: String,
        _ checklistID: String,
        _ entry: FieldChecklistEntry,
        expectedRevision: Int64
    ) -> FieldChecklistOperation {
        FieldChecklistOperation(
            operationID: UUID().uuidString.lowercased(),
            type: type,
            targetID: nil,
            expectedRevision: expectedRevision,
            title: nil,
            list: nil,
            entry: FieldChecklistEntryPayload(
                id: entry.id,
                checklistID: checklistID,
                referenceID: entry.referenceID,
                name: entry.name,
                scientificName: entry.scientificName,
                taxonID: entry.taxonID,
                position: entry.position
            )
        )
    }

    func searchDiscoveryAreas(_ query: String) async {
        let clean = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard clean.count >= 2 else {
            discoveryAreas = []
            return
        }
        do {
            discoveryAreas = try await api.discoveryAreas(query: clean)
        } catch is CancellationError {
            return
        } catch {
            errorMessage = readable(error)
        }
    }

    func discoverNearbySpecies(
        areaID: String?,
        date: String,
        radiusKM: Int,
        iconicTaxa: [String],
        latitude: Double? = nil,
        longitude: Double? = nil,
        limit: Int = 50
    ) async {
        do {
            nearbySpecies = try await api.nearbySpecies(
                areaID: areaID,
                date: date,
                radiusKM: radiusKM,
                iconicTaxa: iconicTaxa,
                latitude: latitude,
                longitude: longitude,
                limit: limit
            )
        } catch is CancellationError {
            return
        } catch {
            errorMessage = readable(error)
        }
    }

    func nearbySightings(nearby: NearbySpecies, taxonID: Int64) async throws -> QuestSightingsMap {
        try await api.nearbySightings(nearby: nearby, taxonID: taxonID)
    }

    func questSightings(questID: String, taxonID: Int64) async throws -> QuestSightingsMap {
        try await api.questSightings(questID: questID, taxonID: taxonID)
    }

    @discardableResult
    func createQuest(_ draft: SpeciesQuestDraft, focusTaxonIDs: [Int64] = []) async -> FieldQuest? {
        do {
            var created = try await api.createQuest(draft)
            let normalizedFocusTaxonIDs = normalizeQuestFocusTaxonIDs(
                focusTaxonIDs,
                availableTaxa: created.taxa
            )
            if !normalizedFocusTaxonIDs.isEmpty {
                created = try await api.updateQuest(
                    id: created.id,
                    update: SpeciesQuestUpdate(
                        title: nil,
                        status: nil,
                        linkedHikeID: nil,
                        setLinkedHike: false,
                        focusTaxonIDs: normalizedFocusTaxonIDs
                    )
                )
            }
            quests.removeAll { $0.id == created.id }
            quests.insert(created, at: 0)
            await cacheVisibleQuests()
            return created
        } catch {
            errorMessage = readable(error)
            return nil
        }
    }

    @discardableResult
    func updateQuest(id: String, update: SpeciesQuestUpdate) async -> FieldQuest? {
        do {
            let value = try await api.updateQuest(id: id, update: update)
            quests = quests.map { $0.id == id ? value : $0 }
            await cacheVisibleQuests()
            return value
        } catch {
            errorMessage = readable(error)
            return nil
        }
    }

    func deleteQuest(id: String) async -> Bool {
        do {
            try await api.deleteQuest(id: id)
            quests.removeAll { $0.id == id }
            await cacheVisibleQuests()
            return true
        } catch {
            errorMessage = readable(error)
            return false
        }
    }

    func loadReviewAndPublishing() async {
        guard let context = await accountContext() else { return }
        let cachedReview: [ReviewItem]? = await cachedValue(
            [ReviewItem].self,
            database: context.database,
            namespace: Cache.review,
            key: "all"
        )
        let cachedPublishing: PublishQueue? = await cachedValue(
            PublishQueue.self,
            database: context.database,
            namespace: Cache.publishing,
            key: "all"
        )
        let cachedReviewBatch: ReviewBatchStatus? = await cachedValue(
            ReviewBatchStatus.self,
            database: context.database,
            namespace: Cache.reviewBatch,
            key: "active"
        )
        let cachedPublishBatch: PublishBatchStatus? = await cachedValue(
            PublishBatchStatus.self,
            database: context.database,
            namespace: Cache.publishBatch,
            key: "active"
        )
        if let cachedReview { reviewItems = cachedReview }
        if let cachedPublishing { publishQueue = cachedPublishing }
        if let cachedReviewBatch { reviewBatchStatus = cachedReviewBatch }
        if let cachedPublishBatch { publishBatchStatus = cachedPublishBatch }
        do {
            async let reviewRequest = api.reviewQueue()
            async let publishingRequest = api.publishQueue()
            let (review, publishing) = try await (reviewRequest, publishingRequest)
            reviewItems = review
            publishQueue = publishing
            try await cache(review, database: context.database, namespace: Cache.review, key: "all", lifetime: 2 * 60)
            try await cache(publishing, database: context.database, namespace: Cache.publishing, key: "all", lifetime: 2 * 60)
        } catch {
            if cachedReview == nil && cachedPublishing == nil { errorMessage = readable(error) }
        }
        if let cachedReviewBatch, !Self.batchFinished(cachedReviewBatch.state) {
            Task { @MainActor [weak self] in await self?.resumeReviewBatch(cachedReviewBatch) }
        }
        if let cachedPublishBatch, !Self.batchFinished(cachedPublishBatch.state) {
            Task { @MainActor [weak self] in await self?.resumePublishBatch(cachedPublishBatch) }
        }
    }

    @discardableResult
    func startReviewBatchRecommendations(groups plannedGroups: [[String]]? = nil) async -> Bool {
        guard !isReviewBatchWorking else { return false }
        let waiting = reviewItems.filter { $0.candidates.isEmpty }
        let waitingIDs = Set(waiting.map(\.id))
        let groups = (plannedGroups ?? buildReviewPhotoGroups(waiting).map(\.photoIds))
            .map { group in
                var seen = Set<String>()
                return group.filter { waitingIDs.contains($0) && seen.insert($0).inserted }
            }
            .filter { !$0.isEmpty }
        guard !groups.isEmpty else {
            errorMessage = "Every photo in this review queue already has a suggestion."
            return false
        }
        guard groups.count <= REVIEW_BATCH_MAX_GROUPS_PER_JOB else {
            errorMessage = "Choose fewer than \(REVIEW_BATCH_MAX_GROUPS_PER_JOB) identification groups at a time."
            return false
        }
        isReviewBatchWorking = true
        errorMessage = nil
        let existingSpecies = species
        defer { isReviewBatchWorking = false }
        do {
            let initial = try await api.startReviewBatch(
                groups: groups,
                clientRequestID: UUID().uuidString.lowercased()
            )
            reviewBatchStatus = initial
            await persistReviewBatch(initial)
            let completed = try await pollReviewBatch(initial)
            reviewBatchStatus = completed
            await persistReviewBatch(completed)
            guard completed.state == "completed" else {
                throw JournalStoreError.invalidResponse(
                    completed.error ?? "Species recommendations could not complete."
                )
            }
            pendingCelebration = buildReviewBatchCelebration(
                status: completed,
                existingSpecies: existingSpecies
            )
            await refreshReviewQueue()
            return true
        } catch is CancellationError {
            return false
        } catch {
            errorMessage = readable(error)
            return false
        }
    }

    @discardableResult
    func cancelReviewBatch() async -> Bool {
        guard let status = reviewBatchStatus, isReviewBatchWorking else { return false }
        do {
            let cancelled = try await api.cancelReviewBatch(jobID: status.jobId)
            reviewBatchStatus = cancelled
            await persistReviewBatch(cancelled)
            return true
        } catch {
            errorMessage = readable(error)
            return false
        }
    }

    @discardableResult
    func startPublishBatch(options: PublishOptions) async -> Bool {
        guard !isPublishBatchWorking else { return false }
        guard publishQueue?.connected == true else {
            errorMessage = "Connect iNaturalist before publishing."
            return false
        }
        let ready = publishQueue?.items.filter { $0.state == "ready" } ?? []
        let groups = buildPublishObservationGroups(ready).flatMap { group in
            stride(from: 0, to: group.observationIds.count, by: GROUPED_PUBLISH_MAX_PHOTOS).map { start in
                Array(group.observationIds[start..<min(start + GROUPED_PUBLISH_MAX_PHOTOS, group.observationIds.count)])
            }
        }
        guard !groups.isEmpty else {
            errorMessage = "There are no confirmed observations waiting to publish."
            return false
        }
        guard groups.count <= 50 else {
            errorMessage = "Choose fewer than 50 publishing groups at a time."
            return false
        }
        isPublishBatchWorking = true
        errorMessage = nil
        defer { isPublishBatchWorking = false }
        do {
            let initial = try await api.startPublishBatch(
                groups: groups,
                options: options,
                clientRequestID: UUID().uuidString.lowercased()
            )
            publishBatchStatus = initial
            await persistPublishBatch(initial)
            let completed = try await pollPublishBatch(initial)
            publishBatchStatus = completed
            await persistPublishBatch(completed)
            guard completed.state == "completed" else {
                throw JournalStoreError.invalidResponse(
                    completed.error ?? completed.errors.first ?? "iNaturalist publishing could not complete."
                )
            }
            await refreshPublishQueue()
            return true
        } catch is CancellationError {
            return false
        } catch {
            errorMessage = readable(error)
            return false
        }
    }

    @discardableResult
    func cancelPublishBatch() async -> Bool {
        guard let status = publishBatchStatus, isPublishBatchWorking else { return false }
        do {
            let cancelled = try await api.cancelPublishBatch(jobID: status.jobId)
            publishBatchStatus = cancelled
            await persistPublishBatch(cancelled)
            return true
        } catch {
            errorMessage = readable(error)
            return false
        }
    }

    private func resumeReviewBatch(_ saved: ReviewBatchStatus) async {
        guard !isReviewBatchWorking else { return }
        isReviewBatchWorking = true
        defer { isReviewBatchWorking = false }
        do {
            let completed = try await pollReviewBatch(saved)
            reviewBatchStatus = completed
            await persistReviewBatch(completed)
            if completed.state == "completed" {
                pendingCelebration = buildReviewBatchCelebration(
                    status: completed,
                    existingSpecies: species
                )
                await refreshReviewQueue()
            } else {
                errorMessage = completed.error ?? "Species recommendations need attention."
            }
        } catch is CancellationError {
            return
        } catch {
            errorMessage = readable(error)
        }
    }

    private func resumePublishBatch(_ saved: PublishBatchStatus) async {
        guard !isPublishBatchWorking else { return }
        isPublishBatchWorking = true
        defer { isPublishBatchWorking = false }
        do {
            let completed = try await pollPublishBatch(saved)
            publishBatchStatus = completed
            await persistPublishBatch(completed)
            if completed.state == "completed" {
                await refreshPublishQueue()
            } else {
                errorMessage = completed.error ?? completed.errors.first ?? "Publishing needs attention."
            }
        } catch is CancellationError {
            return
        } catch {
            errorMessage = readable(error)
        }
    }

    private func pollReviewBatch(_ initial: ReviewBatchStatus) async throws -> ReviewBatchStatus {
        var status = initial
        for _ in 0..<600 {
            if Self.batchFinished(status.state) { return status }
            try await Task.sleep(for: .milliseconds(1_500))
            status = try await api.reviewBatchStatus(jobID: status.jobId)
            reviewBatchStatus = status
            await persistReviewBatch(status)
        }
        throw JournalStoreError.invalidResponse("Species identification is still running. Return to Review to resume its status check.")
    }

    private func pollPublishBatch(_ initial: PublishBatchStatus) async throws -> PublishBatchStatus {
        var status = initial
        for _ in 0..<600 {
            if Self.batchFinished(status.state) { return status }
            try await Task.sleep(for: .milliseconds(1_500))
            status = try await api.publishBatchStatus(jobID: status.jobId)
            publishBatchStatus = status
            await persistPublishBatch(status)
        }
        throw JournalStoreError.invalidResponse("Publishing is still running. Return to iNaturalist to resume its status check.")
    }

    private func refreshReviewQueue() async {
        guard let context = await accountContext() else { return }
        do {
            let value = try await api.reviewQueue()
            reviewItems = value
            try await cache(value, database: context.database, namespace: Cache.review, key: "all", lifetime: 2 * 60)
        } catch {
            errorMessage = readable(error)
        }
    }

    private func refreshPublishQueue() async {
        guard let context = await accountContext() else { return }
        do {
            let value = try await api.publishQueue()
            publishQueue = value
            try await cache(value, database: context.database, namespace: Cache.publishing, key: "all", lifetime: 2 * 60)
        } catch {
            errorMessage = readable(error)
        }
    }

    private func persistReviewBatch(_ status: ReviewBatchStatus) async {
        guard let context = await accountContext() else { return }
        try? await cache(status, database: context.database, namespace: Cache.reviewBatch, key: "active", lifetime: 7 * 24 * 60 * 60)
    }

    private func persistPublishBatch(_ status: PublishBatchStatus) async {
        guard let context = await accountContext() else { return }
        try? await cache(status, database: context.database, namespace: Cache.publishBatch, key: "active", lifetime: 7 * 24 * 60 * 60)
    }

    private static func batchFinished(_ state: String) -> Bool {
        ["completed", "failed", "cancelled"].contains(state.lowercased())
    }

    @discardableResult
    func requestReviewRecommendation(photoID: String) async -> ReviewItem? {
        do {
            let item = try await api.requestReviewRecommendation(photoID: photoID)
            if let index = reviewItems.firstIndex(where: { $0.id == item.id || $0.photo.id == photoID }) {
                reviewItems[index] = item
            } else {
                reviewItems.insert(item, at: 0)
            }
            return item
        } catch is CancellationError {
            return nil
        } catch {
            errorMessage = readable(error)
            return nil
        }
    }

    @discardableResult
    func identifyPhotoWithINaturalist(photoID: String, hikeID: String) async -> ReviewItem? {
        let queued = details[hikeID]?.photos.first { $0.id == photoID }?.processingStatus == "in_review"
        if !queued {
            guard await queueSpeciesReview(photoID: photoID, hikeID: hikeID, queued: true) else {
                return nil
            }
        }
        return await requestReviewRecommendation(photoID: photoID)
    }

    @discardableResult
    func decideReview(
        photoID: String,
        observationID: String?,
        action: String,
        candidate: ReviewCandidate? = nil
    ) async -> Bool {
        let reviewedItem = reviewItems.first { $0.photo.id == photoID || $0.id == photoID }
        let existingSpecies = species
        do {
            let response = try await api.decideReview(
                photoID: photoID,
                observationID: observationID,
                action: action,
                candidate: candidate
            )
            guard response.ok else { return false }
            if action == "confirm" {
                reviewItems.removeAll { $0.photo.id == photoID || $0.id == photoID }
            } else if action == "reject",
                      let index = reviewItems.firstIndex(where: { $0.photo.id == photoID || $0.id == photoID }) {
                let current = reviewItems[index]
                reviewItems[index] = ReviewItem(
                    id: current.id,
                    photo: current.photo,
                    hikeId: current.hikeId,
                    hikeTitle: current.hikeTitle,
                    hikeDate: current.hikeDate,
                    locationName: current.locationName,
                    state: "waiting",
                    observationId: nil,
                    candidates: []
                )
            } else if action != "reject" {
                reviewItems.removeAll { $0.photo.id == photoID || $0.id == photoID }
            }
            if action == "confirm", let candidate, let reviewedItem {
                pendingCelebration = buildConfirmedSpeciesCelebration(
                    candidate: candidate,
                    photo: reviewedItem.photo,
                    observedOn: reviewedItem.photo.takenAt ?? reviewedItem.photo.createdAt,
                    existingSpecies: existingSpecies
                )
            }
            if action == "reject" {
                await refreshReviewQueue()
            } else {
                await refreshFieldGuide()
            }
            return true
        } catch {
            errorMessage = readable(error)
            return false
        }
    }

    @discardableResult
    func publishObservation(id: String, options: PublishOptions) async -> PublishItem? {
        do {
            let item = try await api.publishObservation(id: id, options: options)
            if var queue = publishQueue {
                let items = queue.items.map { $0.id == item.id ? item : $0 }
                queue = PublishQueue(
                    connected: queue.connected,
                    readyCount: max(0, queue.readyCount - (item.state == "posted" ? 1 : 0)),
                    needsAttentionCount: queue.needsAttentionCount,
                    postedCount: queue.postedCount + (item.state == "posted" ? 1 : 0),
                    items: items
                )
                publishQueue = queue
            }
            return item
        } catch is CancellationError {
            return nil
        } catch {
            errorMessage = readable(error)
            return nil
        }
    }

    func inaturalistAuthorizationURL() async throws -> URL {
        try await api.inaturalistAuthorizationURL()
    }

    func speciesDetail(key: String) async throws -> SpeciesRecord {
        guard let context = await accountContext() else { throw APIClientError.sessionRequired }
        if let cached: SpeciesRecord = await cachedValue(
            SpeciesRecord.self,
            database: context.database,
            namespace: Cache.speciesDetail,
            key: key
        ), let resource = try? await context.database.cachedResource(
            namespace: Cache.speciesDetail,
            key: key
        ), resource.isFresh(at: Date()) {
            return cached
        }
        do {
            let value = try await api.speciesDetail(key: key)
            try await cache(value, database: context.database, namespace: Cache.speciesDetail, key: key, lifetime: 24 * 60 * 60)
            return value
        } catch {
            if let cached: SpeciesRecord = await cachedValue(
                SpeciesRecord.self,
                database: context.database,
                namespace: Cache.speciesDetail,
                key: key
            ) { return cached }
            throw error
        }
    }

    func placeProfile(
        id: String,
        riverDays: Int = 7,
        followedGaugeIDs: [String] = [],
        force: Bool = false
    ) async throws -> LoadResult<PlaceProfile> {
        guard authentication.entitlement?.allows("place_profiles") != false else {
            throw JournalStoreError.plusRequired("Place Profiles")
        }
        guard let context = await accountContext() else { throw APIClientError.sessionRequired }
        let featureAPI = api
        let normalizedRiverDays = riverDays >= 30 ? 30 : 7
        let normalizedGaugeIDs = Array(
            Set(followedGaugeIDs.map { $0.trimmingCharacters(in: .whitespacesAndNewlines).uppercased() })
        ).filter { !$0.isEmpty }.sorted()
        let cacheKey = "\(id)|\(normalizedRiverDays)|\(normalizedGaugeIDs.joined(separator: ","))"
        let cached: PlaceProfile? = await cachedValue(
            PlaceProfile.self,
            database: context.database,
            namespace: Cache.placeProfile,
            key: cacheKey
        )
        let localVisits = hikes.filter { hike in
            !hike.isStandalone && hike.primaryLocationId == id
        }
        let localLatestVisit = localVisits.map(\.hikeDate).max()
        let cachedNeedsRefresh = cached?.name.trimmingCharacters(in: .whitespacesAndNewlines)
            .caseInsensitiveCompare("Unknown place") == .orderedSame
            || (cached.map { $0.outingCount < localVisits.count } ?? false)
            || (localLatestVisit.map { (cached?.latestVisit ?? "") < $0 } ?? false)
        if !force,
           let cached,
           !cachedNeedsRefresh,
           let resource = try? await context.database.cachedResource(namespace: Cache.placeProfile, key: cacheKey),
           resource.isFresh(at: Date()) {
            do {
                let conditions = try await withTimeout(.seconds(8)) {
                    try await featureAPI.placeConditions(
                        id: id,
                        riverDays: normalizedRiverDays,
                        followedGaugeIDs: normalizedGaugeIDs
                    )
                }
                let value = cached.withConditions(conditions)
                try await cache(value, database: context.database, namespace: Cache.placeProfile, key: cacheKey, lifetime: 15 * 60)
                return LoadResult(value: value, fromCache: false)
            } catch {
                return LoadResult(value: cached, fromCache: true)
            }
        }
        do {
            async let profileRequest = featureAPI.placeProfile(id: id)
            async let conditionsRequest = withTimeout(.seconds(8)) {
                try await featureAPI.placeConditions(
                    id: id,
                    riverDays: normalizedRiverDays,
                    followedGaugeIDs: normalizedGaugeIDs
                )
            }
            let base = try await profileRequest
            let conditions = try? await conditionsRequest
            let value = conditions.map(base.withConditions) ?? base
            try await cache(value, database: context.database, namespace: Cache.placeProfile, key: cacheKey, lifetime: 15 * 60)
            return LoadResult(value: value, fromCache: false)
        } catch {
            if let cached { return LoadResult(value: cached, fromCache: true) }
            throw error
        }
    }

    func botanicalAtlas(
        placeID: String,
        year: Int?,
        month: Int?,
        taxonID: Int64? = nil,
        phenophase: String? = nil,
        ecologyStatus: String? = nil,
        offset: Int = 0,
        force: Bool = false
    ) async throws -> LoadResult<BotanicalAtlasSnapshot> {
        guard let context = await accountContext() else { throw APIClientError.sessionRequired }
        let key = "\(placeID)|\(year.map(String.init) ?? "all")|\(month.map(String.init) ?? "all")|\(taxonID.map(String.init) ?? "all")|\(phenophase ?? "all")|\(ecologyStatus ?? "all")|\(offset)"
        let cached: BotanicalAtlasSnapshot? = await cachedValue(
            BotanicalAtlasSnapshot.self,
            database: context.database,
            namespace: Cache.botanicalAtlas,
            key: key
        )
        if !force, let cached,
           let resource = try? await context.database.cachedResource(namespace: Cache.botanicalAtlas, key: key),
           resource.isFresh(at: Date()) {
            return LoadResult(value: cached, fromCache: true)
        }
        do {
            let value = try await api.botanicalAtlas(
                placeID: placeID,
                year: year,
                month: month,
                taxonID: taxonID,
                phenophase: phenophase,
                ecologyStatus: ecologyStatus,
                offset: offset,
                limit: 100
            )
            try await cache(value, database: context.database, namespace: Cache.botanicalAtlas, key: key, lifetime: 60 * 60)
            return LoadResult(value: value, fromCache: false)
        } catch {
            if let cached { return LoadResult(value: cached, fromCache: true) }
            throw error
        }
    }

    func personalCoverage(hikeID: String, force: Bool = false) async throws -> LoadResult<PersonalCoverage> {
        guard let context = await accountContext() else { throw APIClientError.sessionRequired }
        let cached: PersonalCoverage? = await cachedValue(
            PersonalCoverage.self,
            database: context.database,
            namespace: Cache.personalCoverage,
            key: hikeID
        )
        if !force, let cached,
           let resource = try? await context.database.cachedResource(namespace: Cache.personalCoverage, key: hikeID),
           resource.isFresh(at: Date()) {
            return LoadResult(value: cached, fromCache: true)
        }
        do {
            let value = try await api.personalCoverage(hikeID: hikeID)
            try await cache(value, database: context.database, namespace: Cache.personalCoverage, key: hikeID, lifetime: 60 * 60)
            return LoadResult(value: value, fromCache: false)
        } catch {
            if let cached { return LoadResult(value: cached, fromCache: true) }
            throw error
        }
    }

    func fieldBriefing(
        locationID: String,
        date: String,
        iconicTaxa: [String],
        force: Bool = false
    ) async throws -> LoadResult<FieldBriefing> {
        guard authentication.entitlement?.allows("field_briefing") != false else {
            throw JournalStoreError.plusRequired("Field Briefing")
        }
        guard let context = await accountContext() else { throw APIClientError.sessionRequired }
        let key = [locationID, date, iconicTaxa.sorted().joined(separator: ",")].joined(separator: "|")
        let cached: FieldBriefing? = await cachedValue(
            FieldBriefing.self,
            database: context.database,
            namespace: Cache.briefing,
            key: key
        )
        if !force,
           let cached,
           let resource = try? await context.database.cachedResource(namespace: Cache.briefing, key: key),
           resource.isFresh(at: Date()) {
            return LoadResult(value: cached, fromCache: true)
        }
        do {
            let value = try await api.fieldBriefing(locationID: locationID, date: date, iconicTaxa: iconicTaxa)
            try await cache(value, database: context.database, namespace: Cache.briefing, key: key, lifetime: 6 * 60 * 60)
            return LoadResult(value: value, fromCache: false)
        } catch {
            if let cached { return LoadResult(value: cached, fromCache: true) }
            throw error
        }
    }

    func briefingSightings(
        briefing: FieldBriefing,
        item: BriefingItem
    ) async throws -> QuestSightingsMap {
        guard let taxonID = item.taxonId else {
            throw JournalStoreError.invalidResponse("This field note has no mapped taxon.")
        }
        let allItems = briefing.sections.flatMap(\.items)
        let nearby = NearbySpecies(
            areaId: briefing.areaId,
            areaName: briefing.areaName,
            latitude: briefing.latitude,
            longitude: briefing.longitude,
            radiusKm: briefing.radiusKm,
            targetDate: briefing.targetDate,
            periodLabel: briefing.periodLabel,
            iconicTaxon: nil,
            resultLimit: max(1, allItems.count),
            dataDensity: "normal",
            dataDensityMessage: "",
            sourceGuidance: defaultReportingFrequencyGuidance,
            fromCache: false,
            progress: DiscoveryProgress(),
            taxa: allItems.map { $0.toDiscoveryTaxon() }
        )
        return try await api.nearbySightings(nearby: nearby, taxonID: taxonID)
    }

    func comparison(hikeID: String, otherHikeID: String) async throws -> LoadResult<HikeComparison> {
        guard let context = await accountContext() else { throw APIClientError.sessionRequired }
        let key = [hikeID, otherHikeID].sorted().joined(separator: "|")
        let cached: HikeComparison? = await cachedValue(
            HikeComparison.self,
            database: context.database,
            namespace: Cache.comparison,
            key: key
        )
        do {
            let value = try await api.comparison(hikeID: hikeID, otherHikeID: otherHikeID)
            try await cache(value, database: context.database, namespace: Cache.comparison, key: key, lifetime: 24 * 60 * 60)
            return LoadResult(value: value, fromCache: false)
        } catch {
            if let cached { return LoadResult(value: cached, fromCache: true) }
            throw error
        }
    }

    @discardableResult
    func createHike(_ draft: HikeDraft) async -> String? {
        guard quotaAllowsNewHike else {
            errorMessage = "Your Free cloud journal is full. Delete a cloud hike or choose Plus to add another."
            return nil
        }
        guard let context = await accountContext() else { return nil }
        let hikeID = UUID().uuidString.lowercased()
        let previousHikes = hikes
        do {
            let data = try HikeJournalDomainJSON.encode(draft)
            let timestamp = Date()
            try await context.database.upsertOperation(
                PendingOperation(
                    id: UUID().uuidString.lowercased(),
                    kind: .createHike,
                    entityID: hikeID,
                    payload: data,
                    createdAt: timestamp,
                    updatedAt: timestamp
                )
            )
            let local = Hike.localDraft(id: hikeID, draft: draft)
            hikes.removeAll { $0.id == hikeID }
            hikes.insert(local, at: 0)
            details[hikeID] = local
            pendingCelebration = buildHikeMilestoneCelebration(
                previousHikes: previousHikes,
                updatedHikes: hikes,
                savedHike: local
            )
            await persistVisibleHikes(database: context.database)
            await sync?.workWasQueued()
            return hikeID
        } catch {
            errorMessage = readable(error)
            return nil
        }
    }

    func updateHike(id: String, draft: HikeDraft) async -> Bool {
        guard let context = await accountContext() else { return false }
        do {
            let data = try HikeJournalDomainJSON.encode(draft)
            let timestamp = Date()
            try await context.database.upsertOperation(
                PendingOperation(
                    id: UUID().uuidString.lowercased(),
                    kind: .updateHike,
                    entityID: id,
                    payload: data,
                    createdAt: timestamp,
                    updatedAt: timestamp
                )
            )
            hikes = hikes.map { $0.id == id ? $0.withDraft(draft) : $0 }
            if let detail = details[id] { details[id] = detail.withDraft(draft) }
            await persistVisibleHikes(database: context.database)
            await sync?.workWasQueued()
            return true
        } catch {
            errorMessage = readable(error)
            return false
        }
    }

    func setArchived(id: String, archived: Bool) async -> Bool {
        guard let context = await accountContext() else { return false }
        do {
            let payload = try JSONSerialization.data(
                withJSONObject: ["is_archived": archived],
                options: [.sortedKeys]
            )
            let timestamp = Date()
            try await context.database.deleteReplaceableOperation(kind: .archiveHike, entityID: id)
            try await context.database.upsertOperation(
                PendingOperation(
                    id: UUID().uuidString.lowercased(),
                    kind: .archiveHike,
                    entityID: id,
                    payload: payload,
                    createdAt: timestamp,
                    updatedAt: timestamp
                )
            )
            hikes = hikes.map { $0.id == id ? $0.withArchived(archived) : $0 }
            if let detail = details[id] { details[id] = detail.withArchived(archived) }
            await persistVisibleHikes(database: context.database)
            await sync?.workWasQueued()
            return true
        } catch {
            errorMessage = readable(error)
            return false
        }
    }

    func deleteHike(id: String) async -> Bool {
        guard let context = await accountContext() else { return false }
        do {
            let timestamp = Date()
            try await context.database.upsertOperation(
                PendingOperation(
                    id: UUID().uuidString.lowercased(),
                    kind: .deleteHike,
                    entityID: id,
                    createdAt: timestamp,
                    updatedAt: timestamp
                )
            )
            hikes.removeAll { $0.id == id }
            details[id] = nil
            await persistVisibleHikes(database: context.database)
            await sync?.workWasQueued()
            return true
        } catch {
            errorMessage = readable(error)
            return false
        }
    }

    func queuePhotoAction(
        kind: PendingOperationKind,
        photoID: String,
        hikeID: String,
        payload: [String: Any] = [:]
    ) async -> Bool {
        guard let context = await accountContext() else { return false }
        do {
            let body = try JSONSerialization.data(withJSONObject: payload, options: [.sortedKeys])
            let timestamp = Date()
            try await context.database.upsertOperation(
                PendingOperation(
                    id: UUID().uuidString.lowercased(),
                    kind: kind,
                    entityID: kind == .setHikeCover ? hikeID : photoID,
                    parentID: kind == .setHikeCover ? nil : hikeID,
                    payload: body,
                    createdAt: timestamp,
                    updatedAt: timestamp
                )
            )
            if kind == .updateCaption, let caption = payload["caption"] as? String,
               let detail = details[hikeID] {
                details[hikeID] = detail.withPhotoCaption(photoID: photoID, caption: caption)
            } else if kind == .deletePhoto, let detail = details[hikeID] {
                details[hikeID] = detail.withoutPhoto(id: photoID)
            } else if kind == .setHikeCover {
                let selected = payload["photo_id"] as? String
                if let detail = details[hikeID] { details[hikeID] = detail.withCoverPhoto(id: selected) }
            }
            await sync?.workWasQueued(prioritizedPhotoID: photoID)
            return true
        } catch {
            errorMessage = readable(error)
            return false
        }
    }

    func queueRouteImport(fileURL: URL, hikeID: String) async -> Bool {
        guard let context = await accountContext(), let offlineStores else { return false }
        let accessed = fileURL.startAccessingSecurityScopedResource()
        defer { if accessed { fileURL.stopAccessingSecurityScopedResource() } }

        var destination: URL?
        do {
            let values = try fileURL.resourceValues(forKeys: [.isRegularFileKey, .fileSizeKey])
            guard values.isRegularFile == true else {
                throw JournalStoreError.invalidResponse("Choose a TCX route file.")
            }
            let size = values.fileSize ?? 0
            guard size > 0, size <= 30 * 1_024 * 1_024 else {
                throw JournalStoreError.invalidResponse("TCX files must be between 1 byte and 30 MB.")
            }
            let lowerName = fileURL.lastPathComponent.lowercased()
            guard lowerName.hasSuffix(".tcx") || lowerName.hasSuffix(".tcx.txt") || lowerName.hasSuffix(".xml") else {
                throw JournalStoreError.invalidResponse("Choose a .tcx or .xml route file.")
            }

            let routeDirectory = try await offlineStores.routesDirectory(canonicalUserID: context.userID)
            let suffix = fileURL.pathExtension.lowercased() == "xml" ? "xml" : "tcx"
            let ownedURL = routeDirectory.appendingPathComponent(
                "import-\(UUID().uuidString.lowercased()).\(suffix)",
                isDirectory: false
            )
            try FileManager.default.copyItem(at: fileURL, to: ownedURL)
            destination = ownedURL
            try FileManager.default.setAttributes(
                [.protectionKey: FileProtectionType.completeUntilFirstUserAuthentication],
                ofItemAtPath: ownedURL.path
            )
            var resourceValues = URLResourceValues()
            resourceValues.isExcludedFromBackup = true
            var mutableURL = ownedURL
            try mutableURL.setResourceValues(resourceValues)

            let timestamp = Date()
            let entityID = "route-import:\(hikeID)"
            try await context.database.deleteReplaceableOperation(kind: .uploadRoute, entityID: entityID)
            try await context.database.upsertOperation(
                PendingOperation(
                    id: UUID().uuidString.lowercased(),
                    kind: .uploadRoute,
                    entityID: entityID,
                    parentID: hikeID,
                    payload: try JSONSerialization.data(
                        withJSONObject: ["source_type": "hikejournal_ios_gps"],
                        options: [.sortedKeys]
                    ),
                    localFilePath: ownedURL.path,
                    contentType: "application/vnd.garmin.tcx+xml",
                    fileName: fileURL.lastPathComponent,
                    createdAt: timestamp,
                    updatedAt: timestamp
                )
            )
            await sync?.workWasQueued()
            return true
        } catch {
            if let destination { try? FileManager.default.removeItem(at: destination) }
            errorMessage = readable(error)
            return false
        }
    }

    func queueSpeciesReview(photoID: String, hikeID: String, queued: Bool) async -> Bool {
        guard let context = await accountContext() else { return false }
        do {
            let timestamp = Date()
            try await context.database.deleteReplaceableOperation(kind: .queueSpeciesReview, entityID: photoID)
            try await context.database.upsertOperation(
                PendingOperation(
                    id: UUID().uuidString.lowercased(),
                    kind: .queueSpeciesReview,
                    entityID: photoID,
                    parentID: hikeID,
                    payload: try JSONSerialization.data(
                        withJSONObject: ["queued": queued],
                        options: [.sortedKeys]
                    ),
                    createdAt: timestamp,
                    updatedAt: timestamp
                )
            )
            if let detail = details[hikeID] {
                details[hikeID] = detail.withPhotoProcessingStatus(
                    photoID: photoID,
                    status: queued ? "in_review" : "ready"
                )
            }
            if !queued {
                reviewItems.removeAll { $0.photo.id == photoID || $0.id == photoID }
                try await cache(reviewItems, database: context.database, namespace: Cache.review, key: "all", lifetime: 2 * 60)
            }
            await sync?.workWasQueued(prioritizedPhotoID: photoID)
            return true
        } catch {
            errorMessage = readable(error)
            return false
        }
    }

    func assignKnownSpecies(photoID: String, hikeID: String, species record: SpeciesRecord) async -> Bool {
        let rediscovery = details[hikeID]?.photos
            .first(where: { $0.id == photoID })
            .flatMap { buildKnownSpeciesRediscoveryCelebration(species: record, photo: $0) }
        let saved = await queueSpeciesTag(
            photoID: photoID,
            hikeID: hikeID,
            payload: [
                "taxon_id": record.taxonId ?? NSNull(),
                "common_name": record.commonName,
                "scientific_name": record.scientificName,
            ],
            localPhoto: { $0.withKnownSpecies(record) }
        )
        if saved { pendingCelebration = rediscovery }
        return saved
    }

    func assignCustomSpecies(
        photoID: String,
        hikeID: String,
        commonName: String,
        scientificName: String
    ) async -> Bool {
        let cleanCommonName = commonName.trimmingCharacters(in: .whitespacesAndNewlines)
        let cleanScientificName = scientificName.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleanCommonName.isEmpty || !cleanScientificName.isEmpty else {
            errorMessage = "Enter a common or scientific name."
            return false
        }
        return await queueSpeciesTag(
            photoID: photoID,
            hikeID: hikeID,
            payload: [
                "action": "set",
                "taxon_id": NSNull(),
                "common_name": cleanCommonName,
                "scientific_name": cleanScientificName,
            ],
            localPhoto: {
                $0.withCustomSpecies(commonName: cleanCommonName, scientificName: cleanScientificName)
            }
        )
    }

    func removeSpecies(photoID: String, hikeID: String) async -> Bool {
        await queueSpeciesTag(
            photoID: photoID,
            hikeID: hikeID,
            payload: [
                "action": "remove",
                "taxon_id": NSNull(),
                "common_name": "",
                "scientific_name": "",
            ],
            localPhoto: { $0.withoutPrimarySpecies() }
        )
    }

    private func queueSpeciesTag(
        photoID: String,
        hikeID: String,
        payload: [String: Any],
        localPhoto: (Photo) -> Photo
    ) async -> Bool {
        guard let context = await accountContext() else { return false }
        do {
            let timestamp = Date()
            try await context.database.upsertOperation(
                PendingOperation(
                    id: UUID().uuidString.lowercased(),
                    kind: .assignKnownSpecies,
                    entityID: photoID,
                    parentID: hikeID,
                    payload: try JSONSerialization.data(withJSONObject: payload, options: [.sortedKeys]),
                    createdAt: timestamp,
                    updatedAt: timestamp
                )
            )
            if let detail = details[hikeID] {
                details[hikeID] = detail.withPhoto(photoID: photoID, transform: localPhoto)
            }
            await sync?.workWasQueued(prioritizedPhotoID: photoID)
            return true
        } catch {
            errorMessage = readable(error)
            return false
        }
    }

    func updateNaturalHistory(
        observationID: String,
        hikeID: String,
        confidence: String,
        phenophases: [String]
    ) async -> Bool {
        guard let context = await accountContext() else { return false }
        do {
            let timestamp = Date()
            try await context.database.deleteReplaceableOperation(
                kind: .updateNaturalHistory,
                entityID: observationID
            )
            try await context.database.upsertOperation(
                PendingOperation(
                    id: UUID().uuidString.lowercased(),
                    kind: .updateNaturalHistory,
                    entityID: observationID,
                    parentID: hikeID,
                    payload: try JSONSerialization.data(
                        withJSONObject: [
                            "confidence": confidence,
                            "provenance": "user",
                            "phenophases": phenophases,
                        ],
                        options: [.sortedKeys]
                    ),
                    createdAt: timestamp,
                    updatedAt: timestamp
                )
            )
            if let detail = details[hikeID] {
                details[hikeID] = detail.withNaturalHistory(
                    observationID: observationID,
                    confidence: confidence,
                    phenophases: phenophases
                )
            }
            await sync?.workWasQueued()
            return true
        } catch {
            errorMessage = readable(error)
            return false
        }
    }

    func enrichWeather(hikeID: String, force: Bool = false) async -> Bool {
        guard authentication.entitlement?.allows("historical_weather") != false else {
            errorMessage = "Historical weather is included with Plus."
            return false
        }
        do {
            let weather = try await api.enrichWeather(hikeID: hikeID, force: force)
            if let detail = details[hikeID] { details[hikeID] = detail.withWeather(weather) }
            return true
        } catch {
            errorMessage = readable(error)
            return false
        }
    }

    func clearError() { errorMessage = nil }

    func clearFieldGuideError() { fieldGuideErrorMessage = nil }

    var quotaAllowsNewHike: Bool {
        guard let entitlement = authentication.entitlement,
              let limit = entitlement.limits.cloudHikes else { return true }
        return entitlement.usage.cloudHikes < limit
    }

    var remainingMediaAllowance: Int {
        guard let entitlement = authentication.entitlement,
              let limit = entitlement.limits.cloudMedia else { return 500 }
        return max(0, min(500, limit - entitlement.usage.cloudMedia))
    }

    private func accountChanged(_ phase: AuthenticationPhase) async {
        switch phase {
        case .restoring:
            return
        case .signedOut:
            accountTask?.cancel()
            accountTask = nil
            isPreparingAccount = false
            loadedAccountIdentity = nil
            clearAccountData()
        case let .signedIn(account):
            let identity = account.userID ?? account.subject
            // Authentication restore and startJournal can both observe the
            // same signed-in phase. Do not cancel the first network refresh
            // and then let the second call return on isRefreshingHikes.
            guard loadedAccountIdentity != identity || accountTask == nil else { return }
            accountTask?.cancel()
            loadedAccountIdentity = identity
            isPreparingAccount = true
            accountTask = Task { @MainActor [weak self] in
                await self?.refreshHikes()
                await self?.refreshFieldChecklists()
                self?.isPreparingAccount = false
            }
        }
    }

    private func accountContext() async -> (userID: String, database: OfflineDatabase)? {
        guard case .signedIn(let account) = authentication.phase,
              let userID = account.userID,
              let offlineStores else { return nil }
        do {
            return (userID, try await offlineStores.database(canonicalUserID: userID))
        } catch {
            errorMessage = readable(error)
            return nil
        }
    }

    private func clearAccountData() {
        hikes = []
        details = [:]
        species = []
        sightings = []
        routes = []
        locations = []
        quests = []
        fieldChecklists = []
        fieldChecklistPendingOperationCount = 0
        fieldChecklistLastSyncedAt = nil
        inatUpdateJob = nil
        inatUpdatePendingDecisionCount = 0
        isInatUpdateLoading = false
        inatUpdateMessage = nil
        yearbookSnapshot = nil
        isYearbookLoading = false
        discoveryAreas = []
        nearbySpecies = nil
        reviewItems = []
        publishQueue = nil
        reviewBatchStatus = nil
        publishBatchStatus = nil
        isReviewBatchWorking = false
        isPublishBatchWorking = false
        showingCachedData = false
        statusMessage = nil
        errorMessage = nil
        fieldGuideStatusMessage = nil
        fieldGuideErrorMessage = nil
        pendingCelebration = nil
    }

    private func allPhotos(hikeID: String) async throws -> [Photo] {
        var result: [Photo] = []
        var offset = 0
        var seenOffsets = Set<Int>()
        while seenOffsets.insert(offset).inserted, result.count < 10_000 {
            try Task.checkCancellation()
            let page = try await api.hikePhotos(id: hikeID, offset: offset, limit: 100)
            result.append(contentsOf: page.photos)
            guard let next = page.nextOffset, next > offset else { break }
            offset = next
        }
        return result
    }

    private func cachedValue<Value: Codable & Sendable>(
        _ type: Value.Type,
        database: OfflineDatabase,
        namespace: String,
        key: String,
        requireFresh: Bool = false
    ) async -> Value? {
        guard let resource = try? await database.cachedResource(namespace: namespace, key: key),
              !requireFresh || resource.isFresh(at: Date()) else { return nil }
        return try? HikeJournalDomainJSON.decode(type, from: resource.payload)
    }

    private func cache<Value: Codable & Sendable>(
        _ value: Value,
        database: OfflineDatabase,
        namespace: String,
        key: String,
        lifetime: TimeInterval
    ) async throws {
        let now = Date()
        try await database.upsertCachedResource(
            CachedResource(
                namespace: namespace,
                key: key,
                payload: try HikeJournalDomainJSON.encode(value),
                storedAt: now,
                expiresAt: now.addingTimeInterval(lifetime)
            )
        )
    }

    private func persistVisibleHikes(database: OfflineDatabase) async {
        try? await cache(hikes, database: database, namespace: Cache.hikes, key: "all", lifetime: 5 * 60)
    }

    private func cacheVisibleQuests() async {
        guard let context = await accountContext() else { return }
        try? await cache(
            quests,
            database: context.database,
            namespace: Cache.quests,
            key: "all",
            lifetime: 5 * 60
        )
    }

    private func applyingPendingOperations(
        to remote: [Hike],
        database: OfflineDatabase
    ) async -> [Hike] {
        guard let operations = try? await database.operations() else { return remote }
        return applyingPendingOperations(to: remote, operations: operations)
    }

    private func applyingPendingOperations(
        to remote: [Hike],
        operations: [PendingOperation]
    ) -> [Hike] {
        var result = remote
        for operation in operations.sorted(by: { $0.createdAt < $1.createdAt }) {
            switch operation.kind {
            case .createHike:
                if let draft = try? HikeJournalDomainJSON.decode(HikeDraft.self, from: operation.payload),
                   !result.contains(where: { $0.id == operation.entityID }) {
                    result.insert(.localDraft(id: operation.entityID, draft: draft), at: 0)
                }
            case .updateHike:
                if let draft = try? HikeJournalDomainJSON.decode(HikeDraft.self, from: operation.payload) {
                    result = result.map { $0.id == operation.entityID ? $0.withDraft(draft) : $0 }
                }
            case .archiveHike:
                if let object = try? JSONSerialization.jsonObject(with: operation.payload) as? [String: Any],
                   let archived = object["is_archived"] as? Bool {
                    result = result.map { $0.id == operation.entityID ? $0.withArchived(archived) : $0 }
                }
            case .deleteHike:
                result.removeAll { $0.id == operation.entityID }
            case .uploadRoute:
                guard let hikeID = operation.parentID else { break }
                result = result.map { hike in
                    guard hike.id == hikeID,
                          let payload = try? HikeJournalDomainJSON.decode(
                              HikeRoutePayload.self,
                              from: operation.payload
                          ) else {
                        return hike
                    }
                    return hike.withDetails(
                        photos: hike.photos,
                        routeSegments: payload.routeSegments,
                        durationSeconds: payload.durationSeconds ?? hike.durationSeconds,
                        routeStartedAt: payload.startedAt ?? hike.routeStartedAt,
                        distanceMiles: payload.distanceMiles ?? hike.distanceMiles
                    )
                }
            default:
                break
            }
        }
        return result.sorted { lhs, rhs in
            if lhs.hikeDate != rhs.hikeDate { return lhs.hikeDate > rhs.hikeDate }
            return lhs.title.localizedCaseInsensitiveCompare(rhs.title) == .orderedAscending
        }
    }

    private func readable(_ error: Error) -> String {
        if let localized = error as? LocalizedError,
           let message = localized.errorDescription,
           !message.isEmpty { return message }
        return "HikeJournal couldn't load that field page. Its saved data remains on this iPhone."
    }

    private enum Cache {
        static let hikes = "hikes"
        static let hike = "hike-detail"
        static let species = "species-v2"
        static let speciesDetail = "species-detail-v2"
        static let sightings = "sightings-v2"
        static let routes = "routes"
        static let locations = "locations"
        static let placeProfile = "place-profile-v2"
        static let botanicalAtlas = "botanical-atlas-v1"
        static let personalCoverage = "personal-coverage-v1"
        static let briefing = "field-briefing-v2"
        static let comparison = "hike-comparison"
        static let quests = "quests"
        static let fieldChecklists = "field-checklists-v1"
        static let fieldChecklistConflict = "field-checklist-conflicts-v1"
        static let inatUpdates = "inat-updates-v1"
        static let secondLook = "second-look-v1"
        static let blindSpots = "field-guide-blind-spots-v1"
        static let trailMedals = "trail-medal-history-v1"
        static let yearbook = "yearbook-v1"
        static let review = "review"
        static let publishing = "publishing"
        static let reviewBatch = "review-batch"
        static let publishBatch = "publish-batch"
    }
}

private enum JournalStoreTimeout: Error {
    case elapsed
}

private func withTimeout<Value: Sendable>(
    _ duration: Duration,
    operation: @escaping @Sendable () async throws -> Value
) async throws -> Value {
    try await withThrowingTaskGroup(of: Value.self) { group in
        group.addTask { try await operation() }
        group.addTask {
            try await Task.sleep(for: duration)
            throw JournalStoreTimeout.elapsed
        }
        defer { group.cancelAll() }
        guard let result = try await group.next() else {
            throw JournalStoreTimeout.elapsed
        }
        return result
    }
}

enum JournalStoreError: Error, LocalizedError, Equatable {
    case plusRequired(String)
    case invalidResponse(String)

    var errorDescription: String? {
        switch self {
        case .plusRequired(let feature): "\(feature) is included with HikeJournal Plus."
        case .invalidResponse(let message): message
        }
    }
}

private extension Hike {
    static func localDraft(id: String, draft: HikeDraft) -> Hike {
        Hike(
            id: id,
            title: draft.title,
            hikeDate: draft.hikeDate,
            distanceMiles: draft.distanceMiles,
            locationName: draft.locationName,
            notes: draft.notes,
            isArchived: false,
            coverUrl: "",
            photoCount: 0,
            speciesCount: 0,
            syncState: "queued",
            primaryLocationId: draft.locationId,
            primaryLocationName: draft.locationName
        )
    }

    func withDetails(
        photos: [Photo],
        routeSegments: [[RoutePoint]],
        durationSeconds: Int64?,
        routeStartedAt: String?,
        distanceMiles: Double?
    ) -> Hike {
        Hike(
            id: id,
            title: title,
            hikeDate: hikeDate,
            distanceMiles: distanceMiles,
            durationSeconds: durationSeconds,
            routeStartedAt: routeStartedAt,
            locationName: locationName,
            notes: notes,
            isArchived: isArchived,
            isStandalone: isStandalone,
            coverUrl: coverUrl,
            coverPhotoId: coverPhotoId,
            photoCount: photos.count,
            speciesCount: speciesCount,
            syncState: syncState,
            photos: photos,
            routeSegments: routeSegments,
            primaryLocationId: primaryLocationId,
            primaryLocationName: primaryLocationName,
            fieldMarks: fieldMarks,
            weather: weather
        )
    }

    func withDraft(_ draft: HikeDraft) -> Hike {
        Hike(
            id: id,
            title: draft.title,
            hikeDate: draft.hikeDate,
            distanceMiles: draft.distanceMiles,
            durationSeconds: durationSeconds,
            routeStartedAt: routeStartedAt,
            locationName: draft.locationName,
            notes: draft.notes,
            isArchived: isArchived,
            isStandalone: isStandalone,
            coverUrl: coverUrl,
            coverPhotoId: coverPhotoId,
            photoCount: photoCount,
            speciesCount: speciesCount,
            syncState: "queued",
            photos: photos,
            routeSegments: routeSegments,
            primaryLocationId: draft.locationId,
            primaryLocationName: draft.locationName,
            fieldMarks: fieldMarks,
            weather: weather
        )
    }

    func withArchived(_ value: Bool) -> Hike {
        Hike(
            id: id, title: title, hikeDate: hikeDate, distanceMiles: distanceMiles,
            durationSeconds: durationSeconds, routeStartedAt: routeStartedAt,
            locationName: locationName, notes: notes, isArchived: value,
            isStandalone: isStandalone, coverUrl: coverUrl, coverPhotoId: coverPhotoId,
            photoCount: photoCount, speciesCount: speciesCount, syncState: "queued",
            photos: photos, routeSegments: routeSegments, primaryLocationId: primaryLocationId,
            primaryLocationName: primaryLocationName, fieldMarks: fieldMarks, weather: weather
        )
    }

    func withWeather(_ value: WeatherSnapshot) -> Hike {
        Hike(
            id: id, title: title, hikeDate: hikeDate, distanceMiles: distanceMiles,
            durationSeconds: durationSeconds, routeStartedAt: routeStartedAt,
            locationName: locationName, notes: notes, isArchived: isArchived,
            isStandalone: isStandalone, coverUrl: coverUrl, coverPhotoId: coverPhotoId,
            photoCount: photoCount, speciesCount: speciesCount, syncState: syncState,
            photos: photos, routeSegments: routeSegments, primaryLocationId: primaryLocationId,
            primaryLocationName: primaryLocationName, fieldMarks: fieldMarks, weather: value
        )
    }

    func withPhotoCaption(photoID: String, caption: String) -> Hike {
        withPhotos(photos.map { $0.id == photoID ? $0.withCaption(caption) : $0 })
    }

    func withPhotoProcessingStatus(photoID: String, status: String) -> Hike {
        withPhotos(photos.map { $0.id == photoID ? $0.withProcessingStatus(status) : $0 })
    }

    func withKnownSpecies(photoID: String, record: SpeciesRecord) -> Hike {
        withPhotos(photos.map { $0.id == photoID ? $0.withKnownSpecies(record) : $0 })
    }

    func withPhoto(photoID: String, transform: (Photo) -> Photo) -> Hike {
        withPhotos(photos.map { $0.id == photoID ? transform($0) : $0 })
    }

    func withNaturalHistory(
        observationID: String,
        confidence: String,
        phenophases: [String]
    ) -> Hike {
        withPhotos(photos.map {
            $0.withNaturalHistory(
                observationID: observationID,
                confidence: confidence,
                phenophases: phenophases
            )
        })
    }

    func withoutPhoto(id photoID: String) -> Hike {
        withPhotos(photos.filter { $0.id != photoID })
    }

    func withCoverPhoto(id photoID: String?) -> Hike {
        let selected = photos.first { $0.id == photoID }
        return Hike(
            id: id, title: title, hikeDate: hikeDate, distanceMiles: distanceMiles,
            durationSeconds: durationSeconds, routeStartedAt: routeStartedAt,
            locationName: locationName, notes: notes, isArchived: isArchived,
            isStandalone: isStandalone, coverUrl: selected?.url ?? coverUrl,
            coverPhotoId: photoID, photoCount: photoCount, speciesCount: speciesCount,
            syncState: "queued", photos: photos, routeSegments: routeSegments,
            primaryLocationId: primaryLocationId, primaryLocationName: primaryLocationName,
            fieldMarks: fieldMarks, weather: weather
        )
    }

    private func withPhotos(_ value: [Photo]) -> Hike {
        Hike(
            id: id, title: title, hikeDate: hikeDate, distanceMiles: distanceMiles,
            durationSeconds: durationSeconds, routeStartedAt: routeStartedAt,
            locationName: locationName, notes: notes, isArchived: isArchived,
            isStandalone: isStandalone, coverUrl: coverUrl, coverPhotoId: coverPhotoId,
            photoCount: value.count, speciesCount: speciesCount, syncState: "queued",
            photos: value, routeSegments: routeSegments, primaryLocationId: primaryLocationId,
            primaryLocationName: primaryLocationName, fieldMarks: fieldMarks, weather: weather
        )
    }
}

private extension Photo {
    func withCaption(_ value: String) -> Photo {
        Photo(
            id: id,
            hikeId: hikeId,
            url: url,
            caption: value,
            takenAt: takenAt,
            createdAt: createdAt,
            latitude: latitude,
            longitude: longitude,
            width: width,
            height: height,
            contentType: contentType,
            processingStatus: processingStatus,
            syncState: "queued",
            species: species
        )
    }

    func withProcessingStatus(_ value: String) -> Photo {
        Photo(
            id: id, hikeId: hikeId, url: url, caption: caption,
            takenAt: takenAt, createdAt: createdAt, latitude: latitude, longitude: longitude,
            width: width, height: height, contentType: contentType,
            processingStatus: value, syncState: "queued", species: species
        )
    }

    func withKnownSpecies(_ record: SpeciesRecord) -> Photo {
        let label = SpeciesLabel(
            commonName: record.commonName,
            scientificName: record.scientificName,
            status: "confirmed",
            isPrimary: true,
            taxonId: record.taxonId,
            wikipediaUrl: record.wikipediaUrl,
            wikipediaSummary: record.wikipediaSummary,
            confidence: "confident",
            provenance: "known_species",
            observedOn: takenAt,
            iconicTaxonName: record.iconicTaxonName
        )
        return Photo(
            id: id, hikeId: hikeId, url: url, caption: caption,
            takenAt: takenAt, createdAt: createdAt, latitude: latitude, longitude: longitude,
            width: width, height: height, contentType: contentType,
            processingStatus: "ready", syncState: "queued", species: [label] + species.filter { !$0.isPrimary }
        )
    }

    func withCustomSpecies(commonName: String, scientificName: String) -> Photo {
        let label = SpeciesLabel(
            commonName: commonName,
            scientificName: scientificName,
            status: "confirmed",
            isPrimary: true,
            confidence: "confident",
            provenance: "user",
            observedOn: takenAt
        )
        return Photo(
            id: id, hikeId: hikeId, url: url, caption: caption,
            takenAt: takenAt, createdAt: createdAt, latitude: latitude, longitude: longitude,
            width: width, height: height, contentType: contentType,
            processingStatus: "ready", syncState: "queued", species: [label] + species.filter { !$0.isPrimary }
        )
    }

    func withoutPrimarySpecies() -> Photo {
        Photo(
            id: id, hikeId: hikeId, url: url, caption: caption,
            takenAt: takenAt, createdAt: createdAt, latitude: latitude, longitude: longitude,
            width: width, height: height, contentType: contentType,
            processingStatus: "ready", syncState: "queued", species: species.filter { !$0.isPrimary }
        )
    }

    func withNaturalHistory(
        observationID: String,
        confidence: String,
        phenophases: [String]
    ) -> Photo {
        let labels = species.map { label in
            label.observationId == observationID
                ? label.withNaturalHistory(confidence: confidence, phenophases: phenophases)
                : label
        }
        return Photo(
            id: id, hikeId: hikeId, url: url, caption: caption,
            takenAt: takenAt, createdAt: createdAt, latitude: latitude, longitude: longitude,
            width: width, height: height, contentType: contentType,
            processingStatus: processingStatus, syncState: "queued", species: labels
        )
    }
}

private extension SpeciesLabel {
    func withNaturalHistory(confidence: String, phenophases: [String]) -> SpeciesLabel {
        SpeciesLabel(
            commonName: commonName,
            scientificName: scientificName,
            status: status,
            isPrimary: isPrimary,
            taxonId: taxonId,
            wikipediaUrl: wikipediaUrl,
            wikipediaSummary: wikipediaSummary,
            observationId: observationId,
            confidence: confidence,
            provenance: "user",
            observedOn: observedOn,
            phenophases: phenophases,
            identificationHistory: identificationHistory,
            iconicTaxonName: iconicTaxonName
        )
    }
}

private extension PlaceProfile {
    func withConditions(_ conditions: PlaceConditions) -> PlaceProfile {
        PlaceProfile(
            locationId: locationId,
            name: name,
            latitude: latitude,
            longitude: longitude,
            firstVisit: firstVisit,
            latestVisit: latestVisit,
            outingCount: outingCount,
            totalDistanceMiles: totalDistanceMiles,
            totalDurationSeconds: totalDurationSeconds,
            observationCount: observationCount,
            speciesCount: speciesCount,
            taxonCounts: taxonCounts,
            taxonGroups: taxonGroups,
            seasonalHistory: seasonalHistory,
            visits: visits,
            guidance: guidance,
            forecast: conditions.forecast,
            riverGauges: conditions.riverGauges,
            liveConditionsNotice: conditions.liveConditionsNotice,
            routes: routes
        )
    }
}
