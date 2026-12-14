import AuthenticationServices
import HikeJournalDomain
import HikeJournalMaps
import SwiftUI
import UIKit

private func ecologyColor(_ status: EcologyStatus) -> Color {
    switch status.label {
    case "invasive": return HikeJournalTheme.error
    case "non_native": return HikeJournalTheme.trailText
    case "native": return HikeJournalTheme.moss
    default: return HikeJournalTheme.inkMuted
    }
}

struct FieldGuideWorkspaceView: View {
    @ObservedObject var model: AppModel
    @ObservedObject private var journal: JournalStore
    @State private var section: FieldWorkspaceSection = .guide
    @State private var search = ""
    @State private var taxonFilter = "All"
    @State private var sort: SpeciesSort = .mostRecent
    @StateObject private var oauth = INaturalistWebSession()

    init(model: AppModel, initialSection: FieldWorkspaceSection = .guide) {
        self.model = model
        _journal = ObservedObject(wrappedValue: model.journal)
        _section = State(initialValue: initialSection)
    }

    var body: some View {
        NavigationStack {
            ZStack {
                ParchmentBackground()
                if case .signedIn = model.authentication.phase {
                    workspace
                } else {
                    signedOut
                }
            }
            .navigationTitle(section.title)
            .navigationBarTitleDisplayMode(.inline)
            .searchable(
                text: $search,
                placement: .navigationBarDrawer(displayMode: .always),
                prompt: section.searchPrompt
            )
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Menu {
                        Picker("Field workspace", selection: $section) {
                            ForEach(FieldWorkspaceSection.allCases) { section in
                                Label(section.title, systemImage: section.symbol).tag(section)
                            }
                        }
                    } label: {
                        Label(section.title, systemImage: section.symbol)
                    }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    if section == .guide {
                        Menu {
                            Picker("Species group", selection: $taxonFilter) {
                                ForEach(taxonFilters, id: \.self) { value in
                                    Text(fieldGuideTaxonLabel(value)).tag(value)
                                }
                            }
                            Picker("Sort", selection: $sort) {
                                ForEach(SpeciesSort.allCases, id: \.rawValue) { sort in
                                    Text(sort.label).tag(sort)
                                }
                            }
                        } label: {
                            Image(systemName: "line.3.horizontal.decrease.circle")
                        }
                        .accessibilityLabel("Filter and sort field guide")
                    } else {
                        Button {
                            Task { await refreshSection() }
                        } label: {
                            Image(systemName: "arrow.clockwise")
                        }
                        .accessibilityLabel("Refresh \(section.title)")
                    }
                }
            }
            .task(id: "\(model.selectedTab)-\(section.rawValue)") {
                // Keep the initial guide request isolated. The species,
                // sightings, review, and publishing endpoints all fan out to
                // the same large account dataset; firing them together makes
                // the server contend with duplicate work and leaves the guide
                // stuck behind unrelated sections.
                guard model.selectedTab == .fieldGuide else { return }
                switch section {
                case .guide, .sightings:
                    await journal.refreshFieldGuide()
                case .quests:
                    await journal.loadQuests()
                case .checklists:
                    await journal.refreshFieldGuide()
                    await journal.refreshFieldChecklists()
                case .inatUpdates:
                    await journal.loadInatUpdateCache()
                case .review, .publish:
                    await journal.loadReviewAndPublishing()
                case .secondLook:
                    await journal.loadSecondLook()
                case .blindSpots:
                    await journal.loadBlindSpots()
                case .discover:
                    break
                }
            }
            .refreshable { await refreshSection() }
            .alert(
                "Field Guide needs attention",
                isPresented: Binding(
                    get: { journal.fieldGuideErrorMessage != nil || journal.errorMessage != nil || oauth.errorMessage != nil },
                    set: {
                        if !$0 {
                            journal.clearFieldGuideError()
                            journal.clearError()
                            oauth.clearError()
                        }
                    }
                )
            ) {
                Button("OK") {
                    journal.clearFieldGuideError()
                    journal.clearError()
                    oauth.clearError()
                }
            } message: {
                Text(journal.fieldGuideErrorMessage ?? journal.errorMessage ?? oauth.errorMessage ?? "")
            }
        }
    }

    @ViewBuilder
    private var workspace: some View {
        switch section {
        case .guide:
            SpeciesGuideList(
                model: model,
                species: filteredSpecies,
                search: search
            )
        case .sightings:
            SightingsList(model: model, sightings: filteredSightings)
        case .discover:
            DiscoveryWorkspace(model: model, journal: journal, initialQuery: search)
        case .quests:
            QuestList(model: model, journal: journal, quests: filteredQuests)
        case .checklists:
            FieldChecklistListView(journal: journal, checklists: filteredChecklists)
        case .inatUpdates:
            InatUpdatesWorkspace(journal: journal, onConnect: connectINaturalist)
        case .review:
            SpeciesReviewList(
                journal: journal,
                items: filteredReview,
                inatConnected: journal.publishQueue?.connected == true,
                onConnect: connectINaturalist
            )
        case .secondLook:
            SecondLookWorkspace(journal: journal)
        case .blindSpots:
            BlindSpotsWorkspace(journal: journal)
        case .publish:
            PublishingWorkspace(
                journal: journal,
                queue: journal.publishQueue,
                oauth: oauth,
                callbackScheme: model.configuration.callbackScheme,
                handleCallback: model.handleDeepLink
            )
        }
    }

    private var signedOut: some View {
        VStack(alignment: .leading, spacing: 12) {
            Spacer()
            Image(systemName: "leaf.circle.fill")
                .font(.system(size: 62, weight: .light))
                .foregroundStyle(HikeJournalTheme.fern)
                .accessibilityHidden(true)
            Text("Your guide grows from your sightings.")
                .font(HikeJournalTheme.display(38, relativeTo: .largeTitle))
                .foregroundStyle(HikeJournalTheme.ink)
            Text("Sign in to browse confirmed species, discovery quests, review history, and iNaturalist publishing.")
                .font(HikeJournalTheme.body(18))
                .foregroundStyle(HikeJournalTheme.inkMuted)
            Spacer()
            Button("Open account") { model.openSettings() }
                .buttonStyle(TrailButtonStyle())
        }
        .padding(24)
    }

    private var filteredSpecies: [SpeciesRecord] {
        let query = search.trimmingCharacters(in: .whitespacesAndNewlines)
        let values = filterSpeciesBySearch(journal.species, query: query).filter { species in
            taxonFilter == "All" || species.iconicTaxonName == taxonFilter
        }
        return sortSpeciesRecords(values, by: sort)
    }

    private var filteredSightings: [Sighting] {
        let query = search.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !query.isEmpty else { return journal.sightings }
        return journal.sightings.filter {
            [$0.speciesName, $0.scientificName, $0.hikeTitle, $0.locationName, $0.caption]
                .contains { $0.localizedCaseInsensitiveContains(query) }
        }
    }

    private var filteredQuests: [FieldQuest] {
        let query = search.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !query.isEmpty else { return journal.quests }
        return journal.quests.filter {
            [$0.title, $0.areaName, $0.periodLabel, $0.iconicTaxon ?? ""]
                .contains { $0.localizedCaseInsensitiveContains(query) }
        }
    }

    private var filteredReview: [ReviewItem] {
        let query = search.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !query.isEmpty else { return journal.reviewItems }
        return journal.reviewItems.filter {
            [$0.hikeTitle, $0.locationName, $0.photo.caption]
                .contains { $0.localizedCaseInsensitiveContains(query) }
                || $0.candidates.contains {
                    $0.commonName.localizedCaseInsensitiveContains(query)
                        || $0.scientificName.localizedCaseInsensitiveContains(query)
                }
        }
    }

    private var filteredChecklists: [FieldChecklist] {
        let query = search.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !query.isEmpty else { return journal.fieldChecklists }
        return journal.fieldChecklists.filter { checklist in
            checklist.title.localizedCaseInsensitiveContains(query)
                || checklist.entries.contains {
                    $0.name.localizedCaseInsensitiveContains(query)
                        || $0.scientificName.localizedCaseInsensitiveContains(query)
                        || $0.referenceID.localizedCaseInsensitiveContains(query)
                }
        }
    }

    private var taxonFilters: [String] {
        ["All"] + Set(journal.species.map(\.iconicTaxonName).filter { !$0.isEmpty }).sorted()
    }

    private func fieldGuideTaxonLabel(_ value: String) -> String {
        switch value.lowercased() {
        case "all": "All life"
        case "actinopterygii": "Fish"
        case "amphibia": "Amphibians"
        case "animalia": "Other animals"
        case "arachnida": "Arachnids"
        case "aves": "Birds"
        case "fungi": "Fungi"
        case "insecta": "Insects"
        case "mammalia": "Mammals"
        case "mollusca": "Mollusks"
        case "plantae": "Plants"
        case "protozoa": "Protozoans"
        case "reptilia": "Reptiles"
        default: value
        }
    }

    private func refreshSection() async {
        switch section {
        case .guide, .sightings: await journal.refreshFieldGuide()
        case .discover: break
        case .quests: await journal.loadQuests()
        case .checklists:
            await journal.refreshFieldGuide()
            await journal.refreshFieldChecklists()
        case .inatUpdates: await journal.refreshInatUpdateCheck()
        case .review, .publish: await journal.loadReviewAndPublishing()
        case .secondLook: await journal.loadSecondLook()
        case .blindSpots: await journal.loadBlindSpots()
        }
    }

    private func connectINaturalist() {
        Task {
            do {
                let url = try await journal.inaturalistAuthorizationURL()
                oauth.start(url: url, callbackScheme: model.configuration.callbackScheme) { callback in
                    if let callback { _ = model.handleDeepLink(callback) }
                    Task {
                        await journal.loadReviewAndPublishing()
                        await journal.continueInatUpdateCheck()
                    }
                }
            } catch {
                oauth.show(error)
            }
        }
    }
}

enum FieldWorkspaceSection: String, CaseIterable, Identifiable {
    case guide
    case sightings
    case discover
    case quests
    case checklists
    case inatUpdates
    case review
    case secondLook
    case blindSpots
    case publish

    var id: String { rawValue }
    var title: String {
        switch self {
        case .guide: "Field Guide"
        case .sightings: "Sightings"
        case .discover: "Discover"
        case .quests: "Field Quests"
        case .checklists: "Checklists"
        case .inatUpdates: "iNaturalist updates"
        case .review: "Species Review"
        case .secondLook: "Second Look"
        case .blindSpots: "Blind spots"
        case .publish: "Publish"
        }
    }
    var symbol: String {
        switch self {
        case .guide: "leaf.fill"
        case .sightings: "binoculars.fill"
        case .discover: "sparkle.magnifyingglass"
        case .quests: "scope"
        case .checklists: "checklist"
        case .inatUpdates: "arrow.triangle.2.circlepath.icloud"
        case .review: "checkmark.seal"
        case .secondLook: "viewfinder"
        case .blindSpots: "eye"
        case .publish: "arrow.up.circle"
        }
    }
    var searchPrompt: String {
        switch self {
        case .guide: "Name or Wikipedia description"
        case .sightings: "Species, place, or outing"
        case .discover: "Search a park or area"
        case .quests: "Search quests"
        case .checklists: "Search lists and entries"
        case .inatUpdates: "Search ID changes"
        case .review: "Search review queue"
        case .secondLook: "Search related photos and questions"
        case .blindSpots: "Search evidence gaps"
        case .publish: "Search publishing queue"
        }
    }
}

private struct FieldChecklistListView: View {
    @ObservedObject var journal: JournalStore
    let checklists: [FieldChecklist]
    @State private var showingCreate = false
    @State private var selectedChecklist: FieldChecklist?

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                HStack(alignment: .center, spacing: 10) {
                    VStack(alignment: .leading, spacing: 3) {
                        Text("FIELD NOTES")
                            .font(HikeJournalTheme.label(11))
                            .tracking(1.4)
                            .foregroundStyle(HikeJournalTheme.fern)
                        Text(syncSummary)
                            .font(HikeJournalTheme.body(13))
                            .foregroundStyle(HikeJournalTheme.inkMuted)
                    }
                    Spacer()
                    Button { showingCreate = true } label: {
                        Label("New list", systemImage: "plus")
                        .font(HikeJournalTheme.bodyMedium(14))
                    }
                    .buttonStyle(TrailButtonStyle())
                }

                if let message = journal.fieldGuideStatusMessage,
                   message.localizedCaseInsensitiveContains("checklist") {
                    Text(message)
                        .font(HikeJournalTheme.body(13))
                        .foregroundStyle(HikeJournalTheme.trailText)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }

