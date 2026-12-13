import AVKit
import Foundation
import HikeJournalDomain
import HikeJournalPersistence
import SwiftUI
import UIKit
import UniformTypeIdentifiers

struct JournalLibraryView: View {
    @ObservedObject var model: AppModel
    @ObservedObject private var authentication: AuthenticationStore
    @ObservedObject private var journal: JournalStore
    @State private var search = ""
    @State private var scope: JournalScope = .current
    @State private var path: [String] = []
    @State private var showingEditor = false
    @State private var showingEverydayMedia = false
    @State private var showingPlaces = false
    @State private var showingMedals = false
    @State private var showingYearbook = false
    @State private var pendingEverydayPhoto: Photo?
    @State private var inspectingEverydayPhoto: Photo?

    init(model: AppModel) {
        self.model = model
        _authentication = ObservedObject(wrappedValue: model.authentication)
        _journal = ObservedObject(wrappedValue: model.journal)
    }

    var body: some View {
        NavigationStack(path: $path) {
            ZStack {
                ParchmentBackground()
                content
            }
            .navigationTitle("HikeJournal")
            .navigationBarTitleDisplayMode(.inline)
            .searchable(text: $search, prompt: "Search hikes and places")
            .refreshable { await journal.refreshHikes() }
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Menu {
                        Picker("Journal scope", selection: $scope) {
                            ForEach(JournalScope.allCases) { scope in
                                Label(scope.title, systemImage: scope.symbol).tag(scope)
                            }
                        }
                        Divider()
                        Button {
                            showingPlaces = true
                        } label: {
                            Label("Places & conditions", systemImage: "mappin.and.ellipse")
                        }
                        Button {
                            showingMedals = true
                        } label: {
                            Label("Trail medals", systemImage: "medal.fill")
                        }
                        Button {
                            showingYearbook = true
                        } label: {
                            Label("Yearbook · last month", systemImage: "calendar")
                        }
                    } label: {
                        Label(scope.title, systemImage: "line.3.horizontal.decrease.circle")
                    }
                    .accessibilityLabel("Journal filter, \(scope.title)")
                }
                ToolbarItemGroup(placement: .topBarTrailing) {
                    Menu {
                        Button("Add a journal", systemImage: "book.closed") {
                            showingEditor = true
                        }
                        .disabled(!journal.quotaAllowsNewHike || !isSignedIn)
                        Button("Add everyday observation", systemImage: "camera") {
                            showingEverydayMedia = true
                        }
                        .disabled(!isSignedIn || journal.remainingMediaAllowance == 0)
                    } label: {
                        Image(systemName: "plus")
                    }
                    .accessibilityLabel("Add a journal or everyday observation")

                    Button {
                        model.openSettings()
                    } label: {
                        Image(systemName: "person.crop.circle")
                    }
                    .accessibilityLabel("Account and settings")
                }
            }
            .navigationDestination(for: String.self) { hikeID in
                JournalHikeDetailView(model: model, hikeID: hikeID)
            }
            .sheet(isPresented: $showingEditor) {
                HikeEditorSheet(journal: journal, existing: nil) { draft, routeURL in
                    guard let hikeID = await journal.createHike(draft) else { return false }
                    guard let routeURL else { return true }
                    return await journal.queueRouteImport(fileURL: routeURL, hikeID: hikeID)
                }
            }
            .sheet(isPresented: $showingEverydayMedia) {
                PhotoLibraryBrowser(selectionLimit: journal.remainingMediaAllowance) { identifiers in
                    try await journalMediaImport(identifiers, into: EVERYDAY_JOURNAL_ID)
                }
                .presentationDetents([.large])
                .presentationDragIndicator(.visible)
            }
            .sheet(item: $inspectingEverydayPhoto) { photo in
                JournalMediaDetailView(
                    journal: journal,
                    seed: photo,
                    hikeID: EVERYDAY_JOURNAL_ID,
                    isCover: journal.details[EVERYDAY_JOURNAL_ID]?.coverPhotoId == photo.id
                )
            }
            .sheet(isPresented: $showingPlaces) {
                PlacesWorkspaceView(model: model)
            }
            .sheet(isPresented: $showingMedals) {
                TrailMedalsView(model: model)
            }
            .sheet(isPresented: $showingYearbook) {
                YearbookView(journal: journal)
            }
            .alert(
                "Journal needs attention",
                isPresented: Binding(
                    get: { journal.errorMessage != nil },
                    set: { if !$0 { journal.clearError() } }
                )
            ) {
                Button("OK") { journal.clearError() }
            } message: {
                Text(journal.errorMessage ?? "")
            }
            .onChange(of: model.pendingDeepLink) { _, link in
                guard case .hike(let id) = link else { return }
                path = [id.uuidString.lowercased()]
                model.consumeDeepLink()
            }
            .onChange(of: showingEverydayMedia) { _, isShowing in
                guard !isShowing, let photo = pendingEverydayPhoto else { return }
                pendingEverydayPhoto = nil
                inspectingEverydayPhoto = photo
            }
        }
    }

    private func journalMediaImport(_ identifiers: [String], into hikeID: String) async throws {
        let existingPhotoIDs = Set(
            (journal.details[hikeID] ?? journal.hikes.first { $0.id == hikeID })?.photos.map(\.id) ?? []
        )
        await journalMediaStore.importAssets(
            identifiers,
            into: hikeID,
            queueForReview: hikeID == EVERYDAY_JOURNAL_ID
        )
        if let message = journalMediaStore.errorMessage { throw JournalMediaError(message: message) }

        // The media queue drains before importAssets returns when the app is
        // online. Reload once here so an everyday upload can open directly in
        // the same field-photo review used by an existing journal photo. If a
        // weak connection has not made the server photo visible yet, retry a
        // few times without blocking the durable queued upload.
        if hikeID == EVERYDAY_JOURNAL_ID {
            for attempt in 0..<4 {
                await journal.loadHike(id: hikeID, force: true)
                if let photo = journal.details[hikeID]?.photos.last(where: { !existingPhotoIDs.contains($0.id) }) {
                    pendingEverydayPhoto = photo
                    break
                }
                if attempt < 3 {
                    try? await Task.sleep(nanoseconds: 350_000_000)
                }
            }
        } else {
            // Do not hold the Photos picker open while a large journal is
            // reloaded. The import is already durable once it is queued.
            Task { await journal.loadHike(id: hikeID, force: true) }
        }
        Task { await journal.refreshHikes() }
    }

    private var journalMediaStore: MediaAttachmentStore { model.media }

    @ViewBuilder
    private var content: some View {
        switch authentication.phase {
        case .restoring:
            ProgressView("Opening your field journal…")
                .font(HikeJournalTheme.body())
                .tint(HikeJournalTheme.trailText)
        case .signedOut:
            AccountView(
                authentication: authentication,
                storefront: model.storefront,
                webBaseURL: model.configuration.webBaseURL
            )
        case .signedIn:
            if journal.isRefreshingHikes && journal.hikes.isEmpty {
                ProgressView("Gathering your hikes…")
                    .font(HikeJournalTheme.body())
                    .tint(HikeJournalTheme.trailText)
            } else if visibleHikes.isEmpty {
                emptyJournal
            } else {
                journalList
            }
        }
    }

    private var emptyJournal: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                Text("HikeJournal")
                    .font(HikeJournalTheme.display(46, relativeTo: .largeTitle))
                    .foregroundStyle(HikeJournalTheme.moss)
                Text("Hikes, Photos, and Observations")
                    .font(HikeJournalTheme.body(18))
                    .foregroundStyle(HikeJournalTheme.inkMuted)
                    .padding(.top, 2)
                Divider().overlay(HikeJournalTheme.line).padding(.vertical, 25)
                TrailNotebookIllustration()
                    .frame(height: 178)
                Text(search.isEmpty ? "Getting Started" : "No field pages match.")
                    .font(HikeJournalTheme.display(33, relativeTo: .title))
                    .foregroundStyle(HikeJournalTheme.ink)
                    .padding(.top, 24)
                Text(search.isEmpty
                     ? "Record an outing or add one after the trail. Routes, photos, and notes will stay together here."
                     : "Try a different hike title, date, or place.")
                    .font(HikeJournalTheme.body())
                    .foregroundStyle(HikeJournalTheme.inkMuted)
                    .padding(.top, 8)
                if search.isEmpty {
                    HStack(spacing: 12) {
                        Button("Add a journal") { showingEditor = true }
                            .buttonStyle(TrailButtonStyle())
                        Button("Record") { model.openRecording() }
                            .buttonStyle(.bordered)
                            .tint(HikeJournalTheme.moss)
                    }
                    .padding(.top, 24)
                }
            }
            .padding(24)
        }
        .scrollIndicators(.hidden)
    }

    private var journalList: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 0) {
                VStack(alignment: .leading, spacing: 3) {
                    Text("HikeJournal")
                        .font(HikeJournalTheme.display(38, relativeTo: .largeTitle))
                        .foregroundStyle(HikeJournalTheme.moss)
                    Text(listSummary)
                        .font(HikeJournalTheme.body(16))
                        .foregroundStyle(HikeJournalTheme.inkMuted)
                }
                .padding(.horizontal, 22)
                .padding(.top, 14)
                .padding(.bottom, 18)

                if let message = journal.statusMessage {
                    Label(message, systemImage: "icloud.slash")
                        .font(HikeJournalTheme.body(14))
                        .foregroundStyle(HikeJournalTheme.inkMuted)
                        .padding(.horizontal, 22)
                        .padding(.bottom, 14)
                        .accessibilityElement(children: .combine)
                }

                ForEach(visibleHikes) { hike in
                    NavigationLink(value: hike.id) {
                        JournalRow(hike: hike)
                    }
                    .buttonStyle(.plain)
                    .contextMenu {
                        Button(hike.isArchived ? "Return to journal" : "Archive") {
                            Task { await journal.setArchived(id: hike.id, archived: !hike.isArchived) }
                        }
                        ShareLink(item: shareText(hike))
                        Button("Delete", role: .destructive) {
                            Task { await journal.deleteHike(id: hike.id) }
                        }
                    }
                    Divider().overlay(HikeJournalTheme.line).padding(.leading, 22)
                }
            }
            .padding(.bottom, 42)
        }
        .scrollIndicators(.hidden)
        .scrollDisabled(false)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        .animation(.snappy(duration: 0.34), value: visibleHikes.map(\.id))
    }

    private var visibleHikes: [Hike] {
        let matchingHikes = journal.hikes.filter { hike in
            let scopeMatches = switch scope {
            case .current: !hike.isArchived
            case .archived: hike.isArchived
            case .all: true
            }
            guard scopeMatches else { return false }
            let query = search.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !query.isEmpty else { return true }
            return [hike.title, hike.locationName, hike.primaryLocationName, hike.notes, hike.hikeDate]
                .contains { $0.localizedCaseInsensitiveContains(query) }
        }

        let everyday = matchingHikes.first { $0.isStandalone || $0.id == EVERYDAY_JOURNAL_ID }
        let hikes = matchingHikes
            .filter { !$0.isStandalone && $0.id != EVERYDAY_JOURNAL_ID }
            .sorted {
                if $0.hikeDate != $1.hikeDate { return $0.hikeDate > $1.hikeDate }
                return $0.title.localizedCaseInsensitiveCompare($1.title) == .orderedAscending
            }

        guard let mostRecent = hikes.first else {
            return everyday.map { [$0] } ?? []
        }
        return [mostRecent]
            + (everyday.map { [$0] } ?? [])
            + Array(hikes.dropFirst())
    }

    private var listSummary: String {
        let count = visibleHikes.count
        let offline = journal.showingCachedData ? " · saved offline copy" : ""
        return "\(count) \(count == 1 ? "field page" : "field pages")\(offline)"
    }

    private var isSignedIn: Bool {
        if case .signedIn = authentication.phase { return true }
        return false
    }

    private func shareText(_ hike: Hike) -> String {
        var parts = [hike.title, JournalDate.display(hike.hikeDate)]
        if !hike.locationName.isEmpty { parts.append(hike.locationName) }
        if let miles = hike.distanceMiles { parts.append(String(format: "%.2f miles", miles)) }
        if !hike.notes.isEmpty { parts.append(hike.notes) }
        parts.append("Kept in HikeJournal")
        return parts.joined(separator: "\n")
    }
}

