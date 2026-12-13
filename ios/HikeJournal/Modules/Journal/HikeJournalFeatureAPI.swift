import Foundation
import HikeJournalDomain

struct HikePhotoPage: Codable, Equatable, Sendable {
    let photos: [Photo]
    let nextOffset: Int?

    enum CodingKeys: String, CodingKey {
        case photos
        case nextOffset = "next_offset"
    }
}

struct HikeRoutePayload: Codable, Equatable, Sendable {
    let routeSegments: [[RoutePoint]]
    let startedAt: String?
    let durationSeconds: Int64?
    let distanceMiles: Double?
    let trackPointCount: Int

    enum CodingKeys: String, CodingKey {
        case routeSegments = "route_segments"
        case startedAt = "started_at"
        case durationSeconds = "duration_seconds"
        case distanceMiles = "distance_miles"
        case trackPointCount = "track_point_count"
    }
}

struct DeletedResourceResponse: Codable, Equatable, Sendable {
    let deleted: Bool
    let id: String?
}

struct InaturalistAuthorizationResponse: Codable, Equatable, Sendable {
    let authorizeURL: URL

    enum CodingKeys: String, CodingKey {
        case authorizeURL = "authorize_url"
    }
}

struct ReviewDecisionResponse: Codable, Equatable, Sendable {
    let ok: Bool
    let photoID: String
    let action: String

    enum CodingKeys: String, CodingKey {
        case ok
        case photoID = "photo_id"
        case action
    }
}

struct InatUpdateLocal: Codable, Equatable, Sendable {
    let taxonID: Int64?
    let commonName: String?
    let scientificName: String?
    let rank: String?
    let updatedAt: String?

    enum CodingKeys: String, CodingKey {
        case commonName = "common_name"
        case scientificName = "scientific_name"
        case taxonID = "taxon_id"
        case rank
        case updatedAt = "updated_at"
    }
}

struct InatUpdateTaxon: Codable, Equatable, Sendable {
    let taxonID: Int64
    let commonName: String
    let scientificName: String
    let rank: String
    let communityTaxonID: Int64?
    let qualityGrade: String
    let observationUpdatedAt: String?
    let uri: String

    enum CodingKeys: String, CodingKey {
        case taxonID = "taxon_id"
        case commonName = "common_name"
        case scientificName = "scientific_name"
        case rank
        case communityTaxonID = "community_taxon_id"
        case qualityGrade = "quality_grade"
        case observationUpdatedAt = "observation_updated_at"
        case uri
    }
}

struct InatGroupedLocalRecord: Codable, Equatable, Sendable {
    let id: String?
    let photoID: String?
    let photoURL: String?

    enum CodingKeys: String, CodingKey {
        case id
        case photoID = "photo_id"
        case photoURL = "photo_url"
    }
}

struct InatUpdateCandidate: Codable, Equatable, Sendable, Identifiable {
    let observationID: String
    let inatObservationID: Int64
    let state: String
    let changeKind: String?
    let photoID: String?
    let photoURL: String?
    let outingTitle: String?
    let outingDate: String?
    let local: InatUpdateLocal
    let inat: InatUpdateTaxon?
    let groupedLocalRecords: [InatGroupedLocalRecord]

    var id: String { observationID }

    enum CodingKeys: String, CodingKey {
        case state, local, inat
        case observationID = "observation_id"
        case inatObservationID = "inat_observation_id"
        case changeKind = "change_kind"
        case photoID = "photo_id"
        case photoURL = "photo_url"
        case outingTitle = "outing_title"
        case outingDate = "outing_date"
        case groupedLocalRecords = "grouped_local_records"
    }
}

struct InatUpdateJob: Codable, Equatable, Sendable, Identifiable {
    let id: String
    let status: String
    let checkedCount: Int
    let totalCount: Int
    let lastSuccessfulCheckAt: String?
    let error: String?
    let results: [InatUpdateCandidate]

    enum CodingKeys: String, CodingKey {
        case id, status, error, results
        case checkedCount = "checked_count"
        case totalCount = "total_count"
        case lastSuccessfulCheckAt = "last_successful_check_at"
    }
}

struct InatUpdateDecisionRequest: Codable, Equatable, Sendable {
    let jobID: String
    let observationID: String
    let operationID: String
    let decision: String

    enum CodingKeys: String, CodingKey {
        case decision
        case jobID = "job_id"
        case observationID = "observation_id"
        case operationID = "operation_id"
    }
}

struct InatUpdateDecisionResponse: Codable, Equatable, Sendable {
    let decision: String
}

struct SecondLookPhoto: Codable, Equatable, Sendable, Identifiable {
    let id: String
    let hikeID: String?
    let takenAt: String?
    let caption: String
    let url: String
    let thumbnailURL: String
    let latitude: Double?
    let longitude: Double?

    enum CodingKeys: String, CodingKey {
        case id, caption, url
        case hikeID = "hike_id"
        case takenAt = "taken_at"
        case thumbnailURL = "thumbnail_url"
        case latitude = "lat"
        case longitude = "lng"
    }
}

struct SecondLookObservation: Codable, Equatable, Sendable, Identifiable {
    let id: String
    let photoID: String
    let hikeID: String?
    let taxonID: Int64?
    let speciesTaxonID: Int64?
    let rank: String?
    let commonName: String
    let scientificName: String
    let status: String
    let updatedAt: String?
    let photo: SecondLookPhoto?

    enum CodingKeys: String, CodingKey {
        case id, rank, status, photo
        case photoID = "photo_id"
        case hikeID = "hike_id"
        case taxonID = "taxon_id"
        case speciesTaxonID = "species_taxon_id"
        case commonName = "common_name"
        case scientificName = "scientific_name"
        case updatedAt = "updated_at"
    }
}

struct SecondLookCandidate: Codable, Equatable, Sendable, Identifiable {
    let id: String
    let formerTaxonID: Int64?
    let formerName: String
    let formerRank: String
    let matchReason: String
    let relatedRevision: String?
    let changed: SecondLookObservation
    let related: SecondLookObservation

    enum CodingKeys: String, CodingKey {
        case id, changed, related
        case formerTaxonID = "former_taxon_id"
        case formerName = "former_name"
        case formerRank = "former_rank"
        case matchReason = "match_reason"
        case relatedRevision = "related_revision"
    }
}

struct ResearchQuestionPhoto: Codable, Equatable, Sendable, Identifiable {
    let role: String
    let photo: SecondLookPhoto
    var id: String { photo.id }
}

struct ResearchQuestion: Codable, Equatable, Sendable, Identifiable {
    let id: String
    let question: String
    let status: String
    let tentativeName: String?
    let evidence: String
    let revisitOn: String?
    let anchorPhoto: SecondLookPhoto?
    let photos: [ResearchQuestionPhoto]?

    enum CodingKeys: String, CodingKey {
        case id, question, status, evidence, photos
        case tentativeName = "tentative_name"
        case revisitOn = "revisit_on"
        case anchorPhoto = "anchor_photo"
    }
}