                if checklists.isEmpty {
                    ContentUnavailableView {
                        Label("No checklists yet", systemImage: "checklist")
                    } description: {
                        Text("Keep places you want to visit and species you hope to find together in one list.")
                    } actions: {
                        Button("Create a checklist") { showingCreate = true }
                            .buttonStyle(TrailButtonStyle())
                    }
                    .padding(.top, 36)
                } else {
                    VStack(spacing: 0) {
                        ForEach(checklists) { checklist in
                            Button { selectedChecklist = checklist } label: {
                                checklistRow(checklist)
                            }
                            .buttonStyle(.plain)
                            .padding(.vertical, 14)
                            if checklist.id != checklists.last?.id {
                                Rectangle()
                                    .fill(HikeJournalTheme.line)
                                    .frame(height: 1)
                            }
                        }
                    }
                }
            }
            .padding(.horizontal, 20)
            .padding(.top, 18)
            .padding(.bottom, 36)
        }
        .sheet(isPresented: $showingCreate) {
            CreateFieldChecklistSheet { title, kind in
                Task { _ = await journal.createFieldChecklist(title: title, kind: kind) }
            }
        }
        .sheet(item: $selectedChecklist) { checklist in
            FieldChecklistDetailSheet(journal: journal, checklistID: checklist.id)
        }
    }

    private var syncSummary: String {
        if journal.fieldChecklistPendingOperationCount > 0 {
            return "\(journal.fieldChecklistPendingOperationCount) changes waiting to sync"
        }
        guard let syncedAt = journal.fieldChecklistLastSyncedAt else { return "Saved on this iPhone" }
        let minutes = max(0, Int(Date().timeIntervalSince(syncedAt) / 60))
        return minutes == 0 ? "Synced just now" : "Last synced \(minutes)m ago"
    }

    @ViewBuilder
    private func checklistRow(_ checklist: FieldChecklist) -> some View {
        let completed = checklist.entries.filter { isChecklistEntryComplete($0, kind: checklist.kind) }.count
        HStack(alignment: .center, spacing: 12) {
            Image(systemName: checklist.kind == .places ? "mappin.and.ellipse" : "leaf")
                .font(.system(size: 19, weight: .medium))
                .foregroundStyle(HikeJournalTheme.moss)
                .frame(width: 28)
            VStack(alignment: .leading, spacing: 4) {
                Text(checklist.title)
                    .font(HikeJournalTheme.bodyMedium(17))
                    .foregroundStyle(HikeJournalTheme.ink)
                    .lineLimit(1)
                Text(checklist.kind == .places ? "PLACES" : "SPECIES")
                    .font(HikeJournalTheme.label(10))
                    .tracking(1.1)
                    .foregroundStyle(HikeJournalTheme.fern)
            }
            Spacer(minLength: 8)
            Text("\(completed) / \(checklist.entries.count)")
                .font(HikeJournalTheme.bodyMedium(13))
                .foregroundStyle(HikeJournalTheme.inkMuted)
            Image(systemName: "chevron.right")
                .font(.system(size: 12, weight: .semibold))
                .foregroundStyle(HikeJournalTheme.inkMuted.opacity(0.65))
        }
        .contentShape(Rectangle())
    }

    private func isChecklistEntryComplete(_ entry: FieldChecklistEntry, kind: FieldChecklistKind) -> Bool {
        switch kind {
        case .places:
            return journal.hikes.contains { hike in
                if hike.primaryLocationId == entry.referenceID { return true }
                guard hike.primaryLocationId == nil || hike.primaryLocationId?.isEmpty == true else { return false }
                return hike.primaryLocationName.localizedCaseInsensitiveCompare(entry.name) == .orderedSame
                    || hike.locationName.localizedCaseInsensitiveCompare(entry.name) == .orderedSame
            }
        case .species:
            let exactTaxonID = entry.taxonID ?? Int64(entry.referenceID.replacingOccurrences(of: "inat:", with: ""))
            return journal.species.contains { species in
                species.key == entry.referenceID
                    || exactTaxonID.map { target in
                        species.taxonId == target || species.assignmentTaxa.contains { $0.taxonId == target }
                    } == true
            }
        }
    }
}

private struct CreateFieldChecklistSheet: View {
    @Environment(\.dismiss) private var dismiss
    @State private var title = ""
    @State private var kind: FieldChecklistKind = .places
    let onCreate: (String, FieldChecklistKind) -> Void

    var body: some View {
        NavigationStack {
            Form {
                TextField("Checklist name", text: $title)
                    .textInputAutocapitalization(.words)
                Picker("List type", selection: $kind) {
                    Text("Places").tag(FieldChecklistKind.places)
                    Text("Species").tag(FieldChecklistKind.species)
                }
                Text(kind == .places ? "Track parks and places you want to visit." : "Track exact taxa you hope to find, including species outside your guide.")
                    .font(HikeJournalTheme.body(14))
                    .foregroundStyle(HikeJournalTheme.inkMuted)
            }
            .scrollContentBackground(.hidden)
            .background(ParchmentBackground())
            .navigationTitle("New checklist")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Create") {
                        onCreate(title.trimmingCharacters(in: .whitespacesAndNewlines), kind)
                        dismiss()
                    }
                    .disabled(title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
            }
        }
        .presentationDetents([.medium])
    }
}

private struct FieldChecklistDetailSheet: View {
    @ObservedObject var journal: JournalStore
    let checklistID: String
    @Environment(\.dismiss) private var dismiss
    @State private var title = ""
    @State private var showingAddEntry = false

    private var checklist: FieldChecklist? { journal.fieldChecklists.first { $0.id == checklistID } }

    var body: some View {
        NavigationStack {
            Group {
                if let checklist {
                    List {
                        Section {
                            TextField("Checklist name", text: $title)
                                .font(HikeJournalTheme.bodyMedium(17))
                            Text(checklist.kind == .places ? "Places to visit" : "Species to find")
                                .font(HikeJournalTheme.body(13))
                                .foregroundStyle(HikeJournalTheme.inkMuted)
                            let completed = checklist.entries.filter { isChecklistEntryComplete($0, checklist: checklist) }.count
                            Text("\(completed) of \(checklist.entries.count) already in your journal")
                                .font(HikeJournalTheme.bodyMedium(13))
                                .foregroundStyle(HikeJournalTheme.moss)
                        }
                        Section("Entries") {
                            if checklist.entries.isEmpty {
                                Text("Add a place or species to begin.")
                                    .foregroundStyle(HikeJournalTheme.inkMuted)
                            }
                            ForEach(checklist.entries.sorted { $0.position < $1.position }) { entry in
                                HStack(spacing: 10) {
                                    Image(systemName: isChecklistEntryComplete(entry, checklist: checklist) ? "checkmark.circle.fill" : "circle")
                                        .foregroundStyle(isChecklistEntryComplete(entry, checklist: checklist) ? HikeJournalTheme.moss : HikeJournalTheme.inkMuted)
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(entry.name).foregroundStyle(HikeJournalTheme.ink)
                                        if !entry.scientificName.isEmpty {
                                            Text(entry.scientificName)
                                                .font(HikeJournalTheme.body(13).italic())
                                                .foregroundStyle(HikeJournalTheme.inkMuted)
                                        }
                                    }
                                    Spacer()
                                }
                                .listRowBackground(HikeJournalTheme.paper)
                            }
                            .onDelete { offsets in
                                let ordered = checklist.entries.sorted { $0.position < $1.position }
                                let removedIDs = Set(offsets.map { ordered[$0].id })
                                update(checklist, entries: ordered.filter { !removedIDs.contains($0.id) })
                            }
                        }
                    }
                    .scrollContentBackground(.hidden)
                    .background(ParchmentBackground())
                } else {
                    ContentUnavailableView("Checklist removed", systemImage: "checklist")
                }
            }
            .navigationTitle(checklist?.title ?? "Checklist")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Done") { dismiss() } }
                ToolbarItem(placement: .primaryAction) {
                    Menu {
                        Button("Add entry", systemImage: "plus") { showingAddEntry = true }
                        Button("Save name", systemImage: "checkmark") {
                            guard let checklist else { return }
                            var renamed = checklist
                            renamed = FieldChecklist(
                                id: renamed.id, title: title.trimmingCharacters(in: .whitespacesAndNewlines),
                                kind: renamed.kind, revision: renamed.revision, entries: renamed.entries, deletedAt: nil
                            )
                            update(renamed, entries: renamed.entries)
                        }
                        .disabled(title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                        Button("Delete checklist", systemImage: "trash", role: .destructive) {
                            Task {
                                guard let checklist else { return }
                                _ = await journal.saveFieldChecklists(journal.fieldChecklists.filter { $0.id != checklist.id })
                                dismiss()
                            }
                        }
                    } label: { Image(systemName: "ellipsis.circle") }
                }
            }
            .task {
                if title.isEmpty { title = checklist?.title ?? "" }
            }
            .sheet(isPresented: $showingAddEntry) {
                if let checklist {
                    AddFieldChecklistEntrySheet(journal: journal, checklist: checklist) { entry in
                        let current = journal.fieldChecklists.first { $0.id == checklistID } ?? checklist
                        update(current, entries: current.entries + [entry])
                    }
                }
            }
        }
    }

    private func update(_ checklist: FieldChecklist, entries: [FieldChecklistEntry]) {
        let normalized = entries.enumerated().map { index, entry in
            FieldChecklistEntry(
                id: entry.id, checklistID: checklist.id, referenceID: entry.referenceID,
                name: entry.name, scientificName: entry.scientificName, taxonID: entry.taxonID,
                position: index, revision: entry.revision, deletedAt: nil
            )
        }
        let updated = FieldChecklist(
            id: checklist.id, title: checklist.title, kind: checklist.kind,
            revision: checklist.revision, entries: normalized, deletedAt: nil
        )
        Task {
            _ = await journal.saveFieldChecklists(journal.fieldChecklists.map { $0.id == checklistID ? updated : $0 })
        }
    }

    private func isChecklistEntryComplete(_ entry: FieldChecklistEntry, checklist: FieldChecklist) -> Bool {
        switch checklist.kind {
        case .places:
            return journal.hikes.contains { hike in
                hike.primaryLocationId == entry.referenceID
                    || ((hike.primaryLocationId == nil || hike.primaryLocationId?.isEmpty == true)
                        && (hike.primaryLocationName.localizedCaseInsensitiveCompare(entry.name) == .orderedSame
                            || hike.locationName.localizedCaseInsensitiveCompare(entry.name) == .orderedSame))
            }
        case .species:
            let targetID = entry.taxonID ?? Int64(entry.referenceID.replacingOccurrences(of: "inat:", with: ""))
            return journal.species.contains { species in
                species.key == entry.referenceID
                    || targetID.map { target in
                        species.taxonId == target || species.assignmentTaxa.contains { $0.taxonId == target }
                    } == true
            }
        }
    }
}

private struct AddFieldChecklistEntrySheet: View {
    @ObservedObject var journal: JournalStore
    let checklist: FieldChecklist
    let onAdd: (FieldChecklistEntry) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var query = ""
    @State private var results: [FieldChecklistSpeciesSearchResult] = []
    @State private var isSearching = false
    @State private var searchError: String?
    @State private var referenceID = ""
    @State private var name = ""
    @State private var scientificName = ""
    @State private var taxonID = ""

    private let ranks: Set<String> = ["species", "subspecies", "variety", "form", "hybrid"]

    var body: some View {
        NavigationStack {
            List {
                if checklist.kind == .species {
                    Section("Search iNaturalist") {
                        TextField("Common or scientific name", text: $query)
                            .textInputAutocapitalization(.never)
                        if isSearching { ProgressView("Searching taxa…") }
                        if let searchError { Text(searchError).foregroundStyle(HikeJournalTheme.trailText) }
                        ForEach(results.filter { ranks.contains($0.rank) && !containsTaxon($0.taxonID) }) { result in
                            Button {
                                onAdd(makeEntry(
                                    referenceID: "inat:\(result.taxonID)", name: result.commonName,
                                    scientificName: result.scientificName, taxonID: result.taxonID
                                ))
                                dismiss()
                            } label: {
                                VStack(alignment: .leading, spacing: 3) {
                                    Text(result.commonName).foregroundStyle(HikeJournalTheme.ink)
                                    Text(result.scientificName).font(HikeJournalTheme.body(13).italic()).foregroundStyle(HikeJournalTheme.inkMuted)
                                }
                            }
                            .listRowBackground(HikeJournalTheme.paper)
                        }
                    }
                    .listRowBackground(HikeJournalTheme.paper)
                } else {
                    Section("Places already loaded") {
                        ForEach(journal.locations.filter { place in
                            !containsReference(place.id)
                                && (query.isEmpty || place.name.localizedCaseInsensitiveContains(query))
                        }) { place in
                            Button {
                                onAdd(makeEntry(referenceID: place.id, name: place.name, scientificName: "", taxonID: nil))
                                dismiss()
                            } label: {
                                Label(place.name, systemImage: "mappin.and.ellipse")
                                    .foregroundStyle(HikeJournalTheme.ink)
                            }
                            .listRowBackground(HikeJournalTheme.paper)
                        }
                        TextField("Search loaded places", text: $query)
                    }
                    .listRowBackground(HikeJournalTheme.paper)
                }

                Section("Add a saved reference") {
                    TextField(checklist.kind == .places ? "Place ID" : "Reference ID or inat:taxon", text: $referenceID)
                        .textInputAutocapitalization(.never)
                    TextField("Display name", text: $name)
                    if checklist.kind == .species {
                        TextField("Scientific name (optional)", text: $scientificName)
                        TextField("Exact taxon ID (optional)", text: $taxonID)
                            .keyboardType(.numberPad)
                    }
                    Button("Add saved reference") {
                        let parsedTaxon = Int64(taxonID)
                            ?? Int64(referenceID.replacingOccurrences(of: "inat:", with: ""))
                        onAdd(makeEntry(
                            referenceID: referenceID.trimmingCharacters(in: .whitespacesAndNewlines),
                            name: name.trimmingCharacters(in: .whitespacesAndNewlines),
                            scientificName: scientificName.trimmingCharacters(in: .whitespacesAndNewlines),
                            taxonID: parsedTaxon
                        ))
                        dismiss()
                    }
                    .disabled(referenceID.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                              || name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                              || checklist.kind == .species && Int64(taxonID).map { $0 <= 0 } == true)
                }
                .listRowBackground(HikeJournalTheme.paper)
            }
            .scrollContentBackground(.hidden)
            .background(ParchmentBackground())
            .navigationTitle(checklist.kind == .places ? "Add a place" : "Add a species")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Done") { dismiss() } }
            }
            .task(id: query.trimmingCharacters(in: .whitespacesAndNewlines)) {
                guard checklist.kind == .species else { return }
                let clean = query.trimmingCharacters(in: .whitespacesAndNewlines)
                guard clean.count >= 2 else { results = []; return }
                isSearching = true
                searchError = nil
                do {
                    try await Task.sleep(for: .milliseconds(350))
                    results = try await journal.searchFieldChecklistSpecies(clean)
                } catch is CancellationError {
                    return
                } catch {
                    searchError = "Species search is unavailable. Your saved lists remain available offline."
                }
                isSearching = false
            }
        }
    }

    private func containsTaxon(_ id: Int64) -> Bool {
        checklist.entries.contains { $0.taxonID == id || $0.referenceID == "inat:\(id)" }
    }

    private func containsReference(_ id: String) -> Bool {
        checklist.entries.contains { $0.referenceID == id }
    }

    private func makeEntry(referenceID: String, name: String, scientificName: String, taxonID: Int64?) -> FieldChecklistEntry {
        FieldChecklistEntry(
            id: UUID().uuidString.lowercased(), checklistID: checklist.id, referenceID: referenceID,
            name: name, scientificName: scientificName, taxonID: taxonID, position: checklist.entries.count,
            revision: 1, deletedAt: nil
        )
    }
}

private func reviewConfidenceLabel(_ confidence: Double?) -> String? {
    guard let normalized = normalizedReviewConfidence(confidence) else { return nil }
    return "\(Int((normalized * 100).rounded()))% confidence"
}

private struct SpeciesGuideList: View {
    @ObservedObject var model: AppModel
    let species: [SpeciesRecord]
    let search: String