private enum JournalScope: String, CaseIterable, Identifiable {
    case current
    case archived
    case all

    var id: String { rawValue }
    var title: String {
        switch self {
        case .current: "Current"
        case .archived: "Archived"
        case .all: "All"
        }
    }
    var symbol: String {
        switch self {
        case .current: "book.closed"
        case .archived: "archivebox"
        case .all: "books.vertical"
        }
    }
}

private struct JournalRow: View {
    let hike: Hike

    var body: some View {
        HStack(spacing: 16) {
            JournalRemoteImage(
                urlString: hike.coverThumbnailUrl.isEmpty ? hike.coverUrl : hike.coverThumbnailUrl,
                fallback: "figure.hiking"
            )
                .frame(width: 88, height: 92)
                .clipped()
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 5) {
                HStack(alignment: .firstTextBaseline, spacing: 7) {
                    Text(hike.title)
                        .font(HikeJournalTheme.display(23, relativeTo: .title3))
                        .foregroundStyle(HikeJournalTheme.ink)
                        .lineLimit(2)
                    if hike.syncState != "synced" {
                        Image(systemName: "arrow.triangle.2.circlepath")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(HikeJournalTheme.trailText)
                            .accessibilityLabel("Waiting to sync")
                    }
                }
                Text(JournalDate.display(hike.hikeDate))
                    .font(HikeJournalTheme.label(13, relativeTo: .subheadline))
                    .foregroundStyle(HikeJournalTheme.trailText)
                if !hike.locationName.isEmpty || !hike.primaryLocationName.isEmpty {
                    Label(hike.locationName.isEmpty ? hike.primaryLocationName : hike.locationName, systemImage: "mappin")
                        .font(HikeJournalTheme.body(14))
                        .foregroundStyle(HikeJournalTheme.inkMuted)
                        .lineLimit(1)
                }
                HStack(spacing: 13) {
                    if let miles = hike.distanceMiles {
                        Label(String(format: "%.1f mi", miles), systemImage: "point.topleft.down.to.point.bottomright.curvepath")
                    }
                    Label("\(hike.photoCount)", systemImage: "photo")
                    if hike.speciesCount > 0 {
                        Label("\(hike.speciesCount)", systemImage: "leaf")
                    }
                }
                .font(HikeJournalTheme.body(13))
                .foregroundStyle(HikeJournalTheme.inkMuted)
            }
            Spacer(minLength: 0)
            Image(systemName: "chevron.right")
                .font(.caption.weight(.bold))
                .foregroundStyle(HikeJournalTheme.inkMuted.opacity(0.6))
                .accessibilityHidden(true)
        }
        .padding(.horizontal, 22)
        .padding(.vertical, 13)
        .contentShape(Rectangle())
        .accessibilityElement(children: .combine)
        .accessibilityHint("Opens this journal")
    }
}

struct JournalHikeDetailView: View {
    @ObservedObject var model: AppModel
    @ObservedObject private var journal: JournalStore
    @ObservedObject private var media: MediaAttachmentStore
    let hikeID: String

    @Environment(\.dismiss) private var dismiss
    @State private var showingEditor = false
    @State private var showingMedia = false
    @State private var showingDelete = false
    @State private var showingComparison = false
    @State private var showingShare = false
    @State private var showingRouteImporter = false
    @State private var editingPhoto: Photo?
    @State private var inspectingPhoto: Photo?
    @State private var localErrorMessage: String?

    init(model: AppModel, hikeID: String) {
        self.model = model
        self.hikeID = hikeID
        _journal = ObservedObject(wrappedValue: model.journal)
        _media = ObservedObject(wrappedValue: model.media)
    }