struct FeatureActionResponse: Codable, Equatable, Sendable {
    let id: String?
    let status: String?
    let operationReplayed: Bool?

    enum CodingKeys: String, CodingKey {
        case id, status
        case operationReplayed = "operation_replayed"
    }
}

struct SecondLookSnapshot: Codable, Equatable, Sendable {
    let candidates: [SecondLookCandidate]
    let questions: [ResearchQuestion]
}

struct SecondLookDecisionRequest: Codable, Equatable, Sendable {
    let operationID: String
    let expectedRevision: String?
    let decision: String
    let taxonID: Int64?
    let speciesTaxonID: Int64?
    let rank: String?
    let iconicTaxonName: String?
    let commonName: String?
    let scientificName: String?
    let question: String?
    let note: String

    enum CodingKeys: String, CodingKey {
        case decision, question, note
        case operationID = "operation_id"
        case expectedRevision = "expected_revision"
        case taxonID = "taxon_id"
        case speciesTaxonID = "species_taxon_id"
        case rank
        case iconicTaxonName = "iconic_taxon_name"
        case commonName = "common_name"
        case scientificName = "scientific_name"
    }
}

struct PendingSecondLookDecision: Codable, Equatable, Sendable, Identifiable {
    let candidateID: String
    let request: SecondLookDecisionRequest
    var id: String { request.operationID }

    enum CodingKeys: String, CodingKey {
        case request
        case candidateID = "candidate_id"
    }
}

struct PendingResearchQuestionUpdate: Codable, Equatable, Sendable, Identifiable {
    let questionID: String
    let request: ResearchQuestionUpdateRequest
    var id: String { request.operationID }

    enum CodingKeys: String, CodingKey {
        case request
        case questionID = "question_id"
    }
}

struct BlindSpotPhoto: Codable, Equatable, Sendable, Identifiable {
    let id: String
    let url: String
    let thumbnailURL: String
    let checked: Bool
    let viewTags: [String]

    enum CodingKeys: String, CodingKey {
        case id, url, checked
        case thumbnailURL = "thumbnail_url"
        case viewTags = "view_tags"
    }
}

struct BlindSpotSuggestion: Codable, Equatable, Sendable, Identifiable {
    let subjectKey: String
    let gapType: String
    let title: String
    let reason: String
    let nextAction: String
    let photoCount: Int
    let visitCount: Int
    let photos: [BlindSpotPhoto]
    var id: String { "\(subjectKey):\(gapType)" }

    enum CodingKeys: String, CodingKey {
        case title, reason, photos
        case subjectKey = "subject_key"
        case gapType = "gap_type"
        case nextAction = "next_action"
        case photoCount = "photo_count"
        case visitCount = "visit_count"
    }
}

struct BlindSpotsSnapshot: Codable, Equatable, Sendable {
    let suggestions: [BlindSpotSuggestion]
    let guidance: String
}

struct PhotoViewReviewRequest: Codable, Equatable, Sendable {
    let checked: Bool
    let viewTags: [String]
    let note: String

    enum CodingKeys: String, CodingKey {
        case checked, note
        case viewTags = "view_tags"
    }
}

struct BlindSpotActionRequest: Codable, Equatable, Sendable {
    let action: String
    let snoozedUntil: String?

    enum CodingKeys: String, CodingKey {
        case action
        case snoozedUntil = "snoozed_until"
    }
}

struct TrailMedalUnlock: Codable, Equatable, Sendable {
    let earnedAt: String?
    let datePrecision: String
    let evidenceType: String
    let sourceHikeID: String?

    enum CodingKeys: String, CodingKey {
        case evidenceType = "evidence_type"
        case datePrecision = "date_precision"
        case earnedAt = "earned_at"
        case sourceHikeID = "source_hike_id"
    }
}

struct TrailMedalHistoryRecord: Codable, Equatable, Sendable, Identifiable {
    let badgeID: String
    let title: String
    let requirement: String
    let eligibleNow: Bool
    let firstUnlock: TrailMedalUnlock?
    var id: String { badgeID }

    enum CodingKeys: String, CodingKey {
        case title, requirement
        case badgeID = "badge_id"
        case eligibleNow = "eligible_now"
        case firstUnlock = "first_unlock"
    }
}

struct TrailMedalHistorySnapshot: Codable, Equatable, Sendable {
    let medals: [TrailMedalHistoryRecord]
    let guidance: String
}

struct YearbookPhoto: Codable, Equatable, Sendable, Identifiable {
    let photoID: String
    let date: String
    let commonName: String
    let scientificName: String
    let caption: String
    let url: String
    var id: String { photoID }

    enum CodingKeys: String, CodingKey {
        case date, caption, url
        case photoID = "photo_id"
        case commonName = "common_name"
        case scientificName = "scientific_name"
    }
}

struct YearbookRecord: Codable, Equatable, Sendable, Identifiable {
    let speciesKey: String?
    let taxonID: Int64?
    let title: String?
    let commonName: String?
    let scientificName: String?
    let date: String?
    let earnedAt: String?
    let photoID: String?
    let hikeID: String?
    let firstType: String?
    let placeIDOrName: String?
    let previousRecordDate: String?
    let gapDays: Int?
    let question: String?
    let name: String?
    let status: String?
    var id: String {
        [speciesKey, photoID, hikeID, title, commonName, question, date, earnedAt]
            .compactMap { $0 }.first(where: { !$0.isEmpty }) ?? UUID().uuidString
    }
    var displayTitle: String { commonName ?? name ?? question ?? title ?? "Field record" }

    enum CodingKeys: String, CodingKey {
        case title, date, name, status, question
        case speciesKey = "species_key"
        case taxonID = "taxon_id"
        case commonName = "common_name"
        case scientificName = "scientific_name"
        case earnedAt = "earned_at"
        case photoID = "photo_id"
        case hikeID = "hike_id"
        case firstType = "first_type"
        case placeIDOrName = "place_id_or_name"
        case previousRecordDate = "previous_record_date"
        case gapDays = "gap_days"
    }
}

struct YearbookOuting: Codable, Equatable, Sendable, Identifiable {
    let id: String
    let title: String
    let hikeDate: String
    let distanceMiles: Double
    let durationSeconds: Int
    let locationName: String
    let isArchived: Bool

    enum CodingKeys: String, CodingKey {
        case id, title
        case hikeDate = "hike_date"
        case distanceMiles = "distance_miles"
        case durationSeconds = "duration_seconds"
        case locationName = "location_name"
        case isArchived = "is_archived"
    }
}

struct YearbookPeriod: Codable, Equatable, Sendable {
    let type: String
    let start: String
    let endExclusive: String
    let label: String
    let timeZone: String
    let isComplete: Bool

    enum CodingKeys: String, CodingKey {
        case type, start, label
        case endExclusive = "end_exclusive"
        case timeZone = "time_zone"
        case isComplete = "is_complete"
    }
}

struct YearbookPlace: Codable, Equatable, Sendable, Identifiable {
    let name: String
    let outingCount: Int
    var id: String { name }

    enum CodingKeys: String, CodingKey {
        case name
        case outingCount = "outing_count"
    }
}

