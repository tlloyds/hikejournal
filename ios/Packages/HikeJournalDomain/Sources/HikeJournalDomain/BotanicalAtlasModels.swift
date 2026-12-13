import Foundation

public struct PersonalCoverageSegment: Codable, Equatable, Sendable, Identifiable {
    public let id: String
    public let state: String
    public let distanceMeters: Double
    public let coordinates: [RoutePoint]

    public init(from decoder: Decoder) throws {
        let values = try decoder.domainContainer()
        id = values.string("id")
        state = values.string("state")
        distanceMeters = values.double("distanceMeters")
        coordinates = try values.array(RoutePoint.self, "coordinates")
    }
}

public struct PersonalCoverage: Codable, Equatable, Sendable {
    public let hikeId: String
    public let status: String
    public let reliable: Bool
    public let firstVisitUncertain: Bool
    public let newGroundMiles: Double
    public let currentTraveledMiles: Double
    public let uniqueRecordedMilesNearby: Double
    public let traveledMilesNearby: Double
    public let nearbyPriorRouteCount: Int
    public let mappedTrailGapAvailable: Bool
    public let guidance: String
    public let segments: [PersonalCoverageSegment]

    public init(from decoder: Decoder) throws {
        let values = try decoder.domainContainer()
        hikeId = values.string("hikeId")
        status = values.string("status")
        reliable = values.boolean("reliable")
        firstVisitUncertain = values.boolean("firstVisitUncertain")
        newGroundMiles = values.double("newGroundMiles")
        currentTraveledMiles = values.double("currentTraveledMiles")
        uniqueRecordedMilesNearby = values.double("uniqueRecordedMilesNearby")
        traveledMilesNearby = values.double("traveledMilesNearby")
        nearbyPriorRouteCount = values.integer("nearbyPriorRouteCount")
        mappedTrailGapAvailable = values.boolean("mappedTrailGapAvailable")
        guidance = values.string("guidance")
        segments = try values.array(PersonalCoverageSegment.self, "segments")
    }
}

public struct BotanicalAtlasPhoto: Codable, Equatable, Sendable, Identifiable {
    public let id: String
    public let url: String
    public let caption: String
    public let takenAt: String?
    public let hikeId: String?

    public init(from decoder: Decoder) throws {
        let values = try decoder.domainContainer()
        id = values.string("id")
        url = values.string("url")
        caption = values.string("caption")
        takenAt = values.optionalString("takenAt")
        hikeId = values.optionalString("hikeId")
    }
}

public struct BotanicalAtlasSpecies: Codable, Equatable, Sendable, Identifiable {
    public let speciesKey: String
    public let taxonId: Int64?
    public let commonName: String
    public let scientificName: String
    public let firstDate: String?
    public let latestDate: String?
    public let months: [Int]
    public let phenophases: [String]
    public let visitCount: Int
    public let photos: [BotanicalAtlasPhoto]
    public let uncertainPhotos: [BotanicalAtlasPhoto]
    public let ecologyLabel: String
    public let ecologyRegionCode: String
    public let ecologyPlaceName: String
    public let ecologySource: String
    public let ecologySourceURL: String

    public var id: String { speciesKey }

    public init(from decoder: Decoder) throws {
        let values = try decoder.domainContainer()
        speciesKey = values.string("speciesKey")
        taxonId = values.optionalInt64("taxonId")
        commonName = values.string("commonName", default: "Unknown species")
        scientificName = values.string("scientificName")
        firstDate = values.optionalString("firstDate")
        latestDate = values.optionalString("latestDate")
        months = try values.array(Int.self, "months")
        phenophases = try values.array(String.self, "phenophases")
        visitCount = values.integer("visitCount")
        photos = try values.array(BotanicalAtlasPhoto.self, "photos")
        uncertainPhotos = try values.array(BotanicalAtlasPhoto.self, "uncertainPhotos")
        ecologyLabel = values.string("ecologyLabel", default: "unknown")
        ecologyRegionCode = values.string("ecologyRegionCode")
        ecologyPlaceName = values.string("ecologyPlaceName")
        ecologySource = values.string("ecologySource")
        ecologySourceURL = values.string("ecologySourceUrl")
    }
}

public struct BotanicalAtlasCooccurrence: Codable, Equatable, Sendable {
    public let speciesKeys: [String]
    public let jointVisitCount: Int

    public init(from decoder: Decoder) throws {
        let values = try decoder.domainContainer()
        speciesKeys = try values.array(String.self, "speciesKeys")
        jointVisitCount = values.integer("jointVisitCount")
    }
}