    var body: some View {
        ZStack {
            ParchmentBackground()
            if let hike {
                detail(hike)
            } else if journal.activeLoads.contains("hike:\(hikeID)") {
                ProgressView("Opening field page…")
                    .tint(HikeJournalTheme.trailText)
            } else {
                ContentUnavailableView(
                    "Journal unavailable",
                    systemImage: "book.closed",
                    description: Text("Pull to retry when this iPhone has a connection.")
                )
            }
        }
        .navigationTitle(hike?.title ?? "Journal")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if let hike {
                ToolbarItem(placement: .topBarTrailing) {
                    Menu {
                        Button("Edit journal", systemImage: "square.and.pencil") { showingEditor = true }
                        Button("Import TCX route", systemImage: "square.and.arrow.down") {
                            showingRouteImporter = true
                        }
                        Button("Compare hikes", systemImage: "arrow.left.arrow.right") { showingComparison = true }
                        Button("Share trail keepsake", systemImage: "square.and.arrow.up") {
                            showingShare = true
                        }
                        Button(hike.isArchived ? "Return to journal" : "Archive", systemImage: "archivebox") {
                            Task { await journal.setArchived(id: hikeID, archived: !hike.isArchived) }
                        }
                        Button("Delete journal", systemImage: "trash", role: .destructive) { showingDelete = true }
                    } label: {
                        Image(systemName: "ellipsis.circle")
                    }
                    .accessibilityLabel("Journal actions")
                }
            }
        }
        .task(id: hikeID) { await journal.loadHike(id: hikeID) }
        .refreshable { await journal.loadHike(id: hikeID, force: true) }
        .sheet(isPresented: $showingEditor) {
            if let hike {
                HikeEditorSheet(journal: journal, existing: hike) { draft, _ in
                    await journal.updateHike(id: hikeID, draft: draft)
                }
            }
        }
        .sheet(isPresented: $showingMedia) {
            PhotoLibraryBrowser(selectionLimit: journal.remainingMediaAllowance) { identifiers in
                await media.importAssets(identifiers, into: hikeID)
                if let message = media.errorMessage { throw JournalMediaError(message: message) }
                // The picker should close as soon as the durable upload
                // operations are queued. Reloading a large hike here made the
                // Photos permission/add flow look frozen on device.
                Task { await journal.loadHike(id: hikeID, force: true) }
            }
        }
        .sheet(item: $editingPhoto) { photo in
            CaptionEditor(photo: photo) { caption in
                await journal.queuePhotoAction(
                    kind: .updateCaption,
                    photoID: photo.id,
                    hikeID: hikeID,
                    payload: ["caption": caption]
                )
            }
        }
        .sheet(item: $inspectingPhoto) { photo in
            JournalMediaDetailView(
                journal: journal,
                seed: photo,
                hikeID: hikeID,
                isCover: hike?.coverPhotoId == photo.id,
                photos: hike?.photos ?? [photo]
            )
        }
        .sheet(isPresented: $showingComparison) {
            HikeComparisonSheet(journal: journal, hikeID: hikeID)
        }
        .sheet(isPresented: $showingShare) {
            if let hike {
                HikeShareSheet(hike: hike)
            }
        }
        .fileImporter(
            isPresented: $showingRouteImporter,
            allowedContentTypes: routeImportTypes,
            allowsMultipleSelection: false
        ) { result in
            switch result {
            case .success(let urls):
                guard let url = urls.first else { return }
                Task {
                    if await journal.queueRouteImport(fileURL: url, hikeID: hikeID) {
                        await journal.loadHike(id: hikeID, force: true)
                    }
                }
            case .failure(let error):
                if (error as NSError).code != NSUserCancelledError {
                    localErrorMessage = error.localizedDescription
                }
            }
        }
        .confirmationDialog("Delete this journal?", isPresented: $showingDelete) {
            Button("Delete journal", role: .destructive) {
                Task {
                    if await journal.deleteHike(id: hikeID) { dismiss() }
                }
            }
            Button("Keep it", role: .cancel) {}
        } message: {
            Text("The deletion is queued safely if this iPhone is offline. Cloud quota updates after sync.")
        }
        .alert(
            "Journal needs attention",
            isPresented: Binding(
                get: { journal.errorMessage != nil || localErrorMessage != nil },
                set: {
                    if !$0 {
                        journal.clearError()
                        localErrorMessage = nil
                    }
                }
            )
        ) {
            Button("OK") {
                journal.clearError()
                localErrorMessage = nil
            }
        } message: {
            Text(localErrorMessage ?? journal.errorMessage ?? "")
        }
    }

    private var hike: Hike? {
        journal.details[hikeID] ?? journal.hikes.first { $0.id == hikeID }
    }

    private func referenceImageURL(for species: SpeciesLabel) -> String? {
        let record = journal.species.first { record in
            if let taxonID = species.taxonId, record.taxonId == taxonID { return true }
            let scientific = species.scientificName.trimmingCharacters(in: .whitespacesAndNewlines)
            return !scientific.isEmpty && record.scientificName.caseInsensitiveCompare(scientific) == .orderedSame
        }
        guard let record else { return nil }
        let url = record.coverThumbnailUrl.isEmpty ? record.coverUrl : record.coverThumbnailUrl
        return url.isEmpty ? nil : url
    }

    private func detail(_ hike: Hike) -> some View {
        GeometryReader { proxy in
            ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                hero(hike)
                VStack(alignment: .leading, spacing: 26) {
                    if !hike.notes.isEmpty {
                        JournalSection(title: "Field notes") {
                            Text(hike.notes)
                                .font(HikeJournalTheme.body(18))
                                .foregroundStyle(HikeJournalTheme.ink)
                                .textSelection(.enabled)
                        }
                    }

                    if !hike.routeSegments.isEmpty {
                        JournalSection(title: "Route") {
                            JournalRouteMap(segments: hike.routeSegments)
                                .frame(maxWidth: .infinity)
                                .frame(height: 230)
                            Text("\(hike.routeSegments.flatMap { $0 }.count) saved GPS points · \(hike.routeSegments.count) \(hike.routeSegments.count == 1 ? "segment" : "segments")")
                                .font(HikeJournalTheme.body(14))
                                .foregroundStyle(HikeJournalTheme.inkMuted)
                        }
                    }

                    JournalSection(title: "Media", actionTitle: "Add", action: { showingMedia = true }) {
                        if !hike.photos.isEmpty {
                            LazyVGrid(columns: [GridItem(.adaptive(minimum: 145), spacing: 3)], spacing: 3) {
                                ForEach(hike.photos) { photo in
                                    JournalPhotoTile(
                                        photo: photo,
                                        isCover: hike.coverPhotoId == photo.id,
                                        openDetails: { inspectingPhoto = photo },
                                        editCaption: { editingPhoto = photo },
                                        makeCover: {
                                            Task {
                                                await journal.queuePhotoAction(
                                                    kind: .setHikeCover,
                                                    photoID: photo.id,
                                                    hikeID: hikeID,
                                                    payload: ["photo_id": photo.id]
                                                )
                                            }
                                        },
                                        delete: {
                                            Task {
                                                await journal.queuePhotoAction(
                                                    kind: .deletePhoto,
                                                    photoID: photo.id,
                                                    hikeID: hikeID
                                                )
                                            }
                                        }
                                    )
                                }
                            }
                            .padding(.top, 12)
                            .frame(maxWidth: .infinity)
                        } else if hike.photoCount > 0 && journal.activeLoads.contains("hike:\(hikeID)") {
                            VStack(spacing: 10) {
                                ProgressView()
                                    .tint(HikeJournalTheme.trailText)
                                Text("Loading photos…")
                                    .font(HikeJournalTheme.body(15))
                                    .foregroundStyle(HikeJournalTheme.inkMuted)
                            }
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 42)
                        } else if hike.photoCount > 0 {
                            Label("Photos are unavailable right now.", systemImage: "photo.on.rectangle.angled")
                                .font(HikeJournalTheme.body())
                                .foregroundStyle(HikeJournalTheme.inkMuted)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .padding(.vertical, 24)
                        } else {
                            Text("Original photos and videos added here keep their Photos-library location when one exists.")
                                .font(HikeJournalTheme.body())
                                .foregroundStyle(HikeJournalTheme.inkMuted)
                        }
                        if media.isImporting {
                            ProgressView(value: media.progress) {
                                Text("Securing originals")
                            }
                            .tint(HikeJournalTheme.trailText)
                        }
                    }

                    let observations = hike.photos.flatMap { photo in
                        photo.species
                            .filter(\.hasJournalDisplayName)
                            .map { (photo: photo, species: $0) }
                    }
                    if !observations.isEmpty {
                        JournalSection(title: "Observations") {
                            ForEach(Array(observations.enumerated()), id: \.offset) { _, item in
                                Button {
                                    inspectingPhoto = item.photo
                                } label: {
                                    JournalObservationRow(
                                        photo: item.photo,
                                        species: item.species,
                                        referenceImageURL: referenceImageURL(for: item.species)
                                    )
                                }
                                .buttonStyle(.plain)
                            }
                        }
                    }

                    if !hike.isStandalone {
                        JournalSection(title: "Conditions") {
                            if let weather = hike.weather {
                                WeatherSummaryView(weather: weather)
                            } else {
                                Button {
                                    Task { await journal.enrichWeather(hikeID: hikeID) }
                                } label: {
                                    Label("Add historical weather", systemImage: "cloud.sun")
                                }
                                .buttonStyle(.bordered)
                                .tint(HikeJournalTheme.moss)
                            }
                        }
                    }

                    if !hike.fieldMarks.isEmpty {
                        JournalSection(title: "Field marks") {
                            ForEach(hike.fieldMarks) { mark in
                                HStack(alignment: .top, spacing: 12) {
                                    Image(systemName: "mappin.circle.fill")
                                        .foregroundStyle(HikeJournalTheme.trailText)
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(mark.markType.replacingOccurrences(of: "_", with: " ").capitalized)
                                            .font(HikeJournalTheme.label(15, relativeTo: .headline))
                                        if !mark.note.isEmpty {
                                            Text(mark.note).font(HikeJournalTheme.body(15))
                                        }
                                        Text(String(format: "%.5f, %.5f", mark.latitude, mark.longitude))
                                            .font(HikeJournalTheme.body(12))
                                            .foregroundStyle(HikeJournalTheme.inkMuted)
                                    }
                                }
                                .accessibilityElement(children: .combine)
                            }
                        }
                    }
                }
                .padding(22)
                .padding(.bottom, 34)
                .background(HikeJournalTheme.paper)
            }
                .frame(width: proxy.size.width, alignment: .leading)
            }
            .scrollIndicators(.hidden)
            .scrollDisabled(false)
        }
    }

    private func hero(_ hike: Hike) -> some View {
        ZStack(alignment: .bottomLeading) {
            JournalRemoteImage(urlString: hike.coverUrl, fallback: "mountain.2.fill")
                .frame(height: 285)
                .clipped()
                .overlay {
                    LinearGradient(
                        colors: [.black.opacity(0.04), .black.opacity(0.72)],
                        startPoint: .top,
                        endPoint: .bottom
                    )
                }
            VStack(alignment: .leading, spacing: 5) {
                Text(JournalDate.display(hike.hikeDate).uppercased())
                    .font(HikeJournalTheme.label(12))
                    .tracking(1.3)
                Text(hike.title)
                    .font(HikeJournalTheme.display(38, relativeTo: .largeTitle))
                if !hike.locationName.isEmpty || !hike.primaryLocationName.isEmpty {
                    Label(hike.locationName.isEmpty ? hike.primaryLocationName : hike.locationName, systemImage: "mappin")
                        .font(HikeJournalTheme.body(16))
                }
                HStack(spacing: 18) {
                    if let miles = hike.distanceMiles { Text(String(format: "%.2f miles", miles)) }
                    if let duration = hike.durationSeconds { Text(JournalDate.duration(duration)) }
                    Text("\(hike.photoCount) media")
                }
                .font(HikeJournalTheme.label(13, relativeTo: .subheadline))
            }
            .foregroundStyle(Color(red: 1, green: 0.98, blue: 0.92))
            .padding(22)
        }
        .frame(maxWidth: .infinity)
        .frame(height: 285)
        .clipped()
        .accessibilityElement(children: .combine)
    }

    private func shareText(_ hike: Hike) -> String {
        var parts = [hike.title, JournalDate.display(hike.hikeDate)]
        if !hike.locationName.isEmpty { parts.append(hike.locationName) }
        if let miles = hike.distanceMiles { parts.append(String(format: "%.2f miles", miles)) }
        if !hike.notes.isEmpty { parts.append(hike.notes) }
        parts.append("Kept in HikeJournal")
        return parts.joined(separator: "\n")
    }

    private var routeImportTypes: [UTType] {
        [UTType(filenameExtension: "tcx") ?? .xml, .xml]
    }
}

private struct HikeEditorSheet: View {
    @ObservedObject var journal: JournalStore
    @Environment(\.dismiss) private var dismiss
    @State private var title: String
    @State private var date: Date
    @State private var location: String
    @State private var locationID: String?
    @State private var distance: String
    @State private var notes: String
    @State private var routeURL: URL?
    @State private var showingRouteImporter = false
    @State private var saving = false
    @State private var errorMessage: String?

    let existing: Hike?
    let save: (HikeDraft, URL?) async -> Bool

    init(
        journal: JournalStore,
        existing: Hike?,
        save: @escaping (HikeDraft, URL?) async -> Bool
    ) {
        self.journal = journal
        self.existing = existing
        self.save = save
        _title = State(initialValue: existing?.title ?? "")
        _date = State(initialValue: JournalDate.parse(existing?.hikeDate) ?? Date())
        _location = State(initialValue: existing?.locationName ?? "")
        _locationID = State(initialValue: existing?.primaryLocationId)
        _distance = State(initialValue: existing?.distanceMiles.map { String(format: "%.2f", $0) } ?? "")
        _notes = State(initialValue: existing?.notes ?? "")
    }