struct YearbookSummary: Codable, Equatable, Sendable {
    let outingCount: Int
    let miles: Double
    let activeSeconds: Int
    let placeCount: Int
    let speciesCount: Int
    let photoCount: Int
    let everydaySpeciesCount: Int
    let undatedConfirmedCount: Int
    let places: [YearbookPlace]

    enum CodingKeys: String, CodingKey {
        case miles, places
        case outingCount = "outing_count"
        case activeSeconds = "active_seconds"
        case placeCount = "place_count"
        case speciesCount = "species_count"
        case photoCount = "photo_count"
        case everydaySpeciesCount = "everyday_species_count"
        case undatedConfirmedCount = "undated_confirmed_count"
    }
}

struct YearbookCover: Codable, Equatable, Sendable {
    var photoID: String?
    var note: String
    let photo: YearbookPhoto?

    enum CodingKeys: String, CodingKey {
        case note, photo
        case photoID = "photo_id"
    }
}

struct YearbookSeasonSpecies: Codable, Equatable, Sendable, Identifiable {
    let speciesKey: String
    let name: String
    let phases: [String]
    let photoIDs: [String]
    var id: String { speciesKey }

    enum CodingKeys: String, CodingKey {
        case name, phases
        case speciesKey = "species_key"
        case photoIDs = "photo_ids"
    }
}

struct YearbookSeason: Codable, Equatable, Sendable {
    let phenophaseCounts: [String: Int]
    let species: [YearbookSeasonSpecies]

    enum CodingKeys: String, CodingKey {
        case species
        case phenophaseCounts = "phenophase_counts"
    }
}

struct YearbookMonthlySummary: Codable, Equatable, Sendable, Identifiable {
    let year: Int
    let month: Int
    let outingCount: Int
    let miles: Double
    let speciesCount: Int
    let photoCount: Int
    var id: String { "\(year)-\(month)" }

    enum CodingKeys: String, CodingKey {
        case year, month, miles
        case outingCount = "outing_count"
        case speciesCount = "species_count"
        case photoCount = "photo_count"
    }
}

struct YearbookSnapshot: Codable, Equatable, Sendable {
    let period: YearbookPeriod
    let summary: YearbookSummary
    let outings: [YearbookOuting]
    var cover: YearbookCover
    var hiddenPhotoIDs: [String]
    var photos: [YearbookPhoto]
    var hiddenPhotos: [YearbookPhoto]
    let firstRecords: [YearbookRecord]
    let firstAtPlace: [YearbookRecord]
    let firstThisYear: [YearbookRecord]
    let rediscoveries: [YearbookRecord]
    let season: YearbookSeason
    let milestones: [YearbookRecord]
    let openQuestions: [YearbookRecord]
    let monthlySequence: [YearbookMonthlySummary]
    let guidance: String

    enum CodingKeys: String, CodingKey {
        case period, summary, outings, cover, photos, season, milestones, guidance
        case hiddenPhotoIDs = "hidden_photo_ids"
        case hiddenPhotos = "hidden_photos"
        case firstRecords = "first_records"
        case firstAtPlace = "first_at_place"
        case firstThisYear = "first_this_year"
        case rediscoveries, openQuestions = "open_questions"
        case monthlySequence = "monthly_sequence"
    }
}

struct YearbookEditRequest: Codable, Equatable, Sendable {
    let coverPhotoID: String?
    let hiddenPhotoIDs: [String]
    let note: String

    enum CodingKeys: String, CodingKey {
        case note
        case coverPhotoID = "cover_photo_id"
        case hiddenPhotoIDs = "hidden_photo_ids"
    }
}

struct PendingYearbookEdit: Codable, Equatable, Sendable, Identifiable {
    let periodType: String
    let periodStart: String
    let request: YearbookEditRequest
    var id: String { periodType + ":" + periodStart }

    enum CodingKeys: String, CodingKey {
        case request
        case periodType = "period_type"
        case periodStart = "period_start"
    }
}

struct PendingPhotoViewReview: Codable, Equatable, Sendable, Identifiable {
    let photoID: String
    let request: PhotoViewReviewRequest
    var id: String { photoID }

    enum CodingKeys: String, CodingKey {
        case request
        case photoID = "photo_id"
    }
}

struct PendingBlindSpotAction: Codable, Equatable, Sendable, Identifiable {
    let subjectKey: String
    let request: BlindSpotActionRequest
    var id: String { subjectKey }

    enum CodingKeys: String, CodingKey {
        case request
        case subjectKey = "subject_key"
    }
}

struct ResearchQuestionCreateRequest: Codable, Equatable, Sendable {
    let operationID: String
    let questionID: String
    let question: String
    let observationID: String?
    let photoID: String?
    let hikeID: String?
    let tentativeTaxonID: Int64?
    let tentativeName: String
    let evidence: String
    let withdrawConfirmation: Bool

    enum CodingKeys: String, CodingKey {
        case question, evidence
        case operationID = "operation_id"
        case questionID = "question_id"
        case observationID = "observation_id"
        case photoID = "photo_id"
        case hikeID = "hike_id"
        case tentativeTaxonID = "tentative_taxon_id"
        case tentativeName = "tentative_name"
        case withdrawConfirmation = "withdraw_confirmation"
    }
}

struct ResearchQuestionUpdateRequest: Codable, Equatable, Sendable {
    let operationID: String
    let action: String
    let photoID: String?
    let resolutionNote: String
    let snoozedUntil: String?

    enum CodingKeys: String, CodingKey {
        case action
        case operationID = "operation_id"
        case photoID = "photo_id"
        case resolutionNote = "resolution_note"
        case snoozedUntil = "snoozed_until"
    }
}

enum FieldChecklistKind: String, Codable, CaseIterable, Identifiable, Sendable {
    case places
    case species
    var id: String { rawValue }
}

struct FieldChecklistSpeciesSearchResult: Equatable, Identifiable, Sendable {
    let taxonID: Int64
    let commonName: String
    let scientificName: String
    let rank: String

    var id: Int64 { taxonID }
}

struct FieldChecklistEntry: Codable, Equatable, Identifiable, Sendable {
    let id: String
    let checklistID: String
    let referenceID: String
    let name: String
    let scientificName: String
    let taxonID: Int64?
    let position: Int
    let revision: Int64
    let deletedAt: String?

    enum CodingKeys: String, CodingKey {
        case id, name, position, revision
        case checklistID = "checklist_id"
        case referenceID = "reference_id"
        case scientificName = "scientific_name"
        case taxonID = "taxon_id"
        case deletedAt = "deleted_at"
    }
}

struct FieldChecklist: Codable, Equatable, Identifiable, Sendable {
    let id: String
    let title: String
    let kind: FieldChecklistKind
    let revision: Int64
    let entries: [FieldChecklistEntry]
    let deletedAt: String?

    enum CodingKeys: String, CodingKey {
        case id, title, kind, revision, entries
        case deletedAt = "deleted_at"
    }
}

struct FieldChecklistSnapshot: Codable, Equatable, Sendable {
    let checklists: [FieldChecklist]
}