    var body: some View {
        if species.isEmpty {
            ContentUnavailableView {
                Label(search.isEmpty ? "Your field guide is waiting" : "No species match", systemImage: "leaf")
            } description: {
                Text(search.isEmpty
                     ? "Confirmed plants, animals, fungi, and other finds appear here."
                     : "Try another common name, scientific name, group, or Wikipedia description.")
            }
        } else {
            ScrollView {
                LazyVStack(spacing: 0) {
                    VStack(alignment: .leading, spacing: 3) {
                        Text("YOUR FIELD GUIDE")
                            .font(HikeJournalTheme.label(12))
                            .tracking(1.4)
                            .foregroundStyle(HikeJournalTheme.trailText)
                        Text("\(species.count) species, noticed over time")
                            .font(HikeJournalTheme.display(31, relativeTo: .title))
                            .foregroundStyle(HikeJournalTheme.ink)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(22)

                    ForEach(species, id: \.key) { species in
                        NavigationLink {
                            SpeciesDetailView(model: model, seed: species)
                        } label: {
                            SpeciesRow(species: species)
                        }
                        .buttonStyle(.plain)
                        Divider().overlay(HikeJournalTheme.line).padding(.leading, 22)
                    }
                }
                .padding(.bottom, 38)
            }
            .scrollIndicators(.hidden)
        }
    }
}

private struct SpeciesRow: View {
    let species: SpeciesRecord

    var body: some View {
        HStack(spacing: 15) {
            JournalRemoteImage(
                urlString: species.coverThumbnailUrl.isEmpty ? species.coverUrl : species.coverThumbnailUrl,
                fallback: iconicSymbol(species.iconicTaxonName)
            )
                .frame(width: 82, height: 82)
                .clipShape(Circle())
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 3) {
                Text(species.commonName)
                    .font(HikeJournalTheme.display(22, relativeTo: .title3))
                    .foregroundStyle(HikeJournalTheme.ink)
                if !species.scientificName.isEmpty {
                    Text(species.scientificName)
                        .font(HikeJournalTheme.body(14))
                        .italic()
                        .foregroundStyle(HikeJournalTheme.inkMuted)
                }
                Text("\(species.encounterCount) \(species.encounterCount == 1 ? "encounter" : "encounters") · \(species.hikeCount) \(species.hikeCount == 1 ? "outing" : "outings")")
                    .font(HikeJournalTheme.bodyMedium(14, relativeTo: .subheadline))
                    .foregroundStyle(HikeJournalTheme.moss)
                Text(species.ecology.displayLabel)
                    .font(HikeJournalTheme.label(14, relativeTo: .subheadline))
                    .tracking(0.25)
                    .foregroundStyle(ecologyColor(species.ecology))
                if let latest = species.latestSeen {
                    Text("Last seen \(JournalDate.display(latest))")
                        .font(HikeJournalTheme.body(12))
                        .foregroundStyle(HikeJournalTheme.inkMuted)
                }
            }
            Spacer()
            Image(systemName: "chevron.right")
                .font(.caption.weight(.bold))
                .foregroundStyle(HikeJournalTheme.inkMuted.opacity(0.55))
        }
        .padding(.horizontal, 22)
        .padding(.vertical, 13)
        .contentShape(Rectangle())
        .accessibilityElement(children: .combine)
        .accessibilityHint("Opens species history")
    }
}

struct SpeciesDetailView: View {
    @ObservedObject var model: AppModel
    let seed: SpeciesRecord
    @State private var detail: SpeciesRecord?
    @State private var loading = false
    @State private var errorMessage: String?

    var body: some View {
        ZStack {
            ParchmentBackground()
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 0) {
                    speciesHero
                    VStack(alignment: .leading, spacing: 28) {
                        IdentificationSafetyReminder()
                        if !value.wikipediaSummary.isEmpty {
                            FieldSection(title: "Field notes") {
                                Text(value.wikipediaSummary)
                                    .font(HikeJournalTheme.body(17))
                                    .foregroundStyle(HikeJournalTheme.ink)
                            }
                        }
                        FieldSection(title: "Your history") {
                            HStack(spacing: 32) {
                                FieldMetric(value: "\(value.encounterCount)", label: "encounters")
                                FieldMetric(value: "\(value.hikeCount)", label: "outings")
                                FieldMetric(value: value.latestSeen.map(JournalDate.display) ?? "—", label: "latest")
                            }
                        }
                        if canSeePhenology {
                            SeasonalHistoryView(history: value.seasonalHistory)
                        } else {
                            PlusFeatureLine(
                                title: "Seasonal history",
                                detail: "Monthly patterns and phenophase history are included with Plus."
                            )
                        }
                        if !value.encounters.isEmpty {
                            FieldSection(title: "Encounters") {
                                ForEach(Array(value.encounters.enumerated()), id: \.offset) { _, encounter in
                                    HStack(spacing: 13) {
                                        JournalRemoteImage(urlString: encounter.photo.url, fallback: "photo")
                                            .frame(width: 68, height: 68)
                                            .clipped()
                                        VStack(alignment: .leading, spacing: 2) {
                                            Text(encounter.hikeTitle)
                                                .font(HikeJournalTheme.label(15, relativeTo: .headline))
                                            Text(JournalDate.display(encounter.observedOn ?? encounter.hikeDate))
                                                .font(HikeJournalTheme.body(13))
                                                .foregroundStyle(HikeJournalTheme.inkMuted)
                                            if !encounter.locationName.isEmpty {
                                                Text(encounter.locationName)
                                                    .font(HikeJournalTheme.body(13))
                                                    .foregroundStyle(HikeJournalTheme.inkMuted)
                                            }
                                        }
                                        Spacer()
                                    }
                                    .accessibilityElement(children: .combine)
                                }
                            }
                        }
                    }
                    .padding(22)
                    .padding(.bottom, 36)
                }
            }
            .scrollIndicators(.hidden)
            if loading { ProgressView().tint(HikeJournalTheme.trailText) }
        }
        .navigationTitle(value.commonName)
        .navigationBarTitleDisplayMode(.inline)
        .task {
            loading = true
            do { detail = try await model.journal.speciesDetail(key: seed.key) }
            catch { errorMessage = (error as? LocalizedError)?.errorDescription ?? "Species detail is unavailable." }
            loading = false
        }
        .alert("Species detail unavailable", isPresented: Binding(
            get: { errorMessage != nil }, set: { if !$0 { errorMessage = nil } }
        )) { Button("OK") { errorMessage = nil } } message: { Text(errorMessage ?? "") }
    }

    private var value: SpeciesRecord { detail ?? seed }

    private var speciesHero: some View {
        ZStack(alignment: .bottomLeading) {
            JournalRemoteImage(urlString: value.coverUrl, fallback: iconicSymbol(value.iconicTaxonName))
                .frame(maxWidth: .infinity)
                .frame(height: 300)
                .clipped()
                .overlay {
                    LinearGradient(colors: [.clear, .black.opacity(0.76)], startPoint: .center, endPoint: .bottom)
                }
            VStack(alignment: .leading, spacing: 3) {
                Text(value.iconicTaxonName.uppercased())
                    .font(HikeJournalTheme.label(12))
                    .tracking(1.4)
                Text(value.commonName)
                    .font(HikeJournalTheme.display(39, relativeTo: .largeTitle))
                if !value.scientificName.isEmpty {
                    Text(value.scientificName).font(HikeJournalTheme.body(16)).italic()
                }
                Text(value.ecology.displayLabel)
                    .font(HikeJournalTheme.label(15, relativeTo: .subheadline))
                    .tracking(0.35)
                    .foregroundStyle(Color(red: 1, green: 0.98, blue: 0.92))
                    .textCase(.uppercase)
            }
            .foregroundStyle(Color(red: 1, green: 0.98, blue: 0.92))
            .padding(22)
        }
        .frame(maxWidth: .infinity)
        .frame(height: 300)
        .clipped()
    }

    private var canSeePhenology: Bool {
        model.authentication.entitlement?.allows("phenology_history") != false
    }
}

private struct SeasonalHistoryView: View {
    let history: SeasonalHistory

    var body: some View {
        FieldSection(title: "Seasonal history") {
            if history.months.isEmpty {
                Text("More confirmed observations are needed before a seasonal pattern appears.")
                    .font(HikeJournalTheme.body())
                    .foregroundStyle(HikeJournalTheme.inkMuted)
            } else {
                HStack(alignment: .bottom, spacing: 5) {
                    ForEach(Array(history.months.enumerated()), id: \.offset) { _, month in
                        VStack(spacing: 5) {
                            RoundedRectangle(cornerRadius: 2)
                                .fill(HikeJournalTheme.fern.opacity(0.35 + 0.65 * min(1, max(0, month.relativeIntensity))))
                                .frame(height: 12 + 70 * min(1, max(0, month.relativeIntensity)))
                            Text(String(month.label.prefix(1)))
                                .font(HikeJournalTheme.body(10))
                                .foregroundStyle(HikeJournalTheme.inkMuted)
                        }
                        .frame(maxWidth: .infinity)
                        .accessibilityElement(children: .ignore)
                        .accessibilityLabel("\(month.label), \(month.count) observations")
                    }
                }
                if !history.guidance.isEmpty {
                    Text(history.guidance)
                        .font(HikeJournalTheme.body(13))
                        .foregroundStyle(HikeJournalTheme.inkMuted)
                }
            }
        }
    }
}

private struct SightingsList: View {
    @ObservedObject var model: AppModel
    let sightings: [Sighting]

    var body: some View {
        if sightings.isEmpty {
            ContentUnavailableView(
                "No mapped sightings yet",
                systemImage: "binoculars",
                description: Text("Confirmed, GPS-backed observations appear here and on the map.")
            )
        } else {
            ScrollView {
                LazyVStack(spacing: 0) {
                    ForEach(sightings) { sighting in
                        Group {
                            NavigationLink {
                                SightingPhotoViewer(sighting: sighting)
                            } label: { SightingRow(sighting: sighting) }
                        }
                        .buttonStyle(.plain)
                        Divider().overlay(HikeJournalTheme.line).padding(.leading, 22)
                    }
                }
                .padding(.bottom, 38)
            }
            .scrollIndicators(.hidden)
        }
    }
}

private struct SightingRow: View {
    let sighting: Sighting
    var body: some View {
        HStack(spacing: 15) {
            JournalRemoteImage(
                urlString: sighting.thumbnailUrl.isEmpty ? sighting.url : sighting.thumbnailUrl,
                fallback: "binoculars"
            )
                .frame(width: 88, height: 88)
                .clipped()
            VStack(alignment: .leading, spacing: 3) {
                Text(sighting.speciesName.isEmpty ? "Unidentified sighting" : sighting.speciesName)
                    .font(HikeJournalTheme.display(21, relativeTo: .title3))
                    .foregroundStyle(HikeJournalTheme.ink)
                if !sighting.scientificName.isEmpty {
                    Text(sighting.scientificName).font(HikeJournalTheme.body(13)).italic()
                }
                Text("\(sighting.hikeTitle) · \(JournalDate.display(sighting.hikeDate))")
                    .font(HikeJournalTheme.body(13))
                    .foregroundStyle(HikeJournalTheme.inkMuted)
                if let latitude = sighting.latitude, let longitude = sighting.longitude {
                    Label(String(format: "%.5f, %.5f", latitude, longitude), systemImage: "mappin")
                        .font(HikeJournalTheme.body(12))
                        .foregroundStyle(HikeJournalTheme.trailText)
                }
            }
            Spacer()
        }
        .padding(.horizontal, 22)
        .padding(.vertical, 13)
        .contentShape(Rectangle())
        .accessibilityElement(children: .combine)
    }
}

private struct SightingPhotoViewer: View {
    let sighting: Sighting

    @Environment(\.dismiss) private var dismiss

    var body: some View {
        ZStack {
            Color(red: 0.06, green: 0.10, blue: 0.08).ignoresSafeArea()
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    JournalRemoteImage(urlString: sighting.url, fallback: "photo")
                        .scaledToFit()
                        .frame(maxWidth: .infinity, minHeight: 280)
                    VStack(alignment: .leading, spacing: 6) {
                        Text(sighting.speciesName.isEmpty ? "Unidentified sighting" : sighting.speciesName)
                            .font(HikeJournalTheme.display(30, relativeTo: .title))
                            .foregroundStyle(.white)
                        if !sighting.scientificName.isEmpty {
                            Text(sighting.scientificName)
                                .font(HikeJournalTheme.body(15))
                                .italic()
                                .foregroundStyle(Color.white.opacity(0.72))
                        }
                        Text("\(sighting.hikeTitle) · \(JournalDate.display(sighting.hikeDate))")
                            .font(HikeJournalTheme.body(14))
                            .foregroundStyle(Color.white.opacity(0.72))
                        if !sighting.locationName.isEmpty {
                            Text(sighting.locationName)
                                .font(HikeJournalTheme.body(14))
                                .foregroundStyle(Color.white.opacity(0.72))
                        }
                        if let latitude = sighting.latitude, let longitude = sighting.longitude {
                            Label(String(format: "%.5f, %.5f", latitude, longitude), systemImage: "mappin.and.ellipse")
                                .font(HikeJournalTheme.body(13))
                                .foregroundStyle(Color.white.opacity(0.62))
                        }
                        if !sighting.caption.isEmpty {
                            Divider().overlay(Color.white.opacity(0.20))
                            Text(sighting.caption)
                                .font(HikeJournalTheme.body(16))
                                .foregroundStyle(Color.white.opacity(0.86))
                        }
                    }
                    .padding(.horizontal, 20)
                    .padding(.bottom, 28)
                }
            }
            .scrollIndicators(.hidden)
        }
        .navigationTitle("Field photo")
        .navigationBarTitleDisplayMode(.inline)
        .toolbarColorScheme(.dark, for: .navigationBar)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Button("Done") { dismiss() }
            }
        }
    }
}

private struct DiscoveryWorkspace: View {
    @ObservedObject var model: AppModel
    @ObservedObject var journal: JournalStore
    @State private var query: String
    @State private var selectedArea: DiscoveryArea?
    @State private var date = Date()
    @State private var radiusKM = 10
    @State private var iconicTaxon = "All"
    @State private var loading = false
    @State private var areaSearchLoading = false
    @State private var creatingQuest = false
    @State private var selectedTaxonIDs: [Int64] = []
    @State private var questSaveMessage: String?
    @State private var previewSelection: DiscoveryTaxonSelection?
    @State private var currentLatitude: Double?
    @State private var currentLongitude: Double?
    @State private var locationError: String?