    var body: some View {
        NavigationStack {
            Form {
                Section("Field page") {
                    TextField("Hike title", text: $title)
                        .textInputAutocapitalization(.words)
                    DatePicker("Date", selection: $date, displayedComponents: .date)
                    TextField("Place or trail", text: $location)
                        .textInputAutocapitalization(.words)
                        .onChange(of: location) { _, newValue in
                            let clean = newValue.trimmingCharacters(in: .whitespacesAndNewlines)
                            locationID = journal.locations.first {
                                $0.name.caseInsensitiveCompare(clean) == .orderedSame
                            }?.id
                        }
                    if existing == nil || !journal.locations.isEmpty {
                        let matches = journal.locations.filter {
                            location.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                                || $0.name.localizedCaseInsensitiveContains(location)
                        }.prefix(8)
                        if !matches.isEmpty {
                            Text("Saved places")
                                .font(HikeJournalTheme.label(12))
                                .foregroundStyle(HikeJournalTheme.trailText)
                            ForEach(Array(matches)) { savedLocation in
                                Button {
                                    location = savedLocation.name
                                    locationID = savedLocation.id
                                } label: {
                                    HStack(spacing: 10) {
                                        Image(systemName: "mappin.and.ellipse")
                                            .foregroundStyle(HikeJournalTheme.trailText)
                                        Text(savedLocation.name)
                                        Spacer()
                                        if locationID == savedLocation.id {
                                            Image(systemName: "checkmark")
                                                .foregroundStyle(HikeJournalTheme.moss)
                                        }
                                    }
                                }
                                .foregroundStyle(HikeJournalTheme.ink)
                            }
                        }
                    }
                    TextField("Distance in miles", text: $distance)
                        .keyboardType(.decimalPad)
                }
                if existing == nil {
                    Section("Route") {
                        Button {
                            showingRouteImporter = true
                        } label: {
                            Label(
                                routeURL == nil ? "Add TCX route (optional)" : "TCX route selected",
                                systemImage: routeURL == nil ? "square.and.arrow.down" : "checkmark.circle"
                            )
                        }
                        Text(routeURL == nil
                             ? "Import a .tcx or .tcx.txt file to draw this hike on the map."
                             : "The route will upload with this hike after you save it.")
                            .font(HikeJournalTheme.body(13))
                            .foregroundStyle(HikeJournalTheme.inkMuted)
                    }
                }
                Section("Notes") {
                    TextField("What do you want to remember?", text: $notes, axis: .vertical)
                        .lineLimit(6...14)
                }
                if let errorMessage {
                    Section { Text(errorMessage).foregroundStyle(HikeJournalTheme.error) }
                }
            }
            .scrollContentBackground(.hidden)
            .background(ParchmentBackground())
            .navigationTitle(existing == nil ? "New journal" : "Edit journal")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button(saving ? "Saving…" : "Save") { saveDraft() }
                        .disabled(saving || title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    }
                }
            }
            .task {
                if journal.locations.isEmpty {
                    await journal.loadLocations(state: "FL")
                }
            }
            .fileImporter(
                isPresented: $showingRouteImporter,
                allowedContentTypes: [UTType(filenameExtension: "tcx") ?? .xml, .xml],
                allowsMultipleSelection: false
            ) { result in
                switch result {
                case .success(let urls): routeURL = urls.first
                case .failure(let error):
                    if (error as NSError).code != NSUserCancelledError {
                        errorMessage = error.localizedDescription
                    }
                }
            }
        }

    private func saveDraft() {
        let cleanTitle = title.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleanTitle.isEmpty else { return }
        let miles = distance.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            ? nil : Double(distance.replacingOccurrences(of: ",", with: "."))
        if let miles, !miles.isFinite || miles < 0 {
            errorMessage = "Distance must be a positive number."
            return
        }
        saving = true
        let draft = HikeDraft(
            title: cleanTitle,
            hikeDate: JournalDate.api(date),
            distanceMiles: miles,
            locationName: location.trimmingCharacters(in: .whitespacesAndNewlines),
            notes: notes.trimmingCharacters(in: .whitespacesAndNewlines),
            locationId: locationID
        )
        Task {
            let saved = await save(draft, routeURL)
            saving = false
            if saved { dismiss() }
            else { errorMessage = "The journal could not be queued. Your existing pages are unchanged." }
        }
    }
}

private struct CaptionEditor: View {
    @Environment(\.dismiss) private var dismiss
    @State private var caption: String
    @State private var saving = false
    let photo: Photo
    let save: (String) async -> Bool

    init(photo: Photo, save: @escaping (String) async -> Bool) {
        self.photo = photo
        self.save = save
        _caption = State(initialValue: photo.caption)
    }

    var body: some View {
        NavigationStack {
            VStack(alignment: .leading, spacing: 18) {
                JournalRemoteImage(urlString: photo.url, fallback: "photo")
                    .frame(height: 250)
                    .clipped()
                TextField("What happened here?", text: $caption, axis: .vertical)
                    .lineLimit(4...9)
                    .textFieldStyle(.roundedBorder)
                Spacer()
            }
            .padding(20)
            .background(ParchmentBackground())
            .navigationTitle("Media caption")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button(saving ? "Saving…" : "Save") {
                        saving = true
                        Task {
                            if await save(caption.trimmingCharacters(in: .whitespacesAndNewlines)) { dismiss() }
                            saving = false
                        }
                    }
                    .disabled(saving)
                }
            }
        }
    }
}

private struct JournalPhotoTile: View {
    let photo: Photo
    let isCover: Bool
    let openDetails: () -> Void
    let editCaption: () -> Void
    let makeCover: () -> Void
    let delete: () -> Void

    var body: some View {
        Button(action: openDetails) {
            tile
        }
        .buttonStyle(.plain)
        .contextMenu {
            Button("Open details", systemImage: "arrow.up.left.and.arrow.down.right", action: openDetails)
            Button("Edit caption", systemImage: "text.quote", action: editCaption)
            Button("Use as cover", systemImage: "photo.badge.checkmark", action: makeCover)
            Button("Delete media", systemImage: "trash", role: .destructive, action: delete)
        }
        .accessibilityLabel(accessibilityLabel)
        .accessibilityHint("Opens media details")
    }

    private var accessibilityLabel: String {
        let speciesName = photo.journalDisplaySpecies?.journalDisplayName
        let caption = photo.caption.trimmingCharacters(in: .whitespacesAndNewlines)
        switch (speciesName, caption.isEmpty) {
        case let (.some(speciesName), false):
            return speciesName + ", " + caption
        case let (.some(speciesName), true):
            return speciesName
        case (nil, false):
            return caption
        case (nil, true):
            return tileLabel
        }
    }

    private var tileLabel: String {
        if let species = photo.journalDisplaySpecies?.journalDisplayName {
            return species
        }
        let caption = photo.caption.trimmingCharacters(in: .whitespacesAndNewlines)
        if !caption.isEmpty {
            return caption
        }
        if let date = photo.takenAt ?? photo.createdAt, !date.isEmpty {
            return JournalDate.display(date)
        }
        return "Journal media"
    }

    private var tile: some View {
        VStack(alignment: .leading, spacing: 0) {
            ZStack(alignment: .bottomLeading) {
                Color.clear.aspectRatio(1, contentMode: .fit)
                // A legacy video without a derivative gets a placeholder
                // rather than downloading the entire movie for a tile.
                JournalRemoteImage(
                    urlString: photo.thumbnailUrl.isEmpty && photo.contentType.hasPrefix("video/")
                        ? ""
                        : (photo.thumbnailUrl.isEmpty ? photo.url : photo.thumbnailUrl),
                    fallback: photo.contentType.hasPrefix("video/") ? "video" : "photo"
                )
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                if isCover || photo.contentType.hasPrefix("video/") {
                    HStack(spacing: 7) {
                        if isCover { Label("Cover", systemImage: "bookmark.fill") }
                        if photo.contentType.hasPrefix("video/") { Label("Video", systemImage: "play.fill") }
                    }
                    .font(HikeJournalTheme.label(11, relativeTo: .caption))
                    .foregroundStyle(.white)
                    .padding(8)
                }
            }
            .clipped()

            // Give every tile the same caption rail. Known species stay prominent;
            // uncategorized media falls back to its captured date so the grid never
            // develops uneven, label-less gaps while species review is incomplete.
            Text(tileLabel)
                .font(photo.journalDisplaySpecies == nil
                    ? HikeJournalTheme.body(12)
                    : HikeJournalTheme.label(13, relativeTo: .subheadline))
                .foregroundStyle(photo.journalDisplaySpecies == nil
                    ? HikeJournalTheme.inkMuted
                    : HikeJournalTheme.ink)
                .lineLimit(2)
                .multilineTextAlignment(.leading)
                .frame(maxWidth: .infinity, minHeight: 44, maxHeight: 44, alignment: .topLeading)
                .padding(.horizontal, 8)
                .padding(.vertical, 7)
        }
        .background(HikeJournalTheme.paper)
        .contentShape(Rectangle())
    }
}

private struct JournalObservationRow: View {
    let photo: Photo
    let species: SpeciesLabel
    let referenceImageURL: String?