struct FieldChecklistCreatePayload: Codable, Equatable, Sendable {
    let id: String
    let title: String
    let kind: FieldChecklistKind
}

struct FieldChecklistEntryPayload: Codable, Equatable, Sendable {
    let id: String
    let checklistID: String
    let referenceID: String
    let name: String
    let scientificName: String
    let taxonID: Int64?
    let position: Int

    enum CodingKeys: String, CodingKey {
        case id, name, position
        case checklistID = "checklist_id"
        case referenceID = "reference_id"
        case scientificName = "scientific_name"
        case taxonID = "taxon_id"
    }
}

struct FieldChecklistOperation: Codable, Equatable, Identifiable, Sendable {
    let operationID: String
    let type: String
    let targetID: String?
    let expectedRevision: Int64?
    let title: String?
    let list: FieldChecklistCreatePayload?
    let entry: FieldChecklistEntryPayload?
    var id: String { operationID }

    enum CodingKeys: String, CodingKey {
        case operationID = "operation_id"
        case type
        case targetID = "id"
        case expectedRevision = "expected_revision"
        case title
        case list
        case entry
    }
}

struct FieldChecklistOperationBatch: Codable, Equatable, Sendable {
    let operations: [FieldChecklistOperation]
}

struct FieldChecklistOperationResult: Codable, Equatable, Sendable {
    let operationID: String
    let status: String
    enum CodingKeys: String, CodingKey {
        case operationID = "operation_id"
        case status
    }
}

struct FieldChecklistOperationBatchResponse: Codable, Equatable, Sendable {
    let results: [FieldChecklistOperationResult]
}

struct SpeciesQuestDraft: Codable, Equatable, Sendable {
    let areaID: String?
    let areaName: String
    let latitude: Double?
    let longitude: Double?
    let targetDate: String
    let radiusKM: Int
    let iconicTaxon: String?
    let title: String
    let linkedHikeID: String?
    let resultLimit: Int

    enum CodingKeys: String, CodingKey {
        case areaID = "area_id"
        case areaName = "area_name"
        case latitude = "lat"
        case longitude = "lng"
        case targetDate = "target_date"
        case radiusKM = "radius_km"
        case iconicTaxon = "iconic_taxon"
        case title
        case linkedHikeID = "linked_hike_id"
        case resultLimit = "result_limit"
    }
}

struct SpeciesQuestUpdate: Codable, Equatable, Sendable {
    let title: String?
    let status: String?
    let linkedHikeID: String?
    let setLinkedHike: Bool
    let focusTaxonIDs: [Int64]?

    enum CodingKeys: String, CodingKey {
        case title
        case status
        case linkedHikeID = "linked_hike_id"
        case setLinkedHike = "set_linked_hike"
        case focusTaxonIDs = "focus_taxon_ids"
    }
}

protocol HikeJournalFeatureAPI: Sendable {
    func hikes() async throws -> [Hike]
    func hike(id: String) async throws -> Hike
    func hikePhotos(id: String, offset: Int, limit: Int) async throws -> HikePhotoPage
    func hikeRoute(id: String) async throws -> HikeRoutePayload
    func hikeLocations(state: String) async throws -> [HikeLocation]
    func createHikeLocation(name: String, latitude: Double?, longitude: Double?) async throws -> HikeLocation
    func placeProfile(id: String) async throws -> PlaceProfile
    func placeConditions(
        id: String,
        riverDays: Int,
        followedGaugeIDs: [String]
    ) async throws -> PlaceConditions
    func fieldBriefing(locationID: String, date: String, iconicTaxa: [String]) async throws -> FieldBriefing
    func comparison(hikeID: String, otherHikeID: String) async throws -> HikeComparison
    func botanicalAtlas(placeID: String, year: Int?, month: Int?, taxonID: Int64?, phenophase: String?, ecologyStatus: String?, offset: Int, limit: Int) async throws -> BotanicalAtlasSnapshot
    func personalCoverage(hikeID: String) async throws -> PersonalCoverage
    func secondLook() async throws -> SecondLookSnapshot
    func decideSecondLook(candidateID: String, request: SecondLookDecisionRequest) async throws -> FeatureActionResponse
    func createResearchQuestion(_ request: ResearchQuestionCreateRequest) async throws -> ResearchQuestion
    func updateResearchQuestion(id: String, request: ResearchQuestionUpdateRequest) async throws -> FeatureActionResponse
    func blindSpots() async throws -> BlindSpotsSnapshot
    func updatePhotoViewReview(photoID: String, request: PhotoViewReviewRequest) async throws -> FeatureActionResponse
    func updateBlindSpotAction(subjectKey: String, request: BlindSpotActionRequest) async throws -> FeatureActionResponse
    func trailMedals() async throws -> TrailMedalHistorySnapshot
    func reconcileTrailMedals(dryRun: Bool) async throws -> TrailMedalHistorySnapshot
    func yearbook(periodType: String, periodStart: String) async throws -> YearbookSnapshot
    func saveYearbookEdits(periodType: String, periodStart: String, request: YearbookEditRequest) async throws
    func enrichWeather(hikeID: String, force: Bool) async throws -> WeatherSnapshot
    func species() async throws -> [SpeciesRecord]
    func speciesDetail(key: String) async throws -> SpeciesRecord
    func fieldChecklists() async throws -> FieldChecklistSnapshot
    func syncFieldChecklists(_ operations: [FieldChecklistOperation]) async throws -> FieldChecklistOperationBatchResponse
    func startInatUpdateCheck() async throws -> InatUpdateJob
    func continueInatUpdateCheck(jobID: String) async throws -> InatUpdateJob
    func inatUpdateCheck(jobID: String) async throws -> InatUpdateJob
    func decideInatUpdate(_ request: InatUpdateDecisionRequest) async throws -> InatUpdateDecisionResponse
    func sightings() async throws -> [Sighting]
    func mapRoutes() async throws -> [MapRoute]
    func discoveryAreas(query: String) async throws -> [DiscoveryArea]
    func nearbySpecies(
        areaID: String?,
        date: String,
        radiusKM: Int,
        iconicTaxa: [String],
        latitude: Double?,
        longitude: Double?,
        limit: Int
    ) async throws -> NearbySpecies
    func quests() async throws -> [FieldQuest]
    func quest(id: String) async throws -> FieldQuest
    func createQuest(_ draft: SpeciesQuestDraft) async throws -> FieldQuest
    func updateQuest(id: String, update: SpeciesQuestUpdate) async throws -> FieldQuest
    func deleteQuest(id: String) async throws
    func questSightings(questID: String, taxonID: Int64) async throws -> QuestSightingsMap
    func nearbySightings(nearby: NearbySpecies, taxonID: Int64) async throws -> QuestSightingsMap
    func reviewQueue() async throws -> [ReviewItem]
    func requestReviewRecommendation(photoID: String) async throws -> ReviewItem
    func startReviewBatch(groups: [[String]], clientRequestID: String) async throws -> ReviewBatchStatus
    func reviewBatchStatus(jobID: String) async throws -> ReviewBatchStatus
    func cancelReviewBatch(jobID: String) async throws -> ReviewBatchStatus
    func decideReview(
        photoID: String,
        observationID: String?,
        action: String,
        candidate: ReviewCandidate?
    ) async throws -> ReviewDecisionResponse
    func publishQueue() async throws -> PublishQueue
    func publishObservation(id: String, options: PublishOptions) async throws -> PublishItem
    func startPublishBatch(
        groups: [[String]],
        options: PublishOptions,
        clientRequestID: String
    ) async throws -> PublishBatchStatus
    func publishBatchStatus(jobID: String) async throws -> PublishBatchStatus
    func cancelPublishBatch(jobID: String) async throws -> PublishBatchStatus
    func inaturalistAuthorizationURL() async throws -> URL
}