    init(model: AppModel, journal: JournalStore, initialQuery: String) {
        self.model = model
        self.journal = journal
        _query = State(initialValue: initialQuery)
    }

    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 20) {
                VStack(alignment: .leading, spacing: 5) {
                    Text("WHAT SHOULD I LOOK FOR?")
                        .font(HikeJournalTheme.label(12))
                        .tracking(1.4)
                        .foregroundStyle(HikeJournalTheme.trailText)
                    Text("A living list for one place and season.")
                        .font(HikeJournalTheme.display(32, relativeTo: .title))
                        .foregroundStyle(HikeJournalTheme.ink)
                }

                HStack {
                    TextField("Park, preserve, or area", text: $query)
                        .submitLabel(.search)
                        .onSubmit { searchAreas() }
                    if areaSearchLoading { ProgressView().tint(HikeJournalTheme.trailText) }
                }
                .textFieldStyle(.roundedBorder)
                .task(id: query) {
                    let clean = query.trimmingCharacters(in: .whitespacesAndNewlines)
                    guard currentLatitude == nil else { return }
                    guard clean.count >= 2 else {
                        areaSearchLoading = false
                        return
                    }
                    areaSearchLoading = true
                    try? await Task.sleep(for: .milliseconds(350))
                    guard !Task.isCancelled else { return }
                    await journal.searchDiscoveryAreas(query)
                    areaSearchLoading = false
                }

                Button {
                    useCurrentLocation()
                } label: {
                    Label("Use current location", systemImage: "location.fill")
                }
                .font(HikeJournalTheme.label(14, relativeTo: .headline))
                .foregroundStyle(HikeJournalTheme.trailText)

                if let locationError {
                    Text(locationError)
                        .font(HikeJournalTheme.body(13))
                        .foregroundStyle(HikeJournalTheme.error)
                }

                if currentLatitude != nil {
                    Label("Using your current location", systemImage: "location.fill")
                        .font(HikeJournalTheme.body(13))
                        .foregroundStyle(HikeJournalTheme.moss)
                }

                if selectedArea == nil {
                    ForEach(journal.discoveryAreas.prefix(6)) { area in
                        Button {
                            selectedArea = area
                            query = area.name
                            currentLatitude = nil
                            currentLongitude = nil
                        } label: {
                            HStack {
                                Image(systemName: "mappin.circle.fill")
                                VStack(alignment: .leading) {
                                    Text(area.name).font(HikeJournalTheme.label(15, relativeTo: .headline))
                                    Text(area.locationType).font(HikeJournalTheme.body(12))
                                }
                                Spacer()
                            }
                            .frame(minHeight: 44)
                        }
                        .buttonStyle(.plain)
                        .foregroundStyle(HikeJournalTheme.moss)
                    }
                }

                DatePicker("Hike date", selection: $date, displayedComponents: .date)
                Stepper("Within \(radiusKM) km", value: $radiusKM, in: 1...50)
                Picker("Group", selection: $iconicTaxon) {
                    ForEach(["All", "Plants", "Birds", "Mammals", "Reptiles", "Amphibians", "Insects", "Fungi"], id: \.self) {
                        Text($0).tag($0)
                    }
                }

                Button {
                    discover()
                } label: {
                    Label(loading ? "Looking nearby…" : "Build nearby guide", systemImage: "sparkle.magnifyingglass")
                        .frame(maxWidth: .infinity)
                }
                .buttonStyle(TrailButtonStyle())
                .disabled((selectedArea == nil && currentLatitude == nil) || loading)

                if let nearby = journal.nearbySpecies {
                    Divider().overlay(HikeJournalTheme.line)
                    HStack {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(nearby.areaName)
                                .font(HikeJournalTheme.display(27, relativeTo: .title2))
                            Text("\(nearby.periodLabel) · \(nearby.progress.collectedCount) of \(nearby.progress.totalCount) already in your guide")
                                .font(HikeJournalTheme.body(13))
                                .foregroundStyle(HikeJournalTheme.inkMuted)
                        }
                        Spacer()
                    }
                    QuestTargetPicker(selectedCount: selectedTaxonIDs.count)

                    Text("Tap Select beside the species you want to find. Choose 1–10 targets; we’ll use this search location for the quest.")
                    .font(HikeJournalTheme.body(13))
                    .foregroundStyle(HikeJournalTheme.inkMuted)

                    Button {
                        saveQuest(nearby)
                    } label: {
                        Label(
                            creatingQuest
                                ? "Saving quest…"
                                : selectedTaxonIDs.isEmpty
                                    ? "Choose at least one species"
                                    : "Save as Field Quest",
                            systemImage: "scope"
                        )
                        .frame(maxWidth: .infinity)
                    }
                    .buttonStyle(TrailButtonStyle())
                    .disabled(creatingQuest || selectedTaxonIDs.isEmpty)

                    if let questSaveMessage {
                        Label(questSaveMessage, systemImage: "checkmark.circle.fill")
                            .font(HikeJournalTheme.body(13))
                            .foregroundStyle(HikeJournalTheme.moss)
                    }

                    ForEach(nearby.taxa) { taxon in
                        DiscoveryTaxonRow(
                            taxon: taxon,
                            selectionOrder: selectedTaxonIDs.firstIndex(of: taxon.taxonId).map { $0 + 1 },
                            selectionEnabled: !creatingQuest && (selectedTaxonIDs.count < QUEST_FOCUS_LIMIT
                                || selectedTaxonIDs.contains(taxon.taxonId)),
                            onOpen: {
                                previewSelection = DiscoveryTaxonSelection(nearby: nearby, taxon: taxon)
                            },
                            onToggleSelection: {
                                selectedTaxonIDs = toggleQuestFocus(selectedTaxonIDs, taxonID: taxon.taxonId)
                            }
                        )
                        Divider().overlay(HikeJournalTheme.line)
                    }
                    Text(nearby.sourceGuidance)
                        .font(HikeJournalTheme.body(12))
                        .foregroundStyle(HikeJournalTheme.inkMuted)
                }
            }
            .padding(22)
            .padding(.bottom, 36)
        }
        .scrollIndicators(.hidden)
        .onChange(of: journal.nearbySpecies?.taxa.map(\.taxonId) ?? []) { _, availableTaxonIDs in
            selectedTaxonIDs = selectedTaxonIDs.filter { availableTaxonIDs.contains($0) }
            questSaveMessage = nil
        }
        .sheet(item: $previewSelection) { selection in
            DiscoveryTaxonDetailView(
                model: model,
                journal: journal,
                taxon: selection.taxon,
                sightingsRequest: {
                    try await journal.nearbySightings(
                        nearby: selection.nearby,
                        taxonID: selection.taxon.taxonId
                    )
                }
            )
        }
    }

    private func discover() {
        guard selectedArea != nil || currentLatitude != nil else { return }
        loading = true
        Task {
            await journal.discoverNearbySpecies(
                areaID: selectedArea?.id,
                date: JournalDate.api(date),
                radiusKM: radiusKM,
                iconicTaxa: iconicTaxon == "All" ? [] : [iconicTaxon],
                latitude: currentLatitude,
                longitude: currentLongitude,
                limit: 50
            )
            loading = false
        }
    }

    private func searchAreas() {
        areaSearchLoading = true
        Task {
            await journal.searchDiscoveryAreas(query)
            areaSearchLoading = false
        }
    }

    private func useCurrentLocation() {
        locationError = nil
        areaSearchLoading = false
        loading = true
        Task {
            do {
                let location = try await model.currentLocation()
                selectedArea = nil
                query = "Current location"
                currentLatitude = location.coordinate.latitude
                currentLongitude = location.coordinate.longitude
                await journal.discoverNearbySpecies(
                    areaID: nil,
                    date: JournalDate.api(date),
                    radiusKM: radiusKM,
                    iconicTaxa: iconicTaxon == "All" ? [] : [iconicTaxon],
                    latitude: currentLatitude,
                    longitude: currentLongitude,
                    limit: 50
                )
            } catch {
                locationError = (error as? LocalizedError)?.errorDescription ?? "HikeJournal couldn't read your current location."
            }
            loading = false
        }
    }

    private func saveQuest(_ nearby: NearbySpecies) {
        guard !selectedTaxonIDs.isEmpty,
              nearby.latitude != nil,
              nearby.longitude != nil else { return }
        creatingQuest = true
        questSaveMessage = nil
        let focusTaxonIDs = selectedTaxonIDs
        let draft = SpeciesQuestDraft(
            areaID: nearby.areaId.isEmpty ? nil : nearby.areaId,
            areaName: nearby.areaName,
            latitude: nearby.latitude,
            longitude: nearby.longitude,
            targetDate: nearby.targetDate,
            radiusKM: nearby.radiusKm,
            iconicTaxon: nearby.iconicTaxon,
            title: "\(nearby.areaName) · \(nearby.periodLabel)",
            linkedHikeID: nil,
            resultLimit: nearby.resultLimit
        )
        Task {
            if await journal.createQuest(draft, focusTaxonIDs: focusTaxonIDs) != nil {
                selectedTaxonIDs = []
                questSaveMessage = "Field Quest saved. Find it in Field Quests."
            }
            creatingQuest = false
        }
    }
}

private struct DiscoveryTaxonSelection: Identifiable {
    let nearby: NearbySpecies
    let taxon: DiscoveryTaxon

    var id: Int64 { taxon.id }
}

private struct QuestTargetPicker: View {
    let selectedCount: Int

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Label("Quest targets", systemImage: "scope")
                    .font(HikeJournalTheme.label(13, relativeTo: .headline))
                    .foregroundStyle(HikeJournalTheme.trailText)
                Spacer()
                Text("\(selectedCount)/\(QUEST_FOCUS_LIMIT)")
                    .font(HikeJournalTheme.label(13, relativeTo: .headline))
                    .foregroundStyle(selectedCount > 0 ? HikeJournalTheme.moss : HikeJournalTheme.inkMuted)
            }
            HStack(spacing: 6) {
                ForEach(0..<QUEST_FOCUS_LIMIT, id: \.self) { index in
                    Circle()
                        .fill(index < selectedCount ? HikeJournalTheme.fern : HikeJournalTheme.line)
                        .frame(width: 18, height: 18)
                        .overlay {
                            Text("\(index + 1)")
                                .font(.system(size: 9, weight: .bold, design: .rounded))
                                .foregroundStyle(index < selectedCount ? .white : HikeJournalTheme.inkMuted)
                        }
                }
            }
        }
        .padding(.horizontal, 15)
        .padding(.vertical, 12)
        .background(HikeJournalTheme.fern.opacity(0.10), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
        .accessibilityElement(children: .combine)
        .accessibilityLabel("\(selectedCount) of \(QUEST_FOCUS_LIMIT) quest targets selected")
    }
}

private struct DiscoveryTaxonRow: View {
    let taxon: DiscoveryTaxon
    let selectionOrder: Int?
    let selectionEnabled: Bool
    let onOpen: (() -> Void)?
    let onToggleSelection: (() -> Void)?

    init(
        taxon: DiscoveryTaxon,
        selectionOrder: Int? = nil,
        selectionEnabled: Bool = true,
        onOpen: (() -> Void)? = nil,
        onToggleSelection: (() -> Void)? = nil
    ) {
        self.taxon = taxon
        self.selectionOrder = selectionOrder
        self.selectionEnabled = selectionEnabled
        self.onOpen = onOpen
        self.onToggleSelection = onToggleSelection
    }

    var body: some View {
        HStack(spacing: 14) {
            if let onOpen {
                Button(action: onOpen) {
                    rowContent
                }
                .buttonStyle(.plain)
            } else {
                rowContent
            }

            if let onToggleSelection {
                Button(action: onToggleSelection) {
                    VStack(spacing: 3) {
                        Image(systemName: selectionOrder == nil ? "circle" : "checkmark.circle.fill")
                            .font(.title3)
                        Text(selectionOrder.map { "Selected \($0)" } ?? "Select")
                            .font(HikeJournalTheme.label(10, relativeTo: .caption))
                            .lineLimit(1)
                    }
                    .frame(width: 66, height: 48)
                }
                .buttonStyle(.plain)
                .foregroundStyle(selectionOrder == nil ? HikeJournalTheme.trailText : HikeJournalTheme.fern)
                .disabled(!selectionEnabled)
                .opacity(selectionEnabled ? 1 : 0.42)
                .accessibilityLabel(selectionOrder.map { "Selected target \($0)" } ?? "Select \(taxon.commonName)")
                .accessibilityHint(selectionEnabled ? "Adds or removes this species from the Field Quest." : "The quest already has ten targets.")
            }
        }
        .padding(.vertical, 9)
        .accessibilityElement(children: .combine)
    }

    private var rowContent: some View {
        HStack(spacing: 14) {
            JournalRemoteImage(urlString: taxon.referencePhoto?.url ?? "", fallback: iconicSymbol(taxon.iconicTaxonName))
                .frame(width: 72, height: 72)
                .clipShape(Circle())
            VStack(alignment: .leading, spacing: 2) {
                Text(taxon.commonName)
                    .font(HikeJournalTheme.display(20, relativeTo: .title3))
                Text(taxon.scientificName).font(HikeJournalTheme.body(12)).italic()
                Text(taxon.frequencyBand)
                    .font(HikeJournalTheme.body(12))
                    .foregroundStyle(HikeJournalTheme.inkMuted)
            }
            Spacer()
            if taxon.collected {
                Image(systemName: "checkmark.seal.fill")
                    .foregroundStyle(HikeJournalTheme.fern)
                    .accessibilityLabel("Already in your guide")
            }
        }
    }
}

private struct DiscoveryTaxonDetailView: View {
    @ObservedObject var model: AppModel
    @ObservedObject var journal: JournalStore
    let taxon: DiscoveryTaxon
    let sightingsRequest: () async throws -> QuestSightingsMap
    @Environment(\.dismiss) private var dismiss
    @State private var sightings: QuestSightingsMap?
    @State private var currentLocation: MapCurrentLocation?
    @State private var loadingSightings = false
    @State private var errorMessage: String?