    var body: some View {
        HStack(spacing: 13) {
            let photoURL = photo.thumbnailUrl.isEmpty ? photo.url : photo.thumbnailUrl
            JournalRemoteImage(
                urlString: photoURL.isEmpty ? (referenceImageURL ?? "") : photoURL,
                fallback: "leaf"
            )
                .frame(width: 62, height: 62)
                .clipped()
            VStack(alignment: .leading, spacing: 2) {
                Text(species.journalDisplayName)
                    .font(HikeJournalTheme.label(16, relativeTo: .headline))
                    .foregroundStyle(HikeJournalTheme.ink)
                if !species.scientificName.isEmpty {
                    Text(species.scientificName)
                        .font(HikeJournalTheme.body(13))
                        .italic()
                        .foregroundStyle(HikeJournalTheme.inkMuted)
                }
            }
            Spacer()
            Image(systemName: "chevron.right")
                .font(.caption.weight(.bold))
                .foregroundStyle(HikeJournalTheme.inkMuted.opacity(0.55))
        }
        .contentShape(Rectangle())
        .accessibilityElement(children: .combine)
        .accessibilityHint("Opens the observation")
    }
}

private struct JournalMediaDetailView: View {
    @ObservedObject var journal: JournalStore
    let seed: Photo
    let hikeID: String
    let isCover: Bool
    let initialPhotos: [Photo]

    @Environment(\.dismiss) private var dismiss
    @State private var selectedPhotoID: String
    @State private var showingCaption = false
    @State private var showingKnownSpecies = false
    @State private var showingRemoveSpecies = false
    @State private var showingDelete = false
    @State private var showingPhotoShare = false
    @State private var preparingPhotoShare = false
    @State private var photoShareFile: URL?
    @State private var photoShareCaption = ""
    @State private var photoShareError: String?
    @State private var working = false
    @State private var recommendationTask: Task<Void, Never>?
    @State private var recommendation: ReviewItem?

    init(
        journal: JournalStore,
        seed: Photo,
        hikeID: String,
        isCover: Bool,
        photos: [Photo] = []
    ) {
        self.journal = journal
        self.seed = seed
        self.hikeID = hikeID
        self.isCover = isCover
        self.initialPhotos = photos.isEmpty ? [seed] : photos
        _selectedPhotoID = State(initialValue: seed.id)
    }

    var body: some View {
        NavigationStack {
            ZStack {
                Color(red: 0.06, green: 0.10, blue: 0.08).ignoresSafeArea()
                ScrollView {
                    VStack(alignment: .leading, spacing: 0) {
                        mediaPlane
                        VStack(alignment: .leading, spacing: 16) {
                            if !currentPhoto.contentType.lowercased().hasPrefix("video/") {
                                IdentificationSafetyReminder(color: .white)
                            }
                            if let species = primarySpecies {
                                identification(species)
                            } else if let recommendation = currentRecommendation,
                                      !recommendation.candidates.isEmpty {
                                recommendationView(recommendation)
                            } else if !currentPhoto.contentType.hasPrefix("video/") {
                                unidentifiedActions
                            } else {
                                Text("Field video")
                                    .font(HikeJournalTheme.display(27, relativeTo: .title2))
                                    .foregroundStyle(.white)
                                Text("Videos keep their date and location, but species review is limited to still photos.")
                                    .font(HikeJournalTheme.body(15))
                                    .foregroundStyle(Color.white.opacity(0.72))
                            }

                            if !currentPhoto.caption.isEmpty {
                                Divider().overlay(Color.white.opacity(0.20))
                                Text(currentPhoto.caption)
                                    .font(HikeJournalTheme.body(17))
                                    .foregroundStyle(.white)
                            }

                            if let latitude = currentPhoto.latitude, let longitude = currentPhoto.longitude {
                                Label(
                                    String(format: "%.5f, %.5f", latitude, longitude),
                                    systemImage: "mappin.and.ellipse"
                                )
                                .font(HikeJournalTheme.body(14))
                                .foregroundStyle(Color.white.opacity(0.72))
                            }

                            Divider().overlay(Color.white.opacity(0.20))
                            mediaActions
                        }
                        .padding(20)
                        .padding(.bottom, 26)
                    }
                }
                .scrollIndicators(.hidden)
            }
            .navigationTitle(currentPhoto.contentType.hasPrefix("video/") ? "Field video" : "Field photo")
            .navigationBarTitleDisplayMode(.inline)
            .toolbarColorScheme(.dark, for: .navigationBar)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Done") { dismiss() }
                }
            }
            .alert(
                "iNaturalist needs attention",
                isPresented: Binding(
                    get: { journal.errorMessage != nil },
                    set: { if !$0 { journal.clearError() } }
                )
            ) {
                Button("OK") { journal.clearError() }
            } message: {
                Text(journal.errorMessage ?? "")
            }
            .sheet(isPresented: $showingCaption) {
                CaptionEditor(photo: currentPhoto) { caption in
                    await journal.queuePhotoAction(
                        kind: .updateCaption,
                        photoID: currentPhoto.id,
                        hikeID: hikeID,
                        payload: ["caption": caption]
                    )
                }
            }
            .sheet(isPresented: $showingKnownSpecies) {
                KnownSpeciesAssignmentView(
                    journal: journal,
                    photoID: currentPhoto.id,
                    hikeID: hikeID,
                    currentSpecies: currentPhoto.journalDisplaySpecies
                )
            }
            .sheet(isPresented: $showingPhotoShare) {
                if let photoShareFile {
                    HikeJournalActivityShareView(items: [photoShareFile, photoShareCaption])
                }
            }
            .confirmationDialog("Remove this species ID?", isPresented: $showingRemoveSpecies) {
                Button("Remove species ID", role: .destructive) {
                    Task {
                        if await journal.removeSpecies(photoID: currentPhoto.id, hikeID: hikeID) {
                            await journal.loadHike(id: hikeID, force: true)
                        }
                    }
                }
                Button("Keep ID", role: .cancel) {}
            } message: {
                Text("The photo will stay in your journal, but it will no longer have a species tag.")
            }
            .confirmationDialog("Delete this media item?", isPresented: $showingDelete) {
                Button("Delete from HikeJournal", role: .destructive) {
                    Task {
                        if await journal.queuePhotoAction(
                            kind: .deletePhoto,
                            photoID: currentPhoto.id,
                            hikeID: hikeID
                        ) { dismiss() }
                    }
                }
                Button("Keep it", role: .cancel) {}
            } message: {
                Text("The deletion is queued safely if this iPhone is offline.")
            }
            .onChange(of: photoIDs) { _, ids in
                if !ids.contains(selectedPhotoID) {
                    selectedPhotoID = ids.first ?? seed.id
                }
            }
        }
    }

    @ViewBuilder
    private var mediaPlane: some View {
        if photos.count > 1 {
            TabView(selection: $selectedPhotoID) {
                ForEach(photos) { photo in
                    mediaContent(photo)
                        .tag(photo.id)
                }
            }
            .tabViewStyle(.page(indexDisplayMode: .automatic))
            .frame(maxWidth: .infinity)
            .frame(height: 420)
        } else {
            mediaContent(currentPhoto)
        }
    }

    @ViewBuilder
    private func mediaContent(_ photo: Photo) -> some View {
        if photo.contentType.hasPrefix("video/"), let url = URL(string: photo.url) {
            JournalVideoPreview(url: url)
                .frame(height: 360)
        } else {
            JournalRemoteImage(urlString: photo.url, fallback: "photo")
                .scaledToFit()
                .frame(maxWidth: .infinity, minHeight: 280, maxHeight: 480)
        }
    }

    private func identification(_ species: SpeciesLabel) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(species.journalDisplayName)
                .font(HikeJournalTheme.display(32, relativeTo: .title))
                .foregroundStyle(Color(red: 0.78, green: 0.87, blue: 0.75))
            if !species.scientificName.isEmpty {
                Text(species.scientificName)
                    .font(HikeJournalTheme.body(15))
                    .italic()
                    .foregroundStyle(Color.white.opacity(0.72))
            }
            if !species.wikipediaSummary.isEmpty {
                Text("FROM WIKIPEDIA")
                    .font(HikeJournalTheme.label(11))
                    .tracking(1.2)
                    .foregroundStyle(Color(red: 0.58, green: 0.70, blue: 0.57))
                    .padding(.top, 8)
                Text(species.wikipediaSummary)
                    .font(HikeJournalTheme.body(15))
                    .foregroundStyle(Color.white.opacity(0.84))
            }
            if let url = URL(string: species.wikipediaUrl), !species.wikipediaUrl.isEmpty {
                Link("Read on Wikipedia", destination: url)
                    .font(HikeJournalTheme.label(14, relativeTo: .headline))
                    .foregroundStyle(Color(red: 0.85, green: 0.93, blue: 0.82))
            }
            Button {
                showingKnownSpecies = true
            } label: {
                Label("Edit species ID", systemImage: "pencil")
                    .frame(maxWidth: .infinity, minHeight: 44)
            }
            .buttonStyle(.bordered)
            .tint(.white)
            Button("Remove species ID", role: .destructive) {
                showingRemoveSpecies = true
            }
            .font(HikeJournalTheme.label(15, relativeTo: .headline))
            .frame(maxWidth: .infinity, minHeight: 44)
        }
    }

    private func recommendationView(_ item: ReviewItem) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("iNaturalist suggestion")
                .font(HikeJournalTheme.label(12))
                .tracking(1.1)
                .foregroundStyle(Color(red: 0.58, green: 0.70, blue: 0.57))
            ForEach(Array(item.candidates.prefix(5).enumerated()), id: \.offset) { index, candidate in
                HStack(alignment: .top, spacing: 10) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(candidate.commonName.isEmpty ? candidate.scientificName : candidate.commonName)
                            .font(HikeJournalTheme.label(16, relativeTo: .headline))
                            .foregroundStyle(.white)
                        if !candidate.scientificName.isEmpty {
                            Text(candidate.scientificName)
                                .font(HikeJournalTheme.body(13))
                                .italic()
                                .foregroundStyle(Color.white.opacity(0.72))
                        }
                        if let confidence = reviewConfidenceLabel(candidate.confidence) {
                            Text(confidence)
                                .font(HikeJournalTheme.body(12))
                                .foregroundStyle(Color.white.opacity(0.62))
                        }
                    }
                    Spacer(minLength: 8)
                    Button(index == 0 ? "Confirm" : "Choose") {
                        decideRecommendation(item: item, candidate: candidate)
                    }
                    .font(HikeJournalTheme.label(13, relativeTo: .subheadline))
                    .disabled(working)
                }
            }
            Button("Reject suggestion", role: .destructive) {
                decideRecommendation(item: item, candidate: nil, action: "reject")
            }
            .disabled(working)
        }
    }

    private func decideRecommendation(
        item: ReviewItem,
        candidate: ReviewCandidate?,
        action: String = "confirm"
    ) {
        guard !working else { return }
        working = true
        Task {
            let saved = await journal.decideReview(
                photoID: item.photo.id,
                observationID: item.observationId,
                action: action,
                candidate: candidate
            )
            if saved {
                await journal.loadHike(id: hikeID, force: true)
                recommendation = nil
            }
            working = false
        }
    }

    private var unidentifiedActions: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("Unidentified field photo")
                .font(HikeJournalTheme.display(28, relativeTo: .title2))
                .foregroundStyle(.white)
            if working {
                Button("Stop asking", role: .cancel) {
                    recommendationTask?.cancel()
                    recommendationTask = nil
                    working = false
                }
                .frame(maxWidth: .infinity, minHeight: 46)
                .buttonStyle(.borderedProminent)
                .tint(Color(red: 0.72, green: 0.82, blue: 0.69))
            } else {
                Button {
                    working = true
                    recommendationTask = Task { @MainActor in
                        defer {
                            working = false
                            recommendationTask = nil
                        }
                        recommendation = await journal.identifyPhotoWithINaturalist(
                            photoID: currentPhoto.id,
                            hikeID: hikeID
                        )
                    }
                } label: {
                    Label("Identify with iNaturalist", systemImage: "sparkle.magnifyingglass")
                        .frame(maxWidth: .infinity, minHeight: 46)
                }
                .buttonStyle(.borderedProminent)
                .tint(Color(red: 0.72, green: 0.82, blue: 0.69))
            }
            Text("The photo will be placed in Species Review with iNaturalist’s suggestion.")
                .font(HikeJournalTheme.body(13))
                .foregroundStyle(Color.white.opacity(0.72))

            Button {
                showingKnownSpecies = true
            } label: {
                Label("Assign known species", systemImage: "checkmark.seal")
                    .frame(maxWidth: .infinity, minHeight: 46)
            }
            .buttonStyle(.bordered)
            .tint(Color(red: 0.72, green: 0.82, blue: 0.69))

            if currentPhoto.processingStatus == "in_review" {
                Button {
                working = true
                Task {
                    _ = await journal.queueSpeciesReview(
                        photoID: currentPhoto.id,
                        hikeID: hikeID,
                        queued: false
                    )
                    working = false
                }
                } label: {
                    Label("Remove from species review", systemImage: "checkmark.circle.fill")
                        .frame(maxWidth: .infinity, minHeight: 46)
                }
                .buttonStyle(.bordered)
                .tint(Color(red: 0.72, green: 0.82, blue: 0.69))
                .disabled(working)
            }
        }
        .onDisappear { recommendationTask?.cancel() }
    }

    private var mediaActions: some View {
        VStack(spacing: 8) {
            if !currentPhoto.contentType.hasPrefix("video/") {
                Button(action: shareCurrentPhoto) {
                    Label(
                        preparingPhotoShare ? "Preparing photo…" : "Share photo",
                        systemImage: preparingPhotoShare ? "hourglass" : "square.and.arrow.up"
                    )
                    .frame(maxWidth: .infinity, minHeight: 44)
                }
                .buttonStyle(.borderedProminent)
                .tint(Color(red: 0.72, green: 0.82, blue: 0.69))
                .disabled(preparingPhotoShare)
                if let photoShareError {
                    Text(photoShareError)
                        .font(HikeJournalTheme.body(13))
                        .foregroundStyle(Color.white.opacity(0.78))
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
            }

            Button {
                showingCaption = true
            } label: {
                Label("Edit note", systemImage: "text.quote")
                    .frame(maxWidth: .infinity, minHeight: 44)
            }
            .buttonStyle(.bordered)
            .tint(.white)

            if !currentPhoto.contentType.hasPrefix("video/") && !currentIsCover {
                Button {
                    Task {
                        _ = await journal.queuePhotoAction(
                            kind: .setHikeCover,
                            photoID: currentPhoto.id,
                            hikeID: hikeID,
                            payload: ["photo_id": currentPhoto.id]
                        )
                    }
                } label: {
                    Label("Use as journal cover", systemImage: "photo.badge.checkmark")
                        .frame(maxWidth: .infinity, minHeight: 44)
                }
                .buttonStyle(.bordered)
                .tint(.white)
            }

            Button("Delete media", role: .destructive) { showingDelete = true }
                .font(HikeJournalTheme.label(15, relativeTo: .headline))
                .frame(maxWidth: .infinity, minHeight: 44)
        }
    }

    private func shareCurrentPhoto() {
        guard !preparingPhotoShare, !currentPhoto.contentType.hasPrefix("video/") else { return }
        let photo = currentPhoto
        preparingPhotoShare = true
        photoShareError = nil
        Task { @MainActor in
            defer { preparingPhotoShare = false }
            do {
                photoShareFile = try await HikeSharePreparer.prepare(photo: photo)
                photoShareCaption = photo.caption
                showingPhotoShare = true
            } catch is CancellationError {
                return
            } catch {
                photoShareError = (error as? LocalizedError)?.errorDescription
                    ?? "HikeJournal could not prepare this photo. Check your connection and try again."
            }
        }
    }

    private var currentPhoto: Photo {
        photos.first { $0.id == selectedPhotoID } ?? photos.first ?? seed
    }

    private var photos: [Photo] {
        let stored = journal.details[hikeID]?.photos ?? initialPhotos
        return stored.isEmpty ? [seed] : stored
    }

    private var photoIDs: [String] {
        photos.map(\.id)
    }

    private var currentIsCover: Bool {
        if let coverPhotoID = journal.details[hikeID]?.coverPhotoId {
            return coverPhotoID == currentPhoto.id
        }
        return isCover && currentPhoto.id == seed.id
    }

    private var currentRecommendation: ReviewItem? {
        recommendation ?? journal.reviewItems.first { $0.photo.id == currentPhoto.id }
    }

    private var primarySpecies: SpeciesLabel? {
        currentPhoto.journalDisplaySpecies
    }
}