extension HikeJournalFeatureAPI {
    func secondLook() async throws -> SecondLookSnapshot { throw APIClientError.missingBaseURL }
    func decideSecondLook(candidateID: String, request: SecondLookDecisionRequest) async throws -> FeatureActionResponse {
        throw APIClientError.missingBaseURL
    }
    func createResearchQuestion(_ request: ResearchQuestionCreateRequest) async throws -> ResearchQuestion {
        throw APIClientError.missingBaseURL
    }
    func updateResearchQuestion(id: String, request: ResearchQuestionUpdateRequest) async throws -> FeatureActionResponse {
        throw APIClientError.missingBaseURL
    }
    func blindSpots() async throws -> BlindSpotsSnapshot { throw APIClientError.missingBaseURL }
    func updatePhotoViewReview(photoID: String, request: PhotoViewReviewRequest) async throws -> FeatureActionResponse {
        throw APIClientError.missingBaseURL
    }
    func updateBlindSpotAction(subjectKey: String, request: BlindSpotActionRequest) async throws -> FeatureActionResponse {
        throw APIClientError.missingBaseURL
    }
    func trailMedals() async throws -> TrailMedalHistorySnapshot { throw APIClientError.missingBaseURL }
    func reconcileTrailMedals(dryRun: Bool) async throws -> TrailMedalHistorySnapshot { throw APIClientError.missingBaseURL }
    func yearbook(periodType: String, periodStart: String) async throws -> YearbookSnapshot { throw APIClientError.missingBaseURL }
    func saveYearbookEdits(periodType: String, periodStart: String, request: YearbookEditRequest) async throws {
        throw APIClientError.missingBaseURL
    }
    func botanicalAtlas(placeID: String, year: Int?, month: Int?, taxonID: Int64?, phenophase: String?, ecologyStatus: String?, offset: Int, limit: Int) async throws -> BotanicalAtlasSnapshot { throw APIClientError.missingBaseURL }
    func personalCoverage(hikeID: String) async throws -> PersonalCoverage { throw APIClientError.missingBaseURL }
    func startInatUpdateCheck() async throws -> InatUpdateJob { throw APIClientError.missingBaseURL }
    func continueInatUpdateCheck(jobID: String) async throws -> InatUpdateJob { throw APIClientError.missingBaseURL }
    func inatUpdateCheck(jobID: String) async throws -> InatUpdateJob { throw APIClientError.missingBaseURL }
    func decideInatUpdate(_ request: InatUpdateDecisionRequest) async throws -> InatUpdateDecisionResponse {
        throw APIClientError.missingBaseURL
    }
}

struct UnavailableHikeJournalFeatureAPI: HikeJournalFeatureAPI {
    private func unavailable<Value>() throws -> Value {
        throw APIClientError.missingBaseURL
    }

    func hikes() async throws -> [Hike] { try unavailable() }
    func hike(id: String) async throws -> Hike { try unavailable() }
    func hikePhotos(id: String, offset: Int, limit: Int) async throws -> HikePhotoPage { try unavailable() }
    func hikeRoute(id: String) async throws -> HikeRoutePayload { try unavailable() }
    func hikeLocations(state: String) async throws -> [HikeLocation] { try unavailable() }
    func createHikeLocation(name: String, latitude: Double?, longitude: Double?) async throws -> HikeLocation { try unavailable() }
    func placeProfile(id: String) async throws -> PlaceProfile { try unavailable() }
    func placeConditions(id: String, riverDays: Int, followedGaugeIDs: [String]) async throws -> PlaceConditions { try unavailable() }
    func fieldBriefing(locationID: String, date: String, iconicTaxa: [String]) async throws -> FieldBriefing { try unavailable() }
    func comparison(hikeID: String, otherHikeID: String) async throws -> HikeComparison { try unavailable() }
    func botanicalAtlas(placeID: String, year: Int?, month: Int?, taxonID: Int64?, phenophase: String?, ecologyStatus: String?, offset: Int, limit: Int) async throws -> BotanicalAtlasSnapshot { try unavailable() }
    func personalCoverage(hikeID: String) async throws -> PersonalCoverage { try unavailable() }
    func enrichWeather(hikeID: String, force: Bool) async throws -> WeatherSnapshot { try unavailable() }
    func species() async throws -> [SpeciesRecord] { try unavailable() }
    func speciesDetail(key: String) async throws -> SpeciesRecord { try unavailable() }
    func fieldChecklists() async throws -> FieldChecklistSnapshot { try unavailable() }
    func syncFieldChecklists(_ operations: [FieldChecklistOperation]) async throws -> FieldChecklistOperationBatchResponse { try unavailable() }
    func sightings() async throws -> [Sighting] { try unavailable() }
    func mapRoutes() async throws -> [MapRoute] { try unavailable() }
    func discoveryAreas(query: String) async throws -> [DiscoveryArea] { try unavailable() }
    func nearbySpecies(
        areaID: String?,
        date: String,
        radiusKM: Int,
        iconicTaxa: [String],
        latitude: Double?,
        longitude: Double?,
        limit: Int
    ) async throws -> NearbySpecies { try unavailable() }
    func quests() async throws -> [FieldQuest] { try unavailable() }
    func quest(id: String) async throws -> FieldQuest { try unavailable() }
    func createQuest(_ draft: SpeciesQuestDraft) async throws -> FieldQuest { try unavailable() }
    func updateQuest(id: String, update: SpeciesQuestUpdate) async throws -> FieldQuest { try unavailable() }
    func deleteQuest(id: String) async throws { throw APIClientError.missingBaseURL }
    func questSightings(questID: String, taxonID: Int64) async throws -> QuestSightingsMap { try unavailable() }
    func nearbySightings(nearby: NearbySpecies, taxonID: Int64) async throws -> QuestSightingsMap { try unavailable() }
    func reviewQueue() async throws -> [ReviewItem] { try unavailable() }
    func requestReviewRecommendation(photoID: String) async throws -> ReviewItem { try unavailable() }
    func startReviewBatch(groups: [[String]], clientRequestID: String) async throws -> ReviewBatchStatus { try unavailable() }
    func reviewBatchStatus(jobID: String) async throws -> ReviewBatchStatus { try unavailable() }
    func cancelReviewBatch(jobID: String) async throws -> ReviewBatchStatus { try unavailable() }
    func decideReview(photoID: String, observationID: String?, action: String, candidate: ReviewCandidate?) async throws -> ReviewDecisionResponse { try unavailable() }
    func publishQueue() async throws -> PublishQueue { try unavailable() }
    func publishObservation(id: String, options: PublishOptions) async throws -> PublishItem { try unavailable() }
    func startPublishBatch(groups: [[String]], options: PublishOptions, clientRequestID: String) async throws -> PublishBatchStatus { try unavailable() }
    func publishBatchStatus(jobID: String) async throws -> PublishBatchStatus { try unavailable() }
    func cancelPublishBatch(jobID: String) async throws -> PublishBatchStatus { try unavailable() }
    func inaturalistAuthorizationURL() async throws -> URL { try unavailable() }
}