    var body: some View {
        NavigationStack {
            ZStack {
                ParchmentBackground()
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 18) {
                        JournalRemoteImage(
                            urlString: taxon.collectionPhotoUrl ?? taxon.referencePhoto?.url ?? "",
                            fallback: iconicSymbol(taxon.iconicTaxonName)
                        )
                        .frame(maxWidth: .infinity)
                        .frame(height: 260)
                        .clipped()

                        Text(taxon.commonName)
                            .font(HikeJournalTheme.display(34, relativeTo: .largeTitle))
                            .foregroundStyle(HikeJournalTheme.ink)
                        Text(taxon.scientificName)
                            .font(HikeJournalTheme.body(16))
                            .italic()
                            .foregroundStyle(HikeJournalTheme.inkMuted)
                        if !taxon.matchReason.isEmpty {
                            Text(taxon.matchReason)
                                .font(HikeJournalTheme.body(15))
                                .foregroundStyle(HikeJournalTheme.inkMuted)
                        }
                        if !taxon.wikipediaSummary.isEmpty {
                            Text(taxon.wikipediaSummary)
                                .font(HikeJournalTheme.body(16))
                                .foregroundStyle(HikeJournalTheme.ink)
                        }
                        if let url = URL(string: taxon.wikipediaUrl), !taxon.wikipediaUrl.isEmpty {
                            Link("Read species notes", destination: url)
                                .font(HikeJournalTheme.label(14, relativeTo: .headline))
                                .foregroundStyle(HikeJournalTheme.trailText)
                        }

                        Button {
                            loadSightings()
                        } label: {
                            Label(loadingSightings ? "Loading sightings…" : "View sightings", systemImage: "map")
                                .frame(maxWidth: .infinity)
                        }
                        .buttonStyle(TrailButtonStyle())
                        .disabled(loadingSightings)

                        if let errorMessage {
                            Text(errorMessage)
                                .font(HikeJournalTheme.body(13))
                                .foregroundStyle(HikeJournalTheme.error)
                        }

                        if let sightings {
                            Text("\(sightings.mappedCount) mapped iNaturalist sightings")
                                .font(HikeJournalTheme.label(14, relativeTo: .headline))
                                .foregroundStyle(HikeJournalTheme.moss)
                            if let style = model.maps.style,
                               let surface = try? HikeJournalMapSurface(
                                   scene: mapScene(sightings),
                                   style: style,
                                   styleCredential: model.maps.styleCredential,
                                   cameraBehavior: .fitOnce
                               ) {
                                surface.frame(height: 340)
                            }
                            Text(sightings.sourceGuidance)
                                .font(HikeJournalTheme.body(12))
                                .foregroundStyle(HikeJournalTheme.inkMuted)
                        }
                    }
                    .padding(22)
                    .padding(.bottom, 36)
                }
                .scrollIndicators(.hidden)
            }
            .navigationTitle("Species details")
            .navigationBarTitleDisplayMode(.inline)
            .task { await model.maps.start() }
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) { Button("Done") { dismiss() } }
            }
        }
    }

    private func loadSightings() {
        loadingSightings = true
        errorMessage = nil
        Task {
            do {
                let result = try await sightingsRequest()
                sightings = result
                if let location = try? await model.currentLocation(),
                   let coordinate = try? GeoCoordinate(
                       latitude: location.coordinate.latitude,
                       longitude: location.coordinate.longitude
                   ) {
                    currentLocation = try? MapCurrentLocation(
                        coordinate: coordinate,
                        horizontalAccuracyMeters: max(0, location.horizontalAccuracy),
                        recordedAt: location.timestamp
                    )
                }
            } catch {
                errorMessage = (error as? LocalizedError)?.errorDescription ?? "iNaturalist sightings could not be loaded."
            }
            loadingSightings = false
        }
    }

    private func mapScene(_ result: QuestSightingsMap) -> MapScene {
        let points = result.sightings.compactMap { sighting -> MapPoint? in
            guard let coordinate = try? GeoCoordinate(
                latitude: sighting.latitude,
                longitude: sighting.longitude
            ) else { return nil }
            return try? MapPoint(
                id: "inat:\(sighting.id)",
                kind: .discovery,
                title: result.commonName,
                detail: sighting.placeGuess,
                coordinate: coordinate
            )
        }
        return MapScene(currentLocation: currentLocation, points: points)
    }
}

private struct QuestList: View {
    @ObservedObject var model: AppModel
    @ObservedObject var journal: JournalStore
    let quests: [FieldQuest]

    var body: some View {
        if quests.isEmpty {
            ContentUnavailableView(
                "No Field Quests yet",
                systemImage: "scope",
                description: Text("Build a nearby guide in Discover, then save it for your next outing.")
            )
        } else {
            ScrollView {
                LazyVStack(spacing: 0) {
                    ForEach(quests) { quest in
                        NavigationLink {
                            QuestDetailView(model: model, journal: journal, quest: quest)
                        } label: {
                            HStack(spacing: 15) {
                                ZStack {
                                    Circle().fill(HikeJournalTheme.fern.opacity(0.14))
                                    Image(systemName: "scope").foregroundStyle(HikeJournalTheme.moss)
                                }
                                .frame(width: 58, height: 58)
                                VStack(alignment: .leading, spacing: 3) {
                                    Text(quest.title).font(HikeJournalTheme.display(22, relativeTo: .title3))
                                    Text("\(quest.areaName) · \(quest.periodLabel)")
                                        .font(HikeJournalTheme.body(13))
                                        .foregroundStyle(HikeJournalTheme.inkMuted)
                                    Text("\(quest.progress.collectedCount) of \(quest.progress.totalCount) found")
                                        .font(HikeJournalTheme.label(12, relativeTo: .caption))
                                        .foregroundStyle(HikeJournalTheme.trailText)
                                }
                                Spacer()
                                Image(systemName: "chevron.right").font(.caption.weight(.bold))
                            }
                            .padding(.horizontal, 22)
                            .padding(.vertical, 14)
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        Divider().overlay(HikeJournalTheme.line).padding(.leading, 22)
                    }
                }
                .padding(.bottom, 36)
            }
            .scrollIndicators(.hidden)
        }
    }
}

private struct QuestDetailView: View {
    @Environment(\.dismiss) private var dismiss
    @ObservedObject var model: AppModel
    @ObservedObject var journal: JournalStore
    @State var quest: FieldQuest
    @State private var showingDelete = false
    @State private var previewTaxon: DiscoveryTaxon?

    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 17) {
                Text(quest.areaName.uppercased())
                    .font(HikeJournalTheme.label(12)).tracking(1.3).foregroundStyle(HikeJournalTheme.trailText)
                Text(quest.title).font(HikeJournalTheme.display(36, relativeTo: .largeTitle))
                Text("\(quest.periodLabel) · within \(quest.radiusKm) km")
                    .font(HikeJournalTheme.body()).foregroundStyle(HikeJournalTheme.inkMuted)
                ProgressView(value: Double(quest.progress.collectedCount), total: Double(max(1, quest.progress.totalCount)))
                    .tint(HikeJournalTheme.fern)
                Text("\(quest.progress.remainingCount) still to notice")
                    .font(HikeJournalTheme.label(14, relativeTo: .subheadline))
                Divider().overlay(HikeJournalTheme.line)
                ForEach(quest.taxa) { taxon in
                    Button { previewTaxon = taxon } label: {
                        DiscoveryTaxonRow(taxon: taxon)
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(22)
            .padding(.bottom, 36)
        }
        .background(ParchmentBackground())
        .navigationTitle("Field Quest")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Menu {
                    Button(quest.status == "completed" ? "Reopen" : "Mark complete") {
                        let next = quest.status == "completed" ? "active" : "completed"
                        Task {
                            if let updated = await journal.updateQuest(
                                id: quest.id,
                                update: SpeciesQuestUpdate(
                                    title: nil,
                                    status: next,
                                    linkedHikeID: nil,
                                    setLinkedHike: false,
                                    focusTaxonIDs: nil
                                )
                            ) { quest = updated }
                        }
                    }
                    Button("Delete quest", role: .destructive) { showingDelete = true }
                } label: { Image(systemName: "ellipsis.circle") }
            }
        }
        .confirmationDialog("Delete this Field Quest?", isPresented: $showingDelete) {
            Button("Delete quest", role: .destructive) {
                Task { if await journal.deleteQuest(id: quest.id) { dismiss() } }
            }
            Button("Cancel", role: .cancel) {}
        }
        .sheet(item: $previewTaxon) { taxon in
            DiscoveryTaxonDetailView(
                model: model,
                journal: journal,
                taxon: taxon,
                sightingsRequest: { try await journal.questSightings(questID: quest.id, taxonID: taxon.taxonId) }
            )
        }
    }
}

private struct SpeciesReviewList: View {
    @ObservedObject var journal: JournalStore
    let items: [ReviewItem]
    let inatConnected: Bool
    let onConnect: () -> Void
    @State private var managingGroups = false

    var body: some View {
        VStack(spacing: 0) {
            if waitingCount > 0 || journal.isReviewBatchWorking {
                VStack(alignment: .leading, spacing: 9) {
                    Text("SMART GROUPED IDENTIFICATION")
                        .font(HikeJournalTheme.label(11))
                        .tracking(1.1)
                        .foregroundStyle(HikeJournalTheme.trailText)
                    Text("Photos taken together can be read as one field encounter; unmatched photos stay individual.")
                        .font(HikeJournalTheme.body(14))
                        .foregroundStyle(HikeJournalTheme.inkMuted)
                    if let status = journal.reviewBatchStatus, journal.isReviewBatchWorking {
                        ProgressView(
                            value: Double(status.processedCount),
                            total: Double(max(1, status.totalPhotos))
                        )
                        .tint(HikeJournalTheme.trailText)
                        Text("Reading \(status.processedCount) of \(status.totalPhotos) photos")
                            .font(HikeJournalTheme.body(13))
                            .foregroundStyle(HikeJournalTheme.inkMuted)
                    }
                    if journal.isReviewBatchWorking {
                        Button("Stop identification", role: .cancel) {
                            Task { await journal.cancelReviewBatch() }
                        }
                        .font(HikeJournalTheme.label(14, relativeTo: .subheadline))
                        .foregroundStyle(HikeJournalTheme.error)
                    }
                    if !inatConnected {
                        Button("Connect iNaturalist", action: onConnect)
                            .buttonStyle(TrailButtonStyle())
                    }
                    Button(journal.isReviewBatchWorking ? "Identification running…" : "Identify \(waitingCount) waiting photo\(waitingCount == 1 ? "" : "s")") {
                        Task { await journal.startReviewBatchRecommendations() }
                    }
                    .buttonStyle(.borderedProminent)
                    .tint(HikeJournalTheme.moss)
                    .disabled(journal.isReviewBatchWorking || waitingCount == 0 || !inatConnected)
                    if !journal.isReviewBatchWorking && waitingCount > 0 {
                        Button("Manage groups") { managingGroups = true }
                            .font(HikeJournalTheme.label(14, relativeTo: .subheadline))
                            .foregroundStyle(HikeJournalTheme.moss)
                    }
                }
                .padding(.horizontal, 22)
                .padding(.vertical, 16)
                Divider().overlay(HikeJournalTheme.line)
            }

            if items.isEmpty {
                VStack(spacing: 14) {
                    ContentUnavailableView(
                        "Review queue is clear",
                        systemImage: "checkmark.seal",
                        description: Text("Media queued for identification appears here with its identification provenance.")
                    )
                    if !inatConnected {
                        Button("Connect iNaturalist", action: onConnect)
                            .buttonStyle(TrailButtonStyle())
                    }
                }
                .padding(.bottom, 24)
            } else {
                SpeciesReviewCardDeck(
                    journal: journal,
                    items: items,
                    inatConnected: inatConnected,
                    onConnect: onConnect
                )
            }
        }
        .sheet(isPresented: $managingGroups) {
            ReviewGroupingPlanner(
                items: items.filter { $0.candidates.isEmpty },
                journal: journal
            ) {
                managingGroups = false
            }
        }
    }

    private var waitingCount: Int {
        items.filter { $0.candidates.isEmpty }.count
    }
}

private struct ReviewGroupingPlanner: View {
    let items: [ReviewItem]
    @ObservedObject var journal: JournalStore
    let close: () -> Void
    @State private var separatePhotoIDs: Set<String> = []

    private var proposedGroups: [ReviewPhotoGroup] {
        splitReviewPhotoGroups(
            buildReviewPhotoGroups(items),
            separatePhotoIds: separatePhotoIDs
        )
    }

    var body: some View {
        NavigationStack {
            ZStack {
                ParchmentBackground()
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 18) {
                        Text("MANAGE GROUPS")
                            .font(HikeJournalTheme.label(11))
                            .tracking(1.1)
                            .foregroundStyle(HikeJournalTheme.trailText)
                        Text("Photos from the same outing can share one identification request. Split any photo that deserves its own suggestion.")
                            .font(HikeJournalTheme.body(15))
                            .foregroundStyle(HikeJournalTheme.inkMuted)
                        Text("\(items.count) waiting · \(proposedGroups.count) identification request\(proposedGroups.count == 1 ? "" : "s")")
                            .font(HikeJournalTheme.label(14, relativeTo: .headline))
                            .foregroundStyle(HikeJournalTheme.moss)

                        ForEach(Array(proposedGroups.enumerated()), id: \.offset) { index, group in
                            VStack(alignment: .leading, spacing: 10) {
                                Text(group.items.count > 1 ? "Group \(index + 1) · \(group.items.count) photos" : "Individual photo")
                                    .font(HikeJournalTheme.label(14, relativeTo: .headline))
                                ForEach(group.items) { item in
                                    HStack(spacing: 10) {
                                        JournalRemoteImage(urlString: item.photo.url, fallback: "photo")
                                            .frame(width: 52, height: 52)
                                            .clipped()
                                        VStack(alignment: .leading, spacing: 2) {
                                            Text(item.hikeTitle)
                                                .font(HikeJournalTheme.body(13))
                                            Text(JournalDate.display(item.hikeDate))
                                                .font(HikeJournalTheme.body(12))
                                                .foregroundStyle(HikeJournalTheme.inkMuted)
                                        }
                                        Spacer()
                                        if group.items.count > 1 {
                                            Button(separatePhotoIDs.contains(item.id) ? "Keep grouped" : "Split") {
                                                if separatePhotoIDs.contains(item.id) {
                                                    separatePhotoIDs.remove(item.id)
                                                } else {
                                                    separatePhotoIDs.insert(item.id)
                                                }
                                            }
                                            .font(HikeJournalTheme.label(12, relativeTo: .caption))
                                            .foregroundStyle(HikeJournalTheme.trailText)
                                        }
                                    }
                                }
                            }
                            .padding(14)
                            .background(HikeJournalTheme.paper.opacity(0.72))
                            .overlay(RoundedRectangle(cornerRadius: 12).stroke(HikeJournalTheme.line))
                        }
                    }
                    .padding(22)
                    .padding(.bottom, 36)
                }
            }
            .navigationTitle("Review groups")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) { Button("Cancel") { close() } }
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Identify") {
                        Task {
                            await journal.startReviewBatchRecommendations(groups: proposedGroups.map(\.photoIds))
                            close()
                        }
                    }
                    .disabled(journal.isReviewBatchWorking || proposedGroups.isEmpty)
                }
            }
        }
    }
}