private extension Photo {
    var journalDisplaySpecies: SpeciesLabel? {
        species.first(where: { $0.isPrimary && $0.hasJournalDisplayName })
            ?? species.first(where: \.hasJournalDisplayName)
    }
}

private extension SpeciesLabel {
    var journalDisplayName: String {
        let common = commonName.trimmingCharacters(in: .whitespacesAndNewlines)
        let scientific = scientificName.trimmingCharacters(in: .whitespacesAndNewlines)
        return common.isEmpty ? scientific : common
    }

    var hasJournalDisplayName: Bool {
        !journalDisplayName.isEmpty
    }
}

private func reviewConfidenceLabel(_ confidence: Double?) -> String? {
    guard let normalized = normalizedReviewConfidence(confidence) else { return nil }
    return "\(Int((normalized * 100).rounded()))% confidence"
}

private struct JournalVideoPreview: View {
    @State private var player: AVPlayer

    init(url: URL) {
        _player = State(initialValue: AVPlayer(url: url))
    }

    var body: some View {
        VideoPlayer(player: player)
            .background(.black)
            .onDisappear { player.pause() }
    }
}

private struct KnownSpeciesAssignmentView: View {
    @ObservedObject var journal: JournalStore
    let photoID: String
    let hikeID: String
    let currentSpecies: SpeciesLabel?

    @Environment(\.dismiss) private var dismiss
    @State private var query = ""
    @State private var assigningID: String?
    @State private var commonName: String
    @State private var scientificName: String

    init(
        journal: JournalStore,
        photoID: String,
        hikeID: String,
        currentSpecies: SpeciesLabel? = nil
    ) {
        self.journal = journal
        self.photoID = photoID
        self.hikeID = hikeID
        self.currentSpecies = currentSpecies
        _commonName = State(initialValue: currentSpecies?.commonName ?? "")
        _scientificName = State(initialValue: currentSpecies?.scientificName ?? "")
    }