extension APIClient: HikeJournalFeatureAPI {
    func hikes() async throws -> [Hike] {
        try await send(APIRequest(path: "/v1/hikes", maximumResponseBytes: 12 * 1_024 * 1_024))
    }

    func hike(id: String) async throws -> Hike {
        return try await send(
            APIRequest(
                path: "/v1/hikes/\(try apiPathSegment(id))",
                queryItems: [
                    URLQueryItem(name: "include_photos", value: "false"),
                    URLQueryItem(name: "include_route", value: "false"),
                ]
            )
        )
    }

    func hikePhotos(id: String, offset: Int, limit: Int) async throws -> HikePhotoPage {
        try await send(
            APIRequest(
                path: "/v1/hikes/\(try apiPathSegment(id))/photos",
                queryItems: [
                    URLQueryItem(name: "offset", value: String(max(0, offset))),
                    URLQueryItem(name: "limit", value: String(min(100, max(1, limit)))),
                ],
                maximumResponseBytes: 12 * 1_024 * 1_024
            )
        )
    }

    func hikeRoute(id: String) async throws -> HikeRoutePayload {
        try await send(APIRequest(path: "/v1/hikes/\(try apiPathSegment(id))/route"))
    }

    func hikeLocations(state: String) async throws -> [HikeLocation] {
        try await send(
            APIRequest(
                path: "/v1/hike-locations",
                queryItems: [URLQueryItem(name: "state", value: state)]
            )
        )
    }

    func createHikeLocation(
        name: String,
        latitude: Double?,
        longitude: Double?
    ) async throws -> HikeLocation {
        try await send(
            APIRequest(
                method: .post,
                path: "/v1/hike-locations",
                body: try jsonBody([
                    "name": name,
                    "lat": latitude ?? NSNull(),
                    "lng": longitude ?? NSNull(),
                ])
            )
        )
    }

    func placeProfile(id: String) async throws -> PlaceProfile {
        try await send(
            APIRequest(
                path: "/v1/places/\(try apiPathSegment(id))/profile",
                timeoutInterval: 60,
                maximumResponseBytes: 8 * 1_024 * 1_024
            )
        )
    }

    func placeConditions(
        id: String,
        riverDays: Int,
        followedGaugeIDs: [String]
    ) async throws -> PlaceConditions {
        var queryItems = [
            URLQueryItem(name: "river_days", value: riverDays >= 30 ? "30" : "7")
        ]
        queryItems.append(contentsOf: followedGaugeIDs.prefix(20).map {
            URLQueryItem(name: "followed_gauge_id", value: $0)
        })
        return try await send(
            APIRequest(
                path: "/v1/places/\(try apiPathSegment(id))/conditions",
                queryItems: queryItems,
                timeoutInterval: 45,
                maximumResponseBytes: 8 * 1_024 * 1_024
            )
        )
    }

    func fieldBriefing(
        locationID: String,
        date: String,
        iconicTaxa: [String]
    ) async throws -> FieldBriefing {
        var query = [
            URLQueryItem(name: "location_id", value: locationID),
            URLQueryItem(name: "date", value: date),
        ]
        if !iconicTaxa.isEmpty {
            query.append(URLQueryItem(name: "iconic_taxon", value: iconicTaxa.joined(separator: ",")))
        }
        return try await send(APIRequest(path: "/v1/field-briefing", queryItems: query))
    }

    func comparison(hikeID: String, otherHikeID: String) async throws -> HikeComparison {
        try await send(
            APIRequest(
                path: "/v1/hikes/\(try apiPathSegment(hikeID))/comparison",
                queryItems: [URLQueryItem(name: "other_hike_id", value: otherHikeID)]
            )
        )
    }

    func botanicalAtlas(
        placeID: String,
        year: Int?,
        month: Int?,
        taxonID: Int64?,
        phenophase: String?,
        ecologyStatus: String?,
        offset: Int,
        limit: Int
    ) async throws -> BotanicalAtlasSnapshot {
        var query = [URLQueryItem(name: "place_id", value: placeID)]
        if let year { query.append(URLQueryItem(name: "year", value: String(year))) }
        if let month { query.append(URLQueryItem(name: "month", value: String(month))) }
        if let taxonID { query.append(URLQueryItem(name: "taxon_id", value: String(taxonID))) }
        if let phenophase, !phenophase.isEmpty {
            query.append(URLQueryItem(name: "phenophase", value: phenophase))
        }
        if let ecologyStatus, !ecologyStatus.isEmpty {
            query.append(URLQueryItem(name: "ecology_status", value: ecologyStatus))
        }
        query.append(URLQueryItem(name: "offset", value: String(max(0, offset))))
        query.append(URLQueryItem(name: "limit", value: String(min(500, max(1, limit)))))
        return try await send(APIRequest(path: "/v1/botanical-atlas", queryItems: query, maximumResponseBytes: 12 * 1_024 * 1_024))
    }

    func personalCoverage(hikeID: String) async throws -> PersonalCoverage {
        try await send(APIRequest(path: "/v1/hikes/\(try apiPathSegment(hikeID))/coverage"))
    }

    func secondLook() async throws -> SecondLookSnapshot {
        try await send(APIRequest(path: "/v1/second-look", maximumResponseBytes: 8 * 1_024 * 1_024))
    }

    func decideSecondLook(candidateID: String, request: SecondLookDecisionRequest) async throws -> FeatureActionResponse {
        try await send(
            APIRequest(
                method: .post,
                path: "/v1/second-look/candidates/\(try apiPathSegment(candidateID))/decision",
                body: try JSONEncoder.hikeJournal.encode(request)
            )
        )
    }

    func createResearchQuestion(_ request: ResearchQuestionCreateRequest) async throws -> ResearchQuestion {
        try await send(
            APIRequest(
                method: .post,
                path: "/v1/research-questions",
                body: try JSONEncoder.hikeJournal.encode(request)
            )
        )
    }

    func updateResearchQuestion(id: String, request: ResearchQuestionUpdateRequest) async throws -> FeatureActionResponse {
        try await send(
            APIRequest<FeatureActionResponse>(
                method: .put,
                path: "/v1/research-questions/\(try apiPathSegment(id))",
                body: try JSONEncoder.hikeJournal.encode(request)
            )
        )
    }