private struct SpeciesReviewCardDeck: View {
    @ObservedObject var journal: JournalStore
    let items: [ReviewItem]
    let inatConnected: Bool
    let onConnect: () -> Void
    @State private var selectedID: String

    init(
        journal: JournalStore,
        items: [ReviewItem],
        inatConnected: Bool,
        onConnect: @escaping () -> Void
    ) {
        self.journal = journal
        self.items = items
        self.inatConnected = inatConnected
        self.onConnect = onConnect
        _selectedID = State(initialValue: items.first?.id ?? "")
    }

    var body: some View {
        VStack(spacing: 8) {
            if items.count > 1 {
                Text("Swipe left or right to move through photos")
                    .font(HikeJournalTheme.label(13, relativeTo: .subheadline))
                    .foregroundStyle(HikeJournalTheme.inkMuted)
                    .padding(.top, 8)
            }

            TabView(selection: $selectedID) {
                ForEach(items) { item in
                    ReviewCardPage(
                        journal: journal,
                        item: item,
                        inatConnected: inatConnected,
                        onConnect: onConnect,
                        position: position(of: item),
                        total: items.count,
                        onAdvance: advance
                    )
                    .tag(item.id)
                }
            }
            .tabViewStyle(.page(indexDisplayMode: items.count > 1 ? .automatic : .never))
            .frame(maxWidth: .infinity, minHeight: 590, maxHeight: .infinity)
        }
        .onAppear { syncSelection() }
        .onChange(of: itemIDs) { _, _ in syncSelection() }
    }

    private var itemIDs: [String] { items.map(\.id) }

    private func position(of item: ReviewItem) -> Int {
        (items.firstIndex(where: { $0.id == item.id }) ?? 0) + 1
    }

    private func syncSelection() {
        if !itemIDs.contains(selectedID) {
            selectedID = itemIDs.first ?? ""
        }
    }

    private func advance(after id: String) {
        guard let index = items.firstIndex(where: { $0.id == id }) else { return }
        if index < items.index(before: items.endIndex) {
            selectedID = items[index + 1].id
        } else if index > items.startIndex {
            selectedID = items[index - 1].id
        }
    }
}

private struct ReviewCardPage: View {
    @ObservedObject var journal: JournalStore
    let item: ReviewItem
    let inatConnected: Bool
    let onConnect: () -> Void
    let position: Int
    let total: Int
    let onAdvance: (String) -> Void
    @State private var working = false
    @State private var recommendationTask: Task<Void, Never>?
    @State private var selectedCandidateIndex = 0

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                ZStack(alignment: .bottomLeading) {
                    JournalRemoteImage(urlString: item.photo.url, fallback: "photo")
                        .frame(height: 292)
                        .clipped()
                        .overlay {
                            LinearGradient(
                                colors: [.clear, HikeJournalTheme.moss.opacity(0.88)],
                                startPoint: .center,
                                endPoint: .bottom
                            )
                        }
                    VStack(alignment: .leading, spacing: 3) {
                        Text("PHOTO \(position) OF \(total)")
                            .font(HikeJournalTheme.label(11))
                            .tracking(1.1)
                        Text(item.hikeTitle)
                            .font(HikeJournalTheme.display(28, relativeTo: .title2))
                            .lineLimit(2)
                        Text(item.locationName.isEmpty ? JournalDate.display(item.hikeDate) : item.locationName)
                            .font(HikeJournalTheme.body(14))
                            .lineLimit(1)
                    }
                    .foregroundStyle(HikeJournalTheme.paper)
                    .padding(18)
                }

                VStack(alignment: .leading, spacing: 14) {
                    IdentificationSafetyReminder()
                    if item.candidates.isEmpty {
                        waitingContent
                    } else {
                        candidateContent
                    }
                }
                .padding(18)
            }
            .background(HikeJournalTheme.paper)
            .clipShape(RoundedRectangle(cornerRadius: 22, style: .continuous))
            .overlay {
                RoundedRectangle(cornerRadius: 22, style: .continuous)
                    .stroke(HikeJournalTheme.line, lineWidth: 1)
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 8)
        }
        .onDisappear { recommendationTask?.cancel() }
        .onChange(of: item.candidates.count) { _, count in
            selectedCandidateIndex = min(selectedCandidateIndex, max(0, count - 1))
        }
    }

    @ViewBuilder
    private var waitingContent: some View {
        Text("Awaiting a suggestion")
            .font(HikeJournalTheme.display(27, relativeTo: .title2))
            .foregroundStyle(HikeJournalTheme.ink)
        Text("Ask iNaturalist for a field identification, or swipe to keep moving through the queue.")
            .font(HikeJournalTheme.body(15))
            .foregroundStyle(HikeJournalTheme.inkMuted)

        if working {
            Button("Stop asking", role: .cancel) {
                recommendationTask?.cancel()
                recommendationTask = nil
                working = false
            }
            .buttonStyle(.borderedProminent)
            .tint(HikeJournalTheme.moss)
        } else if inatConnected {
            Button {
                working = true
                recommendationTask = Task { @MainActor in
                    defer {
                        working = false
                        recommendationTask = nil
                    }
                    _ = await journal.requestReviewRecommendation(photoID: item.photo.id)
                }
            } label: {
                Label("Ask iNaturalist for suggestions", systemImage: "sparkle.magnifyingglass")
                    .frame(maxWidth: .infinity)
            }
            .buttonStyle(TrailButtonStyle())
        } else {
            Button("Connect iNaturalist", action: onConnect)
                .buttonStyle(TrailButtonStyle())
        }

        HStack(spacing: 10) {
            Button {
                onAdvance(item.id)
            } label: {
                Label("Skip", systemImage: "forward.fill")
                    .frame(maxWidth: .infinity)
            }
            .buttonStyle(.bordered)
            .disabled(working || !hasNext)

            removeButton
        }
    }

    @ViewBuilder
    private var candidateContent: some View {
        Text("Choose the best match")
            .font(HikeJournalTheme.display(27, relativeTo: .title2))
            .foregroundStyle(HikeJournalTheme.ink)
        Text("The first option is iNaturalist’s current suggestion.")
            .font(HikeJournalTheme.body(15))
            .foregroundStyle(HikeJournalTheme.inkMuted)

        ForEach(Array(item.candidates.prefix(5).enumerated()), id: \.offset) { index, candidate in
            Button {
                selectedCandidateIndex = index
            } label: {
                HStack(alignment: .top, spacing: 11) {
                    Image(systemName: selectedCandidateIndex == index ? "checkmark.circle.fill" : "circle")
                        .foregroundStyle(selectedCandidateIndex == index ? HikeJournalTheme.moss : HikeJournalTheme.inkMuted)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(candidate.commonName.isEmpty ? candidate.scientificName : candidate.commonName)
                            .font(HikeJournalTheme.label(16, relativeTo: .headline))
                            .foregroundStyle(HikeJournalTheme.ink)
                        if !candidate.scientificName.isEmpty {
                            Text(candidate.scientificName)
                                .font(HikeJournalTheme.body(13))
                                .italic()
                                .foregroundStyle(HikeJournalTheme.inkMuted)
                        }
                        if let confidence = reviewConfidenceLabel(candidate.confidence) {
                            Text(confidence)
                                .font(HikeJournalTheme.body(12))
                                .foregroundStyle(HikeJournalTheme.inkMuted)
                        }
                        Text(candidate.ecology.displayLabel)
                            .font(HikeJournalTheme.body(12))
                            .foregroundStyle(ecologyColor(candidate.ecology))
                    }
                    Spacer(minLength: 0)
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .disabled(working)
        }

        Button {
            guard item.candidates.indices.contains(selectedCandidateIndex) else { return }
            decide(action: "confirm", candidate: item.candidates[selectedCandidateIndex])
        } label: {
            Label("\(selectedCandidateIndex == 0 ? "Confirm ID" : "Use this ID")", systemImage: "checkmark")
                .frame(maxWidth: .infinity)
        }
        .buttonStyle(TrailButtonStyle())
        .disabled(working || item.candidates.isEmpty)

        HStack(spacing: 10) {
            Button("Reject suggestion", role: .destructive) {
                decide(action: "reject", candidate: nil)
            }
            .frame(maxWidth: .infinity)
            .buttonStyle(.bordered)
            .disabled(working)

            Button {
                onAdvance(item.id)
            } label: {
                Label("Skip", systemImage: "forward.fill")
                    .frame(maxWidth: .infinity)
            }
            .buttonStyle(.bordered)
            .disabled(working || !hasNext)
        }
        removeButton
    }

    private var hasNext: Bool { position < total }

    private var removeButton: some View {
        Button {
            removeFromReview()
        } label: {
            Label("Remove from review", systemImage: "xmark.circle")
                .frame(maxWidth: .infinity)
        }
        .buttonStyle(.bordered)
        .tint(HikeJournalTheme.error)
        .disabled(working || journal.isReviewBatchWorking)
    }

    private func decide(action: String, candidate: ReviewCandidate?) {
        working = true
        Task {
            let saved = await journal.decideReview(
                photoID: item.photo.id,
                observationID: item.observationId,
                action: action,
                candidate: candidate
            )
            working = false
            if saved { onAdvance(item.id) }
        }
    }

    private func removeFromReview() {
        guard !working else { return }
        working = true
        Task {
            let saved = await journal.queueSpeciesReview(
                photoID: item.photo.id,
                hikeID: item.hikeId ?? "everyday",
                queued: false
            )
            working = false
            if saved { onAdvance(item.id) }
        }
    }
}

private struct PublishingWorkspace: View {
    @ObservedObject var journal: JournalStore
    let queue: PublishQueue?
    @ObservedObject var oauth: INaturalistWebSession
    let callbackScheme: String
    let handleCallback: (URL) -> Bool
    @State private var bulkGeoprivacy = "open"
    @State private var showingBulkPublishConfirmation = false

    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 18) {
                VStack(alignment: .leading, spacing: 5) {
                    Text("INATURALIST")
                        .font(HikeJournalTheme.label(12)).tracking(1.4).foregroundStyle(HikeJournalTheme.trailText)
                    Text(queue?.connected == true ? "Confirmed sightings, ready to share." : "Connect before publishing.")
                        .font(HikeJournalTheme.display(32, relativeTo: .title))
                    Text("Publishing makes the selected observation and its location public according to your geoprivacy choice.")
                        .font(HikeJournalTheme.body(15)).foregroundStyle(HikeJournalTheme.inkMuted)
                }

                if queue?.connected != true {
                    Button(oauth.isAuthenticating ? "Connecting…" : "Connect iNaturalist") {
                        connect()
                    }
                    .buttonStyle(TrailButtonStyle())
                    .disabled(oauth.isAuthenticating)
                }

                if let queue {
                    HStack(spacing: 30) {
                        FieldMetric(value: "\(queue.readyCount)", label: "ready")
                        FieldMetric(value: "\(queue.needsAttentionCount)", label: "attention")
                        FieldMetric(value: "\(queue.postedCount)", label: "posted")
                    }
                    Divider().overlay(HikeJournalTheme.line)

                    if queue.connected && (queue.readyCount > 0 || journal.isPublishBatchWorking) {
                        VStack(alignment: .leading, spacing: 10) {
                            Text("PUBLISH READY OBSERVATIONS")
                                .font(HikeJournalTheme.label(11))
                                .tracking(1.1)
                                .foregroundStyle(HikeJournalTheme.trailText)
                            Text("Share every ready, confirmed field encounter with one location-privacy choice.")
                                .font(HikeJournalTheme.body(14))
                                .foregroundStyle(HikeJournalTheme.inkMuted)

                            if let status = journal.publishBatchStatus, journal.isPublishBatchWorking {
                                ProgressView(
                                    value: Double(status.processedPhotoCount),
                                    total: Double(max(1, status.totalPhotos))
                                )
                                .tint(HikeJournalTheme.trailText)
                                Text("Published \(status.processedPhotoCount) of \(status.totalPhotos) photos")
                                    .font(HikeJournalTheme.body(13))
                                    .foregroundStyle(HikeJournalTheme.inkMuted)
                            }
                            if journal.isPublishBatchWorking {
                                Button("Stop publishing", role: .cancel) {
                                    Task { await journal.cancelPublishBatch() }
                                }
                                .font(HikeJournalTheme.label(14, relativeTo: .subheadline))
                                .foregroundStyle(HikeJournalTheme.error)
                            }

                            Picker("Location privacy", selection: $bulkGeoprivacy) {
                                Text("Open location").tag("open")
                                Text("Obscured location").tag("obscured")
                                Text("Private location").tag("private")
                            }
                            .pickerStyle(.menu)
                            .disabled(journal.isPublishBatchWorking)

                            Button(journal.isPublishBatchWorking ? "Publishing observations…" : "Publish \(queue.readyCount) ready observation\(queue.readyCount == 1 ? "" : "s")") {
                                showingBulkPublishConfirmation = true
                            }
                            .buttonStyle(.borderedProminent)
                            .tint(HikeJournalTheme.moss)
                            .disabled(journal.isPublishBatchWorking || queue.readyCount == 0)
                        }
                        .padding(.vertical, 2)
                        Divider().overlay(HikeJournalTheme.line)
                    }

                    ForEach(queue.items) { item in
                        PublishItemView(journal: journal, item: item, connected: queue.connected)
                        Divider().overlay(HikeJournalTheme.line)
                    }
                }
            }
            .padding(22)
            .padding(.bottom, 36)
        }
        .scrollIndicators(.hidden)
        .confirmationDialog(
            "Publish \(queue?.readyCount ?? 0) confirmed observation\((queue?.readyCount ?? 0) == 1 ? "" : "s")?",
            isPresented: $showingBulkPublishConfirmation,
            titleVisibility: .visible
        ) {
            Button("Publish publicly with \(bulkPrivacyLabel)") {
                Task {
                    await journal.startPublishBatch(
                        options: PublishOptions(
                            observationIds: [],
                            geoprivacy: bulkGeoprivacy
                        )
                    )
                }
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("This sends every ready observation and its selected photos to iNaturalist. Location visibility will be \(bulkPrivacyLabel.lowercased()).")
        }
    }

    private var bulkPrivacyLabel: String {
        switch bulkGeoprivacy {
        case "private": "Private"
        case "obscured": "Obscured"
        default: "Open"
        }
    }

    private func connect() {
        Task {
            do {
                let url = try await journal.inaturalistAuthorizationURL()
                oauth.start(url: url, callbackScheme: callbackScheme) { callback in
                    if let callback { _ = handleCallback(callback) }
                    Task { await journal.loadReviewAndPublishing() }
                }
            } catch {
                oauth.show(error)
            }
        }
    }
}