public struct BotanicalAtlasCell: Codable, Equatable, Sendable, Identifiable {
    public let cellId: String
    public let gridX: Int
    public let gridY: Int
    public let centerLatitude: Double
    public let centerLongitude: Double
    public let speciesCount: Int
    public let visitCount: Int
    public let everydayCount: Int
    public let uncertainCount: Int
    public let routeMeters: Double
    public let species: [BotanicalAtlasSpecies]
    public let cooccurrences: [BotanicalAtlasCooccurrence]

    public var id: String { cellId }

    public init(from decoder: Decoder) throws {
        let values = try decoder.domainContainer()
        cellId = values.string("cellId")
        gridX = values.integer("gridX")
        gridY = values.integer("gridY")
        centerLatitude = values.double("centerLatitude")
        centerLongitude = values.double("centerLongitude")
        speciesCount = values.integer("speciesCount")
        visitCount = values.integer("visitCount")
        everydayCount = values.integer("everydayCount")
        uncertainCount = values.integer("uncertainCount")
        routeMeters = values.double("routeMeters")
        species = try values.array(BotanicalAtlasSpecies.self, "species")
        cooccurrences = try values.array(BotanicalAtlasCooccurrence.self, "cooccurrences")
    }
}

public struct BotanicalAtlasUnlocatedEvidence: Codable, Equatable, Sendable, Identifiable {
    public let speciesKey: String
    public let commonName: String
    public let scientificName: String
    public let date: String?
    public let placeName: String
    public let photo: BotanicalAtlasPhoto?

    public var id: String { photo?.id ?? speciesKey + (date ?? "") }

    public init(from decoder: Decoder) throws {
        let values = try decoder.domainContainer()
        speciesKey = values.string("speciesKey")
        commonName = values.string("commonName", default: "Unknown species")
        scientificName = values.string("scientificName")
        date = values.optionalString("date")
        placeName = values.string("placeName")
        photo = try values.optionalValue(BotanicalAtlasPhoto.self, "photo")
    }
}

public struct BotanicalAtlasPlaceSummary: Codable, Equatable, Sendable, Identifiable {
    public let id: String
    public let name: String
    public let photoObservationCount: Int
    public let speciesCount: Int
    public let visitCount: Int

    public init(from decoder: Decoder) throws {
        let values = try decoder.domainContainer()
        id = values.string("id")
        name = values.string("name")
        photoObservationCount = values.integer("photoObservationCount")
        speciesCount = values.integer("speciesCount")
        visitCount = values.integer("visitCount")
    }
}

public struct BotanicalAtlasSnapshot: Codable, Equatable, Sendable {
    public let year: Int?
    public let month: Int?
    public let taxonId: Int64?
    public let phenophase: String?
    public let ecologyStatus: String?
    public let offset: Int
    public let limit: Int
    public let gridMeters: Double
    public let totalCellCount: Int
    public let assignedPhotoObservations: Int
    public let uncertainPhotoObservations: Int
    public let unlocatedPhotoObservations: Int
    public let routeCoverageComplete: Bool
    public let cells: [BotanicalAtlasCell]
    public let unlocatedEvidence: [BotanicalAtlasUnlocatedEvidence]
    public let placesWithoutCoordinates: [BotanicalAtlasPlaceSummary]
    public let guidance: String

    public init(from decoder: Decoder) throws {
        let values = try decoder.domainContainer()
        let filters = try values.optionalValue(AtlasFilters.self, "filters")
        year = filters?.year
        month = filters?.month
        taxonId = filters?.taxonId
        phenophase = filters?.phenophase
        ecologyStatus = filters?.ecologyStatus
        offset = values.integer("offset")
        limit = values.integer("limit", default: 100)
        gridMeters = values.double("gridMeters", default: 100)
        totalCellCount = values.integer("totalCellCount")
        assignedPhotoObservations = values.integer("assignedPhotoObservations")
        uncertainPhotoObservations = values.integer("uncertainPhotoObservations")
        unlocatedPhotoObservations = values.integer("unlocatedPhotoObservations")
        routeCoverageComplete = values.boolean("routeCoverageComplete", default: true)
        cells = try values.array(BotanicalAtlasCell.self, "cells")
        unlocatedEvidence = try values.array(BotanicalAtlasUnlocatedEvidence.self, "unlocatedEvidence")
        placesWithoutCoordinates = try values.array(BotanicalAtlasPlaceSummary.self, "placesWithoutCoordinates")
        guidance = values.string("guidance")
    }
}

private struct AtlasFilters: Decodable {
    let year: Int?
    let month: Int?
    let taxonId: Int64?
    let phenophase: String?
    let ecologyStatus: String?

    init(from decoder: Decoder) throws {
        let values = try decoder.domainContainer()
        year = values.optionalInteger("year")
        month = values.optionalInteger("month")
        taxonId = values.optionalInt64("taxonId")
        phenophase = values.optionalString("phenophase")
        ecologyStatus = values.optionalString("ecologyStatus")
    }
}