    func blindSpots() async throws -> BlindSpotsSnapshot {
        try await send(APIRequest(path: "/v1/field-guide/blind-spots", maximumResponseBytes: 8 * 1_024 * 1_024))
    }

    func updatePhotoViewReview(photoID: String, request: PhotoViewReviewRequest) async throws -> FeatureActionResponse {
        try await send(
            APIRequest(
                method: .put,
                path: "/v1/field-guide/photo-reviews/\(try apiPathSegment(photoID))",
                body: try JSONEncoder.hikeJournal.encode(request)
            )
        )
    }

    func updateBlindSpotAction(subjectKey: String, request: BlindSpotActionRequest) async throws -> FeatureActionResponse {
        try await send(
            APIRequest(
                method: .put,
                path: "/v1/field-guide/blind-spots/\(try apiPathSegment(subjectKey))",
                body: try JSONEncoder.hikeJournal.encode(request)
            )
        )
    }

    func trailMedals() async throws -> TrailMedalHistorySnapshot {
        try await send(APIRequest(path: "/v1/trail-medals", maximumResponseBytes: 4 * 1_024 * 1_024))
    }

    func reconcileTrailMedals(dryRun: Bool) async throws -> TrailMedalHistorySnapshot {
        try await send(
            APIRequest(
                method: .post,
                path: "/v1/trail-medals/reconcile",
                body: try jsonBody(["dry_run": dryRun])
            )
        )
    }

    func yearbook(periodType: String, periodStart: String) async throws -> YearbookSnapshot {
        try await send(
            APIRequest(
                path: "/v1/yearbook",
                queryItems: [
                    URLQueryItem(name: "period_type", value: periodType),
                    URLQueryItem(name: "period_start", value: periodStart)
                ],
                maximumResponseBytes: 12 * 1_024 * 1_024
            )
        )
    }

    func saveYearbookEdits(
        periodType: String,
        periodStart: String,
        request: YearbookEditRequest
    ) async throws {
        _ = try await send(
            APIRequest<FeatureActionResponse>(
                method: .put,
                path: "/v1/yearbook/\(try apiPathSegment(periodType))/\(try apiPathSegment(periodStart))",
                body: try JSONEncoder.hikeJournal.encode(request)
            )
        )
    }

    func enrichWeather(hikeID: String, force: Bool) async throws -> WeatherSnapshot {
        try await send(
            APIRequest(
                method: .post,
                path: "/v1/hikes/\(try apiPathSegment(hikeID))/weather",
                queryItems: [URLQueryItem(name: "force", value: force ? "true" : "false")],
                body: Data("{}".utf8),
                timeoutInterval: 60
            )
        )
    }

    func species() async throws -> [SpeciesRecord] {
        try await send(APIRequest(path: "/v1/species", maximumResponseBytes: 16 * 1_024 * 1_024))
    }

    func speciesDetail(key: String) async throws -> SpeciesRecord {
        try await send(
            APIRequest(path: "/v1/species/detail", queryItems: [URLQueryItem(name: "key", value: key)])
        )
    }

    func fieldChecklists() async throws -> FieldChecklistSnapshot {
        try await send(APIRequest(path: "/v1/field-checklists"))
    }

    func syncFieldChecklists(_ operations: [FieldChecklistOperation]) async throws -> FieldChecklistOperationBatchResponse {
        try await send(
            APIRequest(
                method: .post,
                path: "/v1/field-checklists/sync",
                body: try JSONEncoder.hikeJournal.encode(FieldChecklistOperationBatch(operations: operations))
            )
        )
    }

    func startInatUpdateCheck() async throws -> InatUpdateJob {
        try await send(APIRequest(method: .post, path: "/v1/inat/updates/check", body: Data("{}".utf8)))
    }

    func continueInatUpdateCheck(jobID: String) async throws -> InatUpdateJob {
        try await send(
            APIRequest(
                method: .post,
                path: "/v1/inat/updates/\(try apiPathSegment(jobID))/continue",
                body: Data("{}".utf8)
            )
        )
    }

    func inatUpdateCheck(jobID: String) async throws -> InatUpdateJob {
        try await send(APIRequest(path: "/v1/inat/updates/\(try apiPathSegment(jobID))"))
    }

    func decideInatUpdate(_ request: InatUpdateDecisionRequest) async throws -> InatUpdateDecisionResponse {
        try await send(
            APIRequest(
                method: .post,
                path: "/v1/inat/updates/decision",
                body: try JSONEncoder.hikeJournal.encode(request)
            )
        )
    }

    func sightings() async throws -> [Sighting] {
        try await send(APIRequest(path: "/v1/sightings", maximumResponseBytes: 12 * 1_024 * 1_024))
    }

    func mapRoutes() async throws -> [MapRoute] {
        try await send(APIRequest(path: "/v1/routes", maximumResponseBytes: 12 * 1_024 * 1_024))
    }

    func discoveryAreas(query: String) async throws -> [DiscoveryArea] {
        try await send(
            APIRequest(path: "/v1/discovery/areas", queryItems: [URLQueryItem(name: "q", value: query)])
        )
    }

    func nearbySpecies(
        areaID: String?,
        date: String,
        radiusKM: Int,
        iconicTaxa: [String],
        latitude: Double?,
        longitude: Double?,
        limit: Int
    ) async throws -> NearbySpecies {
        var query = [
            URLQueryItem(name: "date", value: date),
            URLQueryItem(name: "radius_km", value: String(radiusKM)),
            URLQueryItem(name: "limit", value: String(limit)),
        ]
        if let areaID, !areaID.isEmpty {
            query.append(URLQueryItem(name: "area_id", value: areaID))
        } else if let latitude, let longitude {
            query += [
                URLQueryItem(name: "lat", value: String(roundedDiscoveryCoordinate(latitude))),
                URLQueryItem(name: "lng", value: String(roundedDiscoveryCoordinate(longitude))),
                URLQueryItem(name: "area_name", value: "Current area"),
            ]
        }
        if !iconicTaxa.isEmpty {
            query.append(URLQueryItem(name: "iconic_taxon", value: iconicTaxa.joined(separator: ",")))
        }
        return try await send(APIRequest(path: "/v1/discovery/nearby", queryItems: query))
    }

    func quests() async throws -> [FieldQuest] {
        try await send(APIRequest(path: "/v1/discovery/quests"))
    }

    func quest(id: String) async throws -> FieldQuest {
        try await send(APIRequest(path: "/v1/discovery/quests/\(try apiPathSegment(id))"))
    }

    func createQuest(_ draft: SpeciesQuestDraft) async throws -> FieldQuest {
        try await send(
            APIRequest(
                method: .post,
                path: "/v1/discovery/quests",
                body: try JSONEncoder.hikeJournal.encode(draft),
                timeoutInterval: 60
            )
        )
    }

    func updateQuest(id: String, update: SpeciesQuestUpdate) async throws -> FieldQuest {
        try await send(
            APIRequest(
                method: .patch,
                path: "/v1/discovery/quests/\(try apiPathSegment(id))",
                body: try JSONEncoder.hikeJournal.encode(update)
            )
        )
    }