private struct PublishItemView: View {
    @ObservedObject var journal: JournalStore
    let item: PublishItem
    let connected: Bool
    @State private var working = false
    @State private var publishTask: Task<Void, Never>?
    @State private var geoprivacy = "open"

    var body: some View {
        HStack(alignment: .top, spacing: 14) {
            JournalRemoteImage(urlString: item.photo.url, fallback: "photo")
                .frame(width: 92, height: 92)
                .clipped()
            VStack(alignment: .leading, spacing: 4) {
                Text(item.commonName).font(HikeJournalTheme.display(21, relativeTo: .title3))
                Text(item.scientificName).font(HikeJournalTheme.body(12)).italic()
                Text(item.hikeTitle).font(HikeJournalTheme.body(12)).foregroundStyle(HikeJournalTheme.inkMuted)
                if item.state == "posted", let url = URL(string: item.inatUrl) {
                    Link("View on iNaturalist", destination: url)
                        .font(HikeJournalTheme.label(13, relativeTo: .subheadline))
                } else {
                    Menu {
                        Picker("Geoprivacy", selection: $geoprivacy) {
                            Text("Open location").tag("open")
                            Text("Obscured location").tag("obscured")
                            Text("Private location").tag("private")
                        }
                    } label: {
                        Label(geoprivacy.capitalized, systemImage: "location.shield")
                    }
                    .font(HikeJournalTheme.body(12))
                    .disabled(journal.isPublishBatchWorking)
                    if working {
                        Button("Stop publishing", role: .cancel) {
                            publishTask?.cancel()
                            publishTask = nil
                            working = false
                        }
                        .font(HikeJournalTheme.label(13, relativeTo: .subheadline))
                    } else {
                        Button("Publish") {
                            working = true
                            publishTask = Task { @MainActor in
                                defer {
                                    working = false
                                    publishTask = nil
                                }
                                _ = await journal.publishObservation(
                                    id: item.id,
                                    options: PublishOptions(
                                        observationIds: [item.id],
                                        geoprivacy: geoprivacy
                                    )
                                )
                            }
                        }
                        .font(HikeJournalTheme.label(13, relativeTo: .subheadline))
                        .disabled(!connected || journal.isPublishBatchWorking)
            }
        }
    }
            Spacer()
        }
        .accessibilityElement(children: .combine)
        .onDisappear { publishTask?.cancel() }
    }
}

private struct FieldSection<Content: View>: View {
    let title: String
    @ViewBuilder let content: Content
    init(title: String, @ViewBuilder content: () -> Content) {
        self.title = title
        self.content = content()
    }
    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(title).font(HikeJournalTheme.display(27, relativeTo: .title2))
            Divider().overlay(HikeJournalTheme.line)
            content
        }
    }
}

private struct FieldMetric: View {
    let value: String
    let label: String
    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(value).font(HikeJournalTheme.display(25, relativeTo: .title3)).lineLimit(1).minimumScaleFactor(0.65)
            Text(label).font(HikeJournalTheme.body(12)).foregroundStyle(HikeJournalTheme.inkMuted)
        }
    }
}

private struct PlusFeatureLine: View {
    let title: String
    let detail: String
    var body: some View {
        VStack(alignment: .leading, spacing: 5) {
            Label(title, systemImage: "sparkles")
                .font(HikeJournalTheme.label(16, relativeTo: .headline))
                .foregroundStyle(HikeJournalTheme.moss)
            Text(detail).font(HikeJournalTheme.body(14)).foregroundStyle(HikeJournalTheme.inkMuted)
        }
    }
}

@MainActor
final class INaturalistWebSession: NSObject, ObservableObject, ASWebAuthenticationPresentationContextProviding {
    @Published private(set) var isAuthenticating = false
    @Published private(set) var errorMessage: String?
    private var session: ASWebAuthenticationSession?

    func start(url: URL, callbackScheme: String, completion: @escaping (URL?) -> Void) {
        guard !isAuthenticating else { return }
        errorMessage = nil
        isAuthenticating = true
        let session = ASWebAuthenticationSession(url: url, callbackURLScheme: callbackScheme) { [weak self] url, error in
            Task { @MainActor [weak self] in
                guard let self else { return }
                self.isAuthenticating = false
                self.session = nil
                if let webError = error as? ASWebAuthenticationSessionError,
                   webError.code == .canceledLogin {
                    completion(nil)
                    return
                }
                if let error {
                    self.errorMessage = (error as? LocalizedError)?.errorDescription
                        ?? "iNaturalist connection did not finish."
                    completion(nil)
                    return
                }
                completion(url)
            }
        }
        session.presentationContextProvider = self
        session.prefersEphemeralWebBrowserSession = false
        self.session = session
        if !session.start() {
            isAuthenticating = false
            self.session = nil
            errorMessage = "HikeJournal could not open the secure iNaturalist sign-in session."
        }
    }

    func presentationAnchor(for session: ASWebAuthenticationSession) -> ASPresentationAnchor {
        UIApplication.shared.connectedScenes
            .compactMap { $0 as? UIWindowScene }
            .flatMap(\.windows)
            .first(where: \.isKeyWindow)
            ?? ASPresentationAnchor()
    }

    func show(_ error: Error) {
        errorMessage = (error as? LocalizedError)?.errorDescription
            ?? "HikeJournal could not begin iNaturalist sign-in."
    }

    func clearError() { errorMessage = nil }
}

private func iconicSymbol(_ value: String) -> String {
    switch value.lowercased() {
    case let text where text.contains("bird"): "bird.fill"
    case let text where text.contains("mammal"): "hare.fill"
    case let text where text.contains("plant"): "leaf.fill"
    case let text where text.contains("insect"): "ant.fill"
    case let text where text.contains("fish"): "fish.fill"
    case let text where text.contains("fung"): "circle.hexagongrid.fill"
    default: "sparkle"
    }
}

private struct InatUpdatesWorkspace: View {
    @ObservedObject var journal: JournalStore
    let onConnect: () -> Void
    @State private var selectedIDs: Set<String> = []
    @State private var batchPreviewOpen = false

    private var selectedCandidates: [InatUpdateCandidate] {
        journal.inatUpdateJob?.results.filter {
            selectedIDs.contains($0.id) && $0.inat != nil && $0.state != "unavailable" && $0.state != "pending_accept"
        } ?? []
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 20) {
                Text("iNaturalist updates")
                    .font(HikeJournalTheme.display(32, relativeTo: .largeTitle))
                    .foregroundStyle(HikeJournalTheme.ink)
                Text("Compare community identifications with your linked journal posts. HikeJournal reads iNaturalist here and never edits the post.")
                    .font(HikeJournalTheme.body())
                    .foregroundStyle(HikeJournalTheme.inkMuted)

                Button {
                    Task { await journal.refreshInatUpdateCheck() }
                } label: {
                    Label(journal.isInatUpdateLoading ? "Checking…" : "Check for changes", systemImage: "arrow.triangle.2.circlepath")
                        .frame(maxWidth: .infinity)
                }
                .buttonStyle(TrailButtonStyle())
                .disabled(journal.isInatUpdateLoading)

                if journal.inatUpdatePendingDecisionCount > 0 {
                    Text("\(journal.inatUpdatePendingDecisionCount) decision\(journal.inatUpdatePendingDecisionCount == 1 ? "" : "s") saved on this iPhone for sync.")
                        .font(HikeJournalTheme.body())
                        .foregroundStyle(HikeJournalTheme.trailText)
                }
                if let message = journal.inatUpdateMessage {
                    Text(message)
                        .font(HikeJournalTheme.body())
                        .foregroundStyle(HikeJournalTheme.trailText)
                }

                if let job = journal.inatUpdateJob {
                    if job.results.filter({ $0.inat != nil }).count > 1 {
                        HStack(spacing: 14) {
                            Button("Select all") {
                                selectedIDs = Set(job.results.filter { $0.inat != nil }.map(\.id))
                            }
                            Button("Preview \(selectedCandidates.count) selected") {
                                batchPreviewOpen = true
                            }
                            .disabled(selectedCandidates.isEmpty || journal.isInatUpdateLoading)
                        }
                    }
                    HStack {
                        Text(updateProgress(job))
                            .font(HikeJournalTheme.body(14))
                            .foregroundStyle(HikeJournalTheme.inkMuted)
                        Spacer()
                        if ["running", "paused", "reconnect_required"].contains(job.status) {
                            Button(
                                journal.isInatUpdateLoading
                                    ? "Checking…"
                                    : (job.status == "reconnect_required" ? "Reconnect iNaturalist" : "Continue")
                            ) {
                                if job.status == "reconnect_required" { onConnect() }
                                else { Task { await journal.continueInatUpdateCheck() } }
                            }
                            .disabled(journal.isInatUpdateLoading)
                        }
                    }
                    if let error = job.error, !error.isEmpty {
                        Text(error).font(HikeJournalTheme.body(14)).foregroundStyle(HikeJournalTheme.error)
                    }
                    if job.results.isEmpty {
                        ContentUnavailableView(
                            job.status == "complete" ? "No ID changes found" : "No results yet",
                            systemImage: "leaf",
                            description: Text("Results remain available here when the check finishes.")
                        )
                    }
                    ForEach(job.results) { candidate in
                        InatUpdateCandidateRow(
                            candidate: candidate,
                            isSelected: selectedIDs.contains(candidate.id),
                            onSelection: { selected in
                                if selected { selectedIDs.insert(candidate.id) }
                                else { selectedIDs.remove(candidate.id) }
                            }
                        ) { decision in
                            Task { await journal.decideInatUpdate(candidate, decision: decision) }
                        }
                    }
                } else {
                    Text("Your linked posts and review decisions stay private to your account.")
                        .font(HikeJournalTheme.body(14))
                        .foregroundStyle(HikeJournalTheme.inkMuted)
                }
            }
            .padding(22)
        }
        .background(ParchmentBackground())
        .confirmationDialog(
            "Accept \(selectedCandidates.count) selected changes?",
            isPresented: $batchPreviewOpen,
            titleVisibility: .visible
        ) {
            Button("Accept in journal") {
                let preview = selectedCandidates
                selectedIDs.subtract(preview.map(\.id))
                Task { await journal.decideInatUpdates(preview, decision: "accept") }
            }
            Button("Cancel", role: .cancel) { }
        } message: {
            Text(selectedCandidates.map { "\($0.local.commonName ?? $0.local.scientificName ?? "Unknown") → \($0.inat?.commonName ?? "Unknown")" }.joined(separator: "\n"))
        }
    }

    private func updateProgress(_ job: InatUpdateJob) -> String {
        if let checkedAt = job.lastSuccessfulCheckAt, job.status == "complete" {
            return "Checked \(job.checkedCount) of \(job.totalCount) posts · \(String(checkedAt.prefix(10)))"
        }
        return "Checked \(job.checkedCount) of \(job.totalCount) linked posts"
    }
}

private struct InatUpdateCandidateRow: View {
    let candidate: InatUpdateCandidate
    let isSelected: Bool
    let onSelection: (Bool) -> Void
    let decide: (String) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            if candidate.inat != nil {
                Button { onSelection(!isSelected) } label: {
                    Label(isSelected ? "Selected for batch preview" : "Select for batch preview", systemImage: isSelected ? "checkmark.circle.fill" : "circle")
                        .font(HikeJournalTheme.body(14))
                }
            }
            if let photoURL = URL(string: candidate.photoURL ?? ""), !photoURL.absoluteString.isEmpty {
                AsyncImage(url: photoURL) { image in
                    image.resizable().scaledToFill()
                } placeholder: {
                    Rectangle().fill(HikeJournalTheme.line.opacity(0.35))
                }
                .frame(maxWidth: .infinity)
                .frame(height: 190)
                .clipped()
                .accessibilityLabel("Journal photo from \(candidate.outingTitle ?? "outing")")
            }
            if candidate.groupedLocalRecords.count > 1 {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(Array(candidate.groupedLocalRecords.enumerated()), id: \.offset) { entry in
                            let record = entry.element
                            if let raw = record.photoURL, let url = URL(string: raw), !raw.isEmpty {
                                AsyncImage(url: url) { image in
                                    image.resizable().scaledToFill()
                                } placeholder: {
                                    Rectangle().fill(HikeJournalTheme.line.opacity(0.35))
                                }
                                .frame(width: 82, height: 82)
                                .clipped()
                                .accessibilityLabel("Grouped journal photo")
                            }
                        }
                    }
                }
            }
            Text("\(candidate.outingTitle ?? "Everyday sightings") · \(candidate.outingDate ?? "")")
                .font(HikeJournalTheme.body(14))
                .foregroundStyle(HikeJournalTheme.inkMuted)
            Text("Journal: \(candidate.local.commonName ?? candidate.local.scientificName ?? "Unknown name") · \(candidate.local.rank ?? "rank unknown")")
                .font(HikeJournalTheme.body())
                .foregroundStyle(HikeJournalTheme.ink)

            if candidate.state == "unavailable" || candidate.inat == nil {
                Text("The linked post could not be fetched. Your saved identification is unchanged.")
                    .font(HikeJournalTheme.body(14))
                    .foregroundStyle(HikeJournalTheme.inkMuted)
            } else if let remote = candidate.inat {
                Text("iNaturalist post #\(candidate.inatObservationID) · taxon ID \(remote.taxonID)")
                    .font(HikeJournalTheme.body(14))
                    .foregroundStyle(HikeJournalTheme.inkMuted)
                Text("iNaturalist: \(remote.commonName) · \(remote.scientificName) (\(remote.rank))")
                    .font(HikeJournalTheme.body())
                    .foregroundStyle(HikeJournalTheme.trailText)
                Text("\((candidate.changeKind ?? "change").replacingOccurrences(of: "_", with: " ")) · \(remote.qualityGrade) · updated \(remote.observationUpdatedAt ?? "date unavailable")")
                    .font(HikeJournalTheme.body(14))
                    .foregroundStyle(HikeJournalTheme.inkMuted)
                if let community = remote.communityTaxonID, community != remote.taxonID {
                    Text("Community ID: \(community)").font(HikeJournalTheme.body(14)).foregroundStyle(HikeJournalTheme.inkMuted)
                }
                if let uri = URL(string: remote.uri), !remote.uri.isEmpty {
                    Link("View on iNaturalist", destination: uri).font(HikeJournalTheme.body(14))
                }
                if candidate.groupedLocalRecords.count > 1 {
                    Text("This post links to \(candidate.groupedLocalRecords.count) journal photos.")
                        .font(HikeJournalTheme.body(14))
                        .foregroundStyle(HikeJournalTheme.inkMuted)
                }
                if candidate.state == "pending_accept" {
                    Text("Saved for sync. The journal ID updates after the server verifies this comparison.")
                        .font(HikeJournalTheme.body(14)).foregroundStyle(HikeJournalTheme.trailText)
                } else {
                    HStack(spacing: 12) {
                        Button("Review later") { decide("review_later") }
                        Button("Keep mine") { decide("keep_mine") }
                        Button("Accept in journal") { decide("accept") }
                            .buttonStyle(TrailButtonStyle())
                    }
                }
            }
        }
        .padding(.vertical, 14)
        .overlay(alignment: .bottom) { Rectangle().fill(HikeJournalTheme.line).frame(height: 1) }
    }
}