    var body: some View {
        NavigationStack {
            ZStack {
                ParchmentBackground()
                ScrollView {
                    VStack(alignment: .leading, spacing: 12) {
                        Text("Choose a species from your Field Guide, or enter an ID yourself.")
                            .font(HikeJournalTheme.body(15))
                            .foregroundStyle(HikeJournalTheme.inkMuted)
                        TextField("Common name", text: $commonName)
                            .textFieldStyle(.roundedBorder)
                        TextField("Scientific name (optional)", text: $scientificName)
                            .textFieldStyle(.roundedBorder)
                        Button {
                            assignCustom()
                        } label: {
                            Label("Save entered ID", systemImage: "pencil.line")
                                .frame(maxWidth: .infinity, minHeight: 44)
                        }
                        .buttonStyle(.borderedProminent)
                        .tint(HikeJournalTheme.moss)
                        .disabled(assigningID != nil || (commonName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && scientificName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty))

                        Divider().padding(.vertical, 4)
                        Text("FROM YOUR FIELD GUIDE")
                            .font(HikeJournalTheme.label(11))
                            .tracking(1.2)
                            .foregroundStyle(HikeJournalTheme.trailText)
                        if filtered.isEmpty {
                            Text(journal.species.isEmpty ? "Your Field Guide is empty." : "No species match that search.")
                                .font(HikeJournalTheme.body(15))
                                .foregroundStyle(HikeJournalTheme.inkMuted)
                        } else {
                            ForEach(filtered, id: \.key) { species in
                                Button {
                                    assign(species)
                                } label: {
                                    HStack(spacing: 12) {
                                        JournalRemoteImage(urlString: species.coverUrl, fallback: "leaf")
                                            .frame(width: 52, height: 52)
                                            .clipShape(Circle())
                                        VStack(alignment: .leading, spacing: 2) {
                                            Text(species.commonName.isEmpty ? species.scientificName : species.commonName)
                                                .font(HikeJournalTheme.label(16, relativeTo: .headline))
                                                .foregroundStyle(HikeJournalTheme.ink)
                                            Text("\(species.scientificName) · \(species.encounterCount) prior \(species.encounterCount == 1 ? "record" : "records")")
                                                .font(HikeJournalTheme.body(13))
                                                .foregroundStyle(HikeJournalTheme.inkMuted)
                                        }
                                        Spacer()
                                        if assigningID == species.key { ProgressView() }
                                    }
                                    .contentShape(Rectangle())
                                }
                                .buttonStyle(.plain)
                                .disabled(assigningID != nil)
                                Divider()
                            }
                        }
                    }
                    .padding(20)
                }
            }
            .navigationTitle(currentSpecies == nil ? "Add species ID" : "Edit species ID")
            .navigationBarTitleDisplayMode(.inline)
            .searchable(text: $query, prompt: "Common or scientific name")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
            }
            .task {
                if journal.species.isEmpty { await journal.refreshFieldGuide() }
            }
        }
    }

    private var filtered: [SpeciesRecord] {
        let clean = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !clean.isEmpty else { return journal.species }
        return journal.species.filter {
            $0.commonName.localizedCaseInsensitiveContains(clean)
                || $0.scientificName.localizedCaseInsensitiveContains(clean)
        }
    }

    private func assign(_ species: SpeciesRecord) {
        assigningID = species.key
        Task {
            let saved = await journal.assignKnownSpecies(
                photoID: photoID,
                hikeID: hikeID,
                species: species
            )
            if saved {
                await journal.loadHike(id: hikeID, force: true)
                dismiss()
            }
            assigningID = nil
        }
    }

    private func assignCustom() {
        let cleanCommonName = commonName.trimmingCharacters(in: .whitespacesAndNewlines)
        let cleanScientificName = scientificName.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleanCommonName.isEmpty || !cleanScientificName.isEmpty else { return }
        assigningID = "custom"
        Task {
            let saved = await journal.assignCustomSpecies(
                photoID: photoID,
                hikeID: hikeID,
                commonName: cleanCommonName,
                scientificName: cleanScientificName
            )
            if saved {
                await journal.loadHike(id: hikeID, force: true)
                dismiss()
            }
            assigningID = nil
        }
    }
}

private struct WeatherSummaryView: View {
    let weather: WeatherSnapshot

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Label(weather.conditionLabel, systemImage: "cloud.sun.fill")
                .font(HikeJournalTheme.label(17, relativeTo: .headline))
                .foregroundStyle(HikeJournalTheme.moss)
            HStack(spacing: 26) {
                WeatherMetric(value: weather.temperatureMeanC.map { String(format: "%.0f°", $0 * 9 / 5 + 32) } ?? "—", label: "mean")
                WeatherMetric(value: weather.precipitationTotalMm.map { String(format: "%.2f in", $0 / 25.4) } ?? "—", label: "rain")
                WeatherMetric(value: weather.windSpeedMeanKph.map { String(format: "%.0f mph", $0 / 1.609) } ?? "—", label: "wind")
            }
            Text([weather.provider, weather.providerDataset].filter { !$0.isEmpty }.joined(separator: " · "))
                .font(HikeJournalTheme.body(12))
                .foregroundStyle(HikeJournalTheme.inkMuted)
        }
    }
}

private struct WeatherMetric: View {
    let value: String
    let label: String
    var body: some View {
        VStack(alignment: .leading, spacing: 1) {
            Text(value).font(HikeJournalTheme.display(25, relativeTo: .title3))
            Text(label).font(HikeJournalTheme.body(12)).foregroundStyle(HikeJournalTheme.inkMuted)
        }
    }
}

private struct HikeComparisonSheet: View {
    @Environment(\.dismiss) private var dismiss
    @ObservedObject var journal: JournalStore
    let hikeID: String
    @State private var otherID = ""
    @State private var comparison: HikeComparison?
    @State private var isLoading = false
    @State private var errorMessage: String?

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 22) {
                    Picker("Compare with", selection: $otherID) {
                        Text("Choose another hike").tag("")
                        ForEach(journal.hikes.filter { $0.id != hikeID && !$0.isArchived }) { hike in
                            Text("\(hike.title) · \(JournalDate.display(hike.hikeDate))").tag(hike.id)
                        }
                    }
                    .pickerStyle(.menu)

                    Button("Compare field pages") { load() }
                        .buttonStyle(TrailButtonStyle())
                        .disabled(otherID.isEmpty || isLoading)

                    if isLoading { ProgressView("Reading both field pages…") }
                    if let errorMessage { Text(errorMessage).foregroundStyle(HikeJournalTheme.error) }
                    if let comparison {
                        Text("\(comparison.hikeA.title) / \(comparison.hikeB.title)")
                            .font(HikeJournalTheme.display(31, relativeTo: .title))
                        HStack(spacing: 30) {
                            WeatherMetric(value: "\(comparison.shared.count)", label: "shared species")
                            WeatherMetric(value: "\(comparison.onlyA.count)", label: "only first")
                            WeatherMetric(value: "\(comparison.onlyB.count)", label: "only second")
                        }
                        if let overlap = comparison.routeOverlap {
                            RouteOverlapSection(overlap: overlap, titleA: comparison.hikeA.title, titleB: comparison.hikeB.title)
                        }
                        if !comparison.guidance.isEmpty {
                            Text(comparison.guidance)
                                .font(HikeJournalTheme.body())
                                .foregroundStyle(HikeJournalTheme.inkMuted)
                        }
                    }
                }
                .padding(22)
            }
            .background(ParchmentBackground())
            .navigationTitle("Compare hikes")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Done") { dismiss() } } }
        }
    }

    private func load() {
        guard !otherID.isEmpty else { return }
        isLoading = true
        errorMessage = nil
        Task {
            do {
                comparison = try await journal.comparison(hikeID: hikeID, otherHikeID: otherID).value
            } catch {
                errorMessage = (error as? LocalizedError)?.errorDescription ?? "Comparison is unavailable."
            }
            isLoading = false
        }
    }
}

private struct RouteOverlapSection: View {
    let overlap: RouteOverlap
    let titleA: String
    let titleB: String
    @State private var selectedSectionID: String?

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("ROUTE OVERLAP").font(HikeJournalTheme.label(11)).tracking(1.2).foregroundStyle(HikeJournalTheme.inkMuted)
            if overlap.reliable, let percent = overlap.headlinePercent {
                Text("\(Int(percent.rounded()))% route overlap")
                    .font(HikeJournalTheme.display(23, relativeTo: .title2))
                    .foregroundStyle(HikeJournalTheme.ink)
                Text("\(titleA): \(miles(overlap.routeA.matchedMeters)) of \(miles(overlap.routeA.lengthMeters)) miles matched (\(Int(overlap.routeA.percent ?? 0))%). \(titleB): \(miles(overlap.routeB.matchedMeters)) of \(miles(overlap.routeB.lengthMeters)) miles matched (\(Int(overlap.routeB.percent ?? 0))%).")
                    .font(HikeJournalTheme.body(13))
                    .foregroundStyle(HikeJournalTheme.inkMuted)
                RouteOverlapSketch(overlap: overlap)
                    .frame(height: 180)
                    .accessibilityLabel("Route comparison. Shared distance is green, \(titleA) only is amber, \(titleB) only is blue, and unclear distance is dashed brown.")
                HStack(spacing: 12) {
                    legend("Shared", color: Color(red: 0.09, green: 0.42, blue: 0.33))
                    legend(titleA, color: Color(red: 0.71, green: 0.42, blue: 0.15))
                    legend(titleB, color: Color(red: 0.26, green: 0.47, blue: 0.66))
                    legend("Unclear", color: Color(red: 0.55, green: 0.45, blue: 0.33))
                }
                .font(HikeJournalTheme.body(11))
                if !overlap.segments.isEmpty {
                    VStack(alignment: .leading, spacing: 0) {
                        Text("ROUTE SECTIONS")
                            .font(HikeJournalTheme.label(11))
                            .tracking(1.1)
                            .foregroundStyle(HikeJournalTheme.inkMuted)
                            .padding(.top, 12)
                            .padding(.bottom, 3)
                        ForEach(overlap.segments, id: \.id) { segment in
                            Button {
                                selectedSectionID = segment.id
                            } label: {
                                HStack {
                                    Text(sectionTitle(segment))
                                        .font(HikeJournalTheme.body(14))
                                        .foregroundStyle(selectedID == segment.id ? HikeJournalTheme.moss : HikeJournalTheme.ink)
                                    Spacer()
                                    Text("\(miles(segment.distanceMeters)) mi")
                                        .font(HikeJournalTheme.label(12))
                                        .foregroundStyle(HikeJournalTheme.inkMuted)
                                }
                                .contentShape(Rectangle())
                                .padding(.vertical, 9)
                            }
                            .buttonStyle(.plain)
                            Rectangle().fill(HikeJournalTheme.line).frame(height: 1)
                        }
                        if let section = overlap.segments.first(where: { $0.id == selectedID }) {
                            Text("\(miles(section.distanceMeters)) miles recorded along this \(section.state) section.")
                                .font(HikeJournalTheme.body(13))
                                .foregroundStyle(HikeJournalTheme.inkMuted)
                                .padding(.top, 10)
                            if section.nearbyPhotos.isEmpty {
                                Text("No geotagged photo evidence was recorded near this section.")
                                    .font(HikeJournalTheme.body(13))
                                    .foregroundStyle(HikeJournalTheme.inkMuted)
                                    .padding(.top, 6)
                            } else {
                                ForEach(section.nearbyPhotos) { photo in
                                    HStack(spacing: 10) {
                                        JournalRemoteImage(urlString: photo.url, fallback: "photo")
                                            .frame(width: 54, height: 54)
                                            .clipShape(RoundedRectangle(cornerRadius: 5))
                                            .accessibilityHidden(true)
                                        VStack(alignment: .leading, spacing: 3) {
                                            Text(photo.speciesNames.joined(separator: ", "))
                                                .font(HikeJournalTheme.body(13))
                                                .foregroundStyle(HikeJournalTheme.ink)
                                                .lineLimit(2)
                                            if photo.speciesNames.isEmpty {
                                                Text(photo.caption.isEmpty ? "Journal photo" : photo.caption)
                                                    .font(HikeJournalTheme.body(13))
                                                    .foregroundStyle(HikeJournalTheme.ink)
                                                    .lineLimit(2)
                                            }
                                            Text("\(Int(photo.distanceMeters.rounded())) m from route")
                                                .font(HikeJournalTheme.label(11))
                                                .foregroundStyle(HikeJournalTheme.inkMuted)
                                        }
                                        Spacer(minLength: 0)
                                    }
                                    .padding(.top, 9)
                                }
                            }
                        }
                    }
                }
                Text(overlap.guidance).font(HikeJournalTheme.body(12)).foregroundStyle(HikeJournalTheme.inkMuted)
            } else {
                Text(overlap.guidance).font(HikeJournalTheme.body()).foregroundStyle(HikeJournalTheme.inkMuted)
            }
        }
        .padding(.vertical, 8)
    }

    private func miles(_ meters: Double) -> String { String(format: "%.1f", meters / 1_609.344) }

    private var selectedID: String? { selectedSectionID ?? overlap.segments.first?.id }

    private func sectionTitle(_ segment: RouteOverlapSegment) -> String {
        switch segment.state {
        case "shared": "Shared section"
        case "unclear": "Unclear section"
        default: segment.route == "a" ? "\(titleA) only" : "\(titleB) only"
        }
    }

    private func legend(_ label: String, color: Color) -> some View {
        HStack(spacing: 4) {
            Circle().fill(color).frame(width: 7, height: 7)
            Text(label).lineLimit(1)
        }
    }
}