    func deleteQuest(id: String) async throws {
        let response: DeletedResourceResponse = try await send(
            APIRequest(method: .delete, path: "/v1/discovery/quests/\(try apiPathSegment(id))")
        )
        guard response.deleted else { throw APIClientError.responseDecodingFailed }
    }

    func questSightings(questID: String, taxonID: Int64) async throws -> QuestSightingsMap {
        try await send(
            APIRequest(
                path: "/v1/discovery/quests/\(try apiPathSegment(questID))/sightings",
                queryItems: [URLQueryItem(name: "taxon_id", value: String(taxonID))]
            )
        )
    }

    func nearbySightings(nearby: NearbySpecies, taxonID: Int64) async throws -> QuestSightingsMap {
        var query = [
            URLQueryItem(name: "taxon_id", value: String(taxonID)),
            URLQueryItem(name: "date", value: nearby.targetDate),
            URLQueryItem(name: "radius_km", value: String(nearby.radiusKm)),
        ]
        if !nearby.areaId.isEmpty {
            query.append(URLQueryItem(name: "area_id", value: nearby.areaId))
        } else if let latitude = nearby.latitude, let longitude = nearby.longitude {
            query += [
                URLQueryItem(name: "lat", value: String(roundedDiscoveryCoordinate(latitude))),
                URLQueryItem(name: "lng", value: String(roundedDiscoveryCoordinate(longitude))),
                URLQueryItem(name: "area_name", value: nearby.areaName),
            ]
        }
        return try await send(APIRequest(path: "/v1/discovery/nearby/sightings", queryItems: query))
    }

    func reviewQueue() async throws -> [ReviewItem] {
        try await send(APIRequest(path: "/v1/species/review"))
    }

    func requestReviewRecommendation(photoID: String) async throws -> ReviewItem {
        try await send(
            APIRequest(
                method: .post,
                path: "/v1/species/review/\(try apiPathSegment(photoID))/recommendation",
                body: Data("{}".utf8),
                timeoutInterval: 60
            )
        )
    }

    func startReviewBatch(
        groups: [[String]],
        clientRequestID: String
    ) async throws -> ReviewBatchStatus {
        try await send(
            APIRequest(
                method: .post,
                path: "/v1/species/review/batch-recommendation/start",
                body: try jsonBody([
                    "groups": groups.map { ["photo_ids": $0] },
                    "client_request_id": clientRequestID,
                ])
            )
        )
    }

    func reviewBatchStatus(jobID: String) async throws -> ReviewBatchStatus {
        try await send(
            APIRequest(
                path: "/v1/species/review/batch-recommendation/\(try apiPathSegment(jobID))"
            )
        )
    }

    func cancelReviewBatch(jobID: String) async throws -> ReviewBatchStatus {
        try await send(
            APIRequest(
                method: .post,
                path: "/v1/species/review/batch-recommendation/\(try apiPathSegment(jobID))/cancel",
                body: Data("{}".utf8)
            )
        )
    }

    func decideReview(
        photoID: String,
        observationID: String?,
        action: String,
        candidate: ReviewCandidate?
    ) async throws -> ReviewDecisionResponse {
        var payload: [String: Any] = [
            "action": action,
            "observation_id": observationID ?? NSNull(),
        ]
        if let candidate {
            let candidatePayload: [String: Any] = [
                "taxon_id": candidate.taxonId.map { $0 as Any } ?? NSNull(),
                "common_name": candidate.commonName,
                "scientific_name": candidate.scientificName,
                "confidence": normalizedReviewConfidence(candidate.confidence).map { $0 as Any } ?? NSNull(),
            ]
            payload["candidate"] = candidatePayload
        }
        return try await send(
            APIRequest(
                method: .post,
                path: "/v1/species/review/\(try apiPathSegment(photoID))/decision",
                body: try jsonBody(payload),
                timeoutInterval: 60
            )
        )
    }

    func publishQueue() async throws -> PublishQueue {
        try await send(APIRequest(path: "/v1/species/publish"))
    }

    func publishObservation(id: String, options: PublishOptions) async throws -> PublishItem {
        var payload = try jsonObject(options)
        payload["acknowledged_public"] = true
        return try await send(
            APIRequest(
                method: .post,
                path: "/v1/species/publish/\(try apiPathSegment(id))",
                body: try jsonBody(payload),
                timeoutInterval: 90
            )
        )
    }

    func startPublishBatch(
        groups: [[String]],
        options: PublishOptions,
        clientRequestID: String
    ) async throws -> PublishBatchStatus {
        try await send(
            APIRequest(
                method: .post,
                path: "/v1/species/publish/batch/start",
                body: try jsonBody([
                    "acknowledged_public": true,
                    "groups": groups.map { ["observation_ids": $0] },
                    "client_request_id": clientRequestID,
                    "description": options.description,
                    "tags": options.tags,
                    "geoprivacy": options.geoprivacy,
                    "captive": options.captive,
                ])
            )
        )
    }

    func publishBatchStatus(jobID: String) async throws -> PublishBatchStatus {
        try await send(
            APIRequest(path: "/v1/species/publish/batch/\(try apiPathSegment(jobID))")
        )
    }

    func cancelPublishBatch(jobID: String) async throws -> PublishBatchStatus {
        try await send(
            APIRequest(
                method: .post,
                path: "/v1/species/publish/batch/\(try apiPathSegment(jobID))/cancel",
                body: Data("{}".utf8)
            )
        )
    }

    func inaturalistAuthorizationURL() async throws -> URL {
        let response: InaturalistAuthorizationResponse = try await send(
            APIRequest(path: "/v1/inat/oauth/start")
        )
        return response.authorizeURL
    }

    private func apiPathSegment(_ value: String) throws -> String {
        let clean = value.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !clean.isEmpty, clean.utf8.count <= 256 else {
            throw APIClientError.invalidRequestPath
        }
        let allowed = CharacterSet.alphanumerics.union(CharacterSet(charactersIn: "-._~"))
        guard let encoded = clean.addingPercentEncoding(withAllowedCharacters: allowed) else {
            throw APIClientError.invalidRequestPath
        }
        return encoded
    }

    private func jsonBody(_ value: [String: Any]) throws -> Data {
        guard JSONSerialization.isValidJSONObject(value) else {
            throw APIClientError.requestEncodingFailed
        }
        do {
            return try JSONSerialization.data(withJSONObject: value, options: [.sortedKeys])
        } catch {
            throw APIClientError.requestEncodingFailed
        }
    }

    private func jsonObject<Value: Encodable>(_ value: Value) throws -> [String: Any] {
        do {
            let data = try JSONEncoder.hikeJournal.encode(value)
            guard let object = try JSONSerialization.jsonObject(with: data) as? [String: Any] else {
                throw APIClientError.requestEncodingFailed
            }
            return object
        } catch let error as APIClientError {
            throw error
        } catch {
            throw APIClientError.requestEncodingFailed
        }
    }
}

private extension JSONEncoder {
    static var hikeJournal: JSONEncoder {
        let encoder = JSONEncoder()
        encoder.keyEncodingStrategy = .convertToSnakeCase
        return encoder
    }
}