private struct SecondLookWorkspace: View {
    @ObservedObject var journal: JournalStore
    @State private var followUpQuestion = "What detail would settle this identification?"

    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 18) {
                VStack(alignment: .leading, spacing: 8) {
                    Text("SECOND LOOK")
                        .font(HikeJournalTheme.label(12))
                        .tracking(1.4)
                        .foregroundStyle(HikeJournalTheme.fern)
                    Text("Revisit related photos")
                        .font(HikeJournalTheme.display(32, relativeTo: .title))
                        .foregroundStyle(HikeJournalTheme.ink)
                    Text("A changed identification can surface other confirmed photos that shared its former exact taxon. Every photo stays independent until you choose an action.")
                        .font(HikeJournalTheme.body(16))
                        .foregroundStyle(HikeJournalTheme.inkMuted)
                    if journal.secondLookPendingOperationCount > 0 {
                        Label("\(journal.secondLookPendingOperationCount) change\(journal.secondLookPendingOperationCount == 1 ? "" : "s") saved on this iPhone", systemImage: "icloud.and.arrow.up")
                            .font(HikeJournalTheme.body(14))
                            .foregroundStyle(HikeJournalTheme.trailText)
                    }
                }
                .padding(.horizontal, 20)
                .padding(.top, 20)

                if journal.isSecondLookLoading && journal.secondLookSnapshot.candidates.isEmpty && journal.secondLookSnapshot.questions.isEmpty {
                    ProgressView("Loading Second Look…").padding(.horizontal, 20)
                }

                if journal.secondLookSnapshot.candidates.isEmpty {
                    Text("No related photos are waiting. New opportunities appear after an identification changes.")
                        .font(HikeJournalTheme.body(15))
                        .foregroundStyle(HikeJournalTheme.inkMuted)
                        .padding(.horizontal, 20)
                } else {
                    Text("RELATED PHOTOS · \(journal.secondLookSnapshot.candidates.count)")
                        .font(HikeJournalTheme.label(12))
                        .tracking(1.1)
                        .foregroundStyle(HikeJournalTheme.trailText)
                        .padding(.horizontal, 20)
                    ForEach(journal.secondLookSnapshot.candidates) { candidate in
                        VStack(alignment: .leading, spacing: 11) {
                            Text("You changed \(candidate.formerName.isEmpty ? "an identification" : candidate.formerName). This photo shared the same exact taxon.")
                                .font(HikeJournalTheme.body(15))
                                .foregroundStyle(HikeJournalTheme.ink)
                            HStack(alignment: .top, spacing: 10) {
                                SecondLookPhotoThumb(photo: candidate.changed.photo, label: "Corrected reference photo")
                                SecondLookPhotoThumb(photo: candidate.related.photo, label: "Related journal photo")
                            }
                            Text("Current ID: \(candidate.related.commonName) · \(candidate.related.rank ?? "rank unknown")")
                                .font(HikeJournalTheme.body(14))
                                .foregroundStyle(HikeJournalTheme.inkMuted)
                            HStack(spacing: 8) {
                                Button("Keep") { Task { await journal.decideSecondLook(candidate, decision: "keep") } }
                                Button("Revisit") { Task { await journal.decideSecondLook(candidate, decision: "revisit", question: followUpQuestion) } }
                                Button("Leave unresolved") { Task { await journal.decideSecondLook(candidate, decision: "leave_unresolved", question: followUpQuestion) } }
                                Button("Dismiss", role: .destructive) { Task { await journal.decideSecondLook(candidate, decision: "dismiss") } }
                            }
                            if !journal.species.isEmpty {
                                Menu("Change ID") {
                                    ForEach(journal.species.prefix(30), id: \.key) { species in
                                        Button("\(species.commonName) · \(species.scientificName)") {
                                            Task { await journal.decideSecondLook(candidate, decision: "change_id", replacement: species) }
                                        }
                                    }
                                }
                                .font(HikeJournalTheme.body(14))
                            }
                            TextField("What should you check?", text: $followUpQuestion, axis: .vertical)
                                .font(HikeJournalTheme.body(14))
                                .textFieldStyle(.roundedBorder)
                                .lineLimit(2...4)
                        }
                        .padding(.horizontal, 20)
                        .padding(.vertical, 13)
                        .overlay(alignment: .bottom) { Rectangle().fill(HikeJournalTheme.line).frame(height: 1) }
                    }
                }

                if !journal.secondLookSnapshot.questions.isEmpty {
                    Text("OPEN QUESTIONS · \(journal.secondLookSnapshot.questions.count)")
                        .font(HikeJournalTheme.label(12))
                        .tracking(1.1)
                        .foregroundStyle(HikeJournalTheme.trailText)
                        .padding(.horizontal, 20)
                        .padding(.top, 12)
                    ForEach(journal.secondLookSnapshot.questions) { question in
                        VStack(alignment: .leading, spacing: 9) {
                            Text(question.question)
                                .font(HikeJournalTheme.display(22, relativeTo: .title3))
                                .foregroundStyle(HikeJournalTheme.ink)
                            if let photo = question.anchorPhoto {
                                SecondLookPhotoThumb(photo: photo, label: "Question reference photo")
                                    .frame(height: 150)
                            }
                            if !question.evidence.isEmpty {
                                Text(question.evidence).font(HikeJournalTheme.body(14)).foregroundStyle(HikeJournalTheme.inkMuted)
                            }
                            HStack {
                                if question.status == "snoozed" {
                                    Button("Reopen") { Task { await journal.updateResearchQuestion(id: question.id, action: "reopen") } }
                                } else {
                                    Button("Snooze 30 days") {
                                        let date = Calendar.current.date(byAdding: .day, value: 30, to: Date()) ?? Date()
                                        let formatted = ISO8601DateFormatter().string(from: date).prefix(10)
                                        Task { await journal.updateResearchQuestion(id: question.id, action: "snooze", snoozedUntil: String(formatted)) }
                                    }
                                }
                                if let latestPhoto = journal.details.values.flatMap(\.photos).first {
                                    Button("Link latest photo") {
                                        Task { await journal.updateResearchQuestion(id: question.id, action: "link_photo", photoID: latestPhoto.id) }
                                    }
                                }
                                Button("Resolve") { Task { await journal.updateResearchQuestion(id: question.id, action: "resolve") } }
                                Button("Dismiss", role: .destructive) { Task { await journal.updateResearchQuestion(id: question.id, action: "dismiss") } }
                            }
                        }
                        .padding(.horizontal, 20)
                        .padding(.vertical, 13)
                        .overlay(alignment: .bottom) { Rectangle().fill(HikeJournalTheme.line).frame(height: 1) }
                    }
                }
            }
            .padding(.bottom, 36)
        }
        .task { await journal.loadSecondLook() }
        .refreshable { await journal.loadSecondLook() }
    }
}

private struct SecondLookPhotoThumb: View {
    let photo: SecondLookPhoto?
    let label: String

    var body: some View {
        Group {
            if let photo, let url = URL(string: photo.url.isEmpty ? photo.thumbnailURL : photo.url) {
                AsyncImage(url: url) { image in
                    image.resizable().scaledToFill()
                } placeholder: {
                    Rectangle().fill(HikeJournalTheme.line.opacity(0.35))
                }
            } else {
                Rectangle().fill(HikeJournalTheme.line.opacity(0.35))
                    .overlay { Image(systemName: "leaf").foregroundStyle(HikeJournalTheme.fern) }
            }
        }
        .frame(maxWidth: .infinity)
        .frame(height: 150)
        .clipped()
        .accessibilityLabel(label)
    }
}

private struct BlindSpotsWorkspace: View {
    @ObservedObject var journal: JournalStore

    private let viewChoices: [(String, String)] = [
        ("whole_plant", "Whole plant"), ("leaf", "Leaf"), ("flower", "Flower"),
        ("fruit", "Fruit"), ("bark", "Bark"), ("habitat", "Habitat"), ("detail", "Detail")
    ]

    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 16) {
                VStack(alignment: .leading, spacing: 7) {
                    Text("FIELD GUIDE · YOUR RECORD")
                        .font(HikeJournalTheme.label(12)).tracking(1.3).foregroundStyle(HikeJournalTheme.fern)
                    Text("Evidence gaps")
                        .font(HikeJournalTheme.display(34, relativeTo: .largeTitle)).foregroundStyle(HikeJournalTheme.ink)
                    Text(journal.blindSpotsSnapshot.guidance)
                        .font(HikeJournalTheme.body(15)).foregroundStyle(HikeJournalTheme.inkMuted)
                    if journal.blindSpotsPendingOperationCount > 0 {
                        Label("\(journal.blindSpotsPendingOperationCount) changes saved on this iPhone", systemImage: "icloud.and.arrow.up")
                            .font(HikeJournalTheme.body(14)).foregroundStyle(HikeJournalTheme.trailText)
                    }
                }
                .padding(.horizontal, 20).padding(.top, 20)
                if journal.isBlindSpotsLoading && journal.blindSpotsSnapshot.suggestions.isEmpty {
                    ProgressView("Reviewing your own field notes…").padding(.horizontal, 20)
                }
                if journal.blindSpotsSnapshot.suggestions.isEmpty {
                    Text("No documentation gaps are suggested from the records available.")
                        .font(HikeJournalTheme.body(15)).foregroundStyle(HikeJournalTheme.inkMuted).padding(.horizontal, 20)
                }
                ForEach(journal.blindSpotsSnapshot.suggestions) { suggestion in
                    VStack(alignment: .leading, spacing: 10) {
                        Text(suggestion.title)
                            .font(HikeJournalTheme.display(22, relativeTo: .title3)).foregroundStyle(HikeJournalTheme.ink)
                        Text(suggestion.reason)
                            .font(HikeJournalTheme.body(14)).foregroundStyle(HikeJournalTheme.inkMuted)
                        Text("\(suggestion.photoCount) photos · \(suggestion.visitCount) recorded outings")
                            .font(HikeJournalTheme.label(12)).foregroundStyle(HikeJournalTheme.trailText)
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 8) {
                                ForEach(suggestion.photos.prefix(8)) { photo in
                                    VStack(alignment: .leading, spacing: 5) {
                                        AsyncImage(url: URL(string: photo.thumbnailURL.isEmpty ? photo.url : photo.thumbnailURL)) { image in
                                            image.resizable().scaledToFill()
                                        } placeholder: {
                                            Rectangle().fill(HikeJournalTheme.line.opacity(0.35))
                                        }
                                        .frame(width: 118, height: 100).clipped()
                                        Text(photo.checked ? "Checked" : "Not reviewed")
                                            .font(HikeJournalTheme.label(10)).foregroundStyle(HikeJournalTheme.inkMuted)
                                        Menu("Tag view") {
                                            ForEach(viewChoices, id: \.0) { tag, label in
                                                Button(label) {
                                                    let tags = Array(Set(photo.viewTags + [tag])).sorted()
                                                    Task { await journal.updatePhotoViewReview(photoID: photo.id, checked: true, viewTags: tags) }
                                                }
                                            }
                                        }
                                        .font(HikeJournalTheme.label(11))
                                    }
                                }
                            }
                        }
                        HStack(spacing: 10) {
                            if let photo = suggestion.photos.first {
                                Button("\(suggestion.nextAction)") {
                                    Task {
                                        await journal.createResearchQuestion(
                                            question: suggestion.nextAction,
                                            photoID: photo.id,
                                            evidence: suggestion.reason
                                        )
                                    }
                                }
                                .buttonStyle(TrailButtonStyle())
                            }
                            Button("Snooze") {
                                let date = Calendar.current.date(byAdding: .day, value: 30, to: Date()) ?? Date()
                                Task {
                                    await journal.updateBlindSpotAction(
                                        subjectKey: suggestion.subjectKey,
                                        action: "snoozed",
                                        snoozedUntil: String(ISO8601DateFormatter().string(from: date).prefix(10))
                                    )
                                }
                            }
                            Button("Not applicable") {
                                Task { await journal.updateBlindSpotAction(subjectKey: suggestion.subjectKey, action: "not_applicable") }
                            }
                            Button("Dismiss", role: .destructive) {
                                Task { await journal.updateBlindSpotAction(subjectKey: suggestion.subjectKey, action: "dismissed") }
                            }
                        }
                    }
                    .padding(.horizontal, 20).padding(.vertical, 14)
                    .overlay(alignment: .bottom) { Rectangle().fill(HikeJournalTheme.line).frame(height: 1) }
                }
            }
            .padding(.bottom, 36)
        }
        .task { await journal.loadBlindSpots() }
        .refreshable { await journal.loadBlindSpots() }
    }
}