private struct RouteOverlapSketch: View {
    let overlap: RouteOverlap

    var body: some View {
        let points = overlap.segments.flatMap(\.coordinates)
        let minLat = points.map(\.latitude).min() ?? 0
        let maxLat = points.map(\.latitude).max() ?? 1
        let minLng = points.map(\.longitude).min() ?? 0
        let maxLng = points.map(\.longitude).max() ?? 1
        Canvas { context, size in
            for segment in overlap.segments where segment.coordinates.count > 1 {
                var path = Path()
                for (index, point) in segment.coordinates.enumerated() {
                    let x = (point.longitude - minLng) / max(0.00001, maxLng - minLng) * size.width
                    let y = size.height - (point.latitude - minLat) / max(0.00001, maxLat - minLat) * size.height
                    let position = CGPoint(x: x, y: y)
                    if index == 0 { path.move(to: position) } else { path.addLine(to: position) }
                }
                let color: Color = switch segment.state {
                case "shared": Color(red: 0.09, green: 0.42, blue: 0.33)
                case "unclear": Color(red: 0.55, green: 0.45, blue: 0.33)
                default: segment.route == "a" ? Color(red: 0.71, green: 0.42, blue: 0.15) : Color(red: 0.26, green: 0.47, blue: 0.66)
                }
                let style = StrokeStyle(lineWidth: 3, lineCap: .round, lineJoin: .round, dash: segment.state == "unclear" ? [6, 4] : [])
                context.stroke(path, with: .color(color), style: style)
            }
        }
        .background(HikeJournalTheme.paper.opacity(0.6))
        .clipShape(RoundedRectangle(cornerRadius: 12))
    }
}

@MainActor
private final class JournalImageLoader: ObservableObject {
    @Published private(set) var image: UIImage?
    @Published private(set) var isLoading = false

    private static let cache = NSCache<NSURL, UIImage>()
    private static let session: URLSession = {
        let configuration = URLSessionConfiguration.default
        configuration.urlCache = URLCache(
            memoryCapacity: 32 * 1024 * 1024,
            diskCapacity: 256 * 1024 * 1024,
            diskPath: "hikejournal-images"
        )
        configuration.requestCachePolicy = .returnCacheDataElseLoad
        configuration.timeoutIntervalForRequest = 30
        configuration.timeoutIntervalForResource = 60
        return URLSession(configuration: configuration)
    }()
    private var urlString: String
    private var task: Task<Void, Never>?
    private var loadID = UUID()

    init(urlString: String) {
        self.urlString = urlString
    }

    func load(urlString newURL: String) {
        if newURL != urlString {
            task?.cancel()
            urlString = newURL
            image = nil
            isLoading = false
        }
        guard !isLoading, let url = URL(string: urlString), !urlString.isEmpty else { return }
        if let cached = Self.cache.object(forKey: url as NSURL) {
            image = cached
            return
        }

        let requestURL = urlString
        let requestID = UUID()
        loadID = requestID
        isLoading = true
        task = Task { @MainActor [weak self] in
            defer {
                if self?.loadID == requestID {
                    self?.isLoading = false
                }
            }
            do {
                var request = URLRequest(url: url)
                request.cachePolicy = .returnCacheDataElseLoad
                request.timeoutInterval = 30
                let (data, response) = try await Self.session.data(for: request)
                try Task.checkCancellation()
                guard let http = response as? HTTPURLResponse,
                      (200...299).contains(http.statusCode),
                      let loaded = UIImage(data: data),
                      self?.urlString == requestURL,
                      self?.loadID == requestID else { return }
                Self.cache.setObject(loaded, forKey: url as NSURL)
                self?.image = loaded
            } catch is CancellationError {
                return
            } catch {
                return
            }
        }
    }

    deinit {
        task?.cancel()
    }
}

struct JournalRemoteImage: View {
    let urlString: String
    let fallback: String
    @StateObject private var loader: JournalImageLoader

    init(urlString: String, fallback: String) {
        self.urlString = urlString
        self.fallback = fallback
        _loader = StateObject(wrappedValue: JournalImageLoader(urlString: urlString))
    }

    var body: some View {
        Group {
            if let image = loader.image {
                Image(uiImage: image)
                    .resizable()
                    .scaledToFill()
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else if loader.isLoading {
                ZStack {
                    Color(red: 0.12, green: 0.22, blue: 0.15)
                    ProgressView().tint(.white)
                }
            } else {
                fallbackView
            }
        }
        .task(id: urlString) { loader.load(urlString: urlString) }
    }

    private var fallbackView: some View {
        ZStack {
            LinearGradient(
                colors: [Color(red: 0.10, green: 0.24, blue: 0.16), Color(red: 0.30, green: 0.39, blue: 0.22)],
                startPoint: .topLeading,
                endPoint: .bottomTrailing
            )
            Image(systemName: fallback)
                .font(.system(size: 30, weight: .light))
                .foregroundStyle(Color(red: 0.92, green: 0.90, blue: 0.76))
        }
    }
}

private struct JournalSection<Content: View>: View {
    let title: String
    let actionTitle: String?
    let action: (() -> Void)?
    @ViewBuilder let content: Content

    init(
        title: String,
        actionTitle: String? = nil,
        action: (() -> Void)? = nil,
        @ViewBuilder content: () -> Content
    ) {
        self.title = title
        self.actionTitle = actionTitle
        self.action = action
        self.content = content()
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                Text(title)
                    .font(HikeJournalTheme.display(27, relativeTo: .title2))
                    .foregroundStyle(HikeJournalTheme.ink)
                Spacer()
                if let actionTitle, let action {
                    Button(actionTitle, action: action)
                        .font(HikeJournalTheme.label(15, relativeTo: .headline))
                        .foregroundStyle(HikeJournalTheme.trailText)
                }
            }
            Divider().overlay(HikeJournalTheme.line)
            content
        }
    }
}

private struct JournalRouteMap: View {
    let segments: [[RoutePoint]]
    @State private var image: UIImage?

    var body: some View {
        ZStack {
            if let image {
                Image(uiImage: image)
                    .resizable()
                    .scaledToFill()
                    .overlay {
                        LinearGradient(
                            colors: [.clear, .black.opacity(0.22)],
                            startPoint: .top,
                            endPoint: .bottom
                        )
                    }
            } else {
                ZStack {
                    Color(red: 0.07, green: 0.17, blue: 0.12)
                    ProgressView().tint(.white)
                }
            }
        }
        .frame(maxWidth: .infinity)
        .clipped()
        .task(id: segments.count) {
            image = await HikeShareMapSnapshotter.snapshot(routeSegments: segments)
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Recorded route")
        .accessibilityValue("\(segments.count) segments and \(segments.flatMap { $0 }.count) GPS points")
    }
}

private struct JournalMediaError: LocalizedError {
    let message: String
    var errorDescription: String? { message }
}

enum JournalDate {
    private static let apiFormatter: DateFormatter = {
        let formatter = DateFormatter()
        formatter.calendar = Calendar(identifier: .gregorian)
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.timeZone = TimeZone(secondsFromGMT: 0)
        formatter.dateFormat = "yyyy-MM-dd"
        return formatter
    }()

    static func parse(_ value: String?) -> Date? {
        guard let value else { return nil }
        return apiFormatter.date(from: String(value.prefix(10)))
    }

    static func api(_ date: Date) -> String { apiFormatter.string(from: date) }

    static func display(_ value: String) -> String {
        guard let date = parse(value) else { return value }
        return date.formatted(date: .long, time: .omitted)
    }

    static func duration(_ seconds: Int64) -> String {
        let hours = seconds / 3_600
        let minutes = (seconds % 3_600) / 60
        return hours > 0 ? "\(hours)h \(minutes)m" : "\(minutes)m"
    }
}
