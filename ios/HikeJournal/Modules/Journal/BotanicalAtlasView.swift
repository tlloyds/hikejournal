import HikeJournalDomain
import SwiftUI

struct BotanicalAtlasView: View {
    @ObservedObject var journal: JournalStore
    let placeID: String
    let placeName: String

    @Environment(\.dismiss) private var dismiss
    @State private var snapshot: BotanicalAtlasSnapshot?
    @State private var year = Calendar.current.component(.year, from: Date())
    @State private var month: Int?
    @State private var offset = 0
    @State private var taxonID: Int64?
    @State private var phenophase: String?
    @State private var ecologyStatus: String?
    @State private var comparisonCellIDs: [String] = []
    @State private var isLoading = false
    @State private var fromCache = false
    @State private var errorMessage: String?
    @State private var previewPhoto: BotanicalAtlasPhoto?

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 22) {
                    VStack(alignment: .leading, spacing: 5) {
                        Text("PERSONAL BOTANICAL ATLAS")
                            .font(HikeJournalTheme.label(11)).tracking(1.2).foregroundStyle(HikeJournalTheme.trailText)
                        Text(placeName)
                            .font(HikeJournalTheme.display(32, relativeTo: .largeTitle)).foregroundStyle(HikeJournalTheme.ink)
                        Text("Confirmed photo records on a fixed 100 m grid. Cell centers are approximate, and sparse samples remain unknown.")
                            .font(HikeJournalTheme.body(15)).foregroundStyle(HikeJournalTheme.inkMuted)
                    }

                    filters

                    if fromCache {
                        Label("Saved atlas available offline", systemImage: "icloud.slash")
                            .font(HikeJournalTheme.body(13)).foregroundStyle(HikeJournalTheme.inkMuted)
                    }
                    if isLoading { ProgressView().tint(HikeJournalTheme.moss) }
                    if let errorMessage {
                        Text(errorMessage).font(HikeJournalTheme.body()).foregroundStyle(HikeJournalTheme.inkMuted)
                    }
                    if let snapshot {
                        atlasSummary(snapshot)
                        if !snapshot.cells.isEmpty {
                            atlasGrid(snapshot.cells)
                            Text("Select two sections on this page to compare recorded plants and visits.")
                                .font(HikeJournalTheme.body(12)).foregroundStyle(HikeJournalTheme.inkMuted)
                            ForEach(snapshot.cells) { cell in
                                cellDetails(cell)
                            }
                            let comparisonCells = snapshot.cells.filter { comparisonCellIDs.contains($0.cellId) }
                            if comparisonCells.count == 2 {
                                sectionComparison(comparisonCells[0], comparisonCells[1])
                            }
                            if snapshot.offset > 0 || snapshot.offset + snapshot.cells.count < snapshot.totalCellCount {
                                HStack {
                                    Button("Previous cells") { offset = max(0, snapshot.offset - snapshot.limit) }
                                        .disabled(snapshot.offset == 0)
                                    Spacer()
                                    Text("\(snapshot.offset + 1)–\(snapshot.offset + snapshot.cells.count) of \(snapshot.totalCellCount)")
                                        .font(HikeJournalTheme.label(11)).foregroundStyle(HikeJournalTheme.inkMuted)
                                    Spacer()
                                    Button("Next cells") { offset = snapshot.offset + snapshot.limit }
                                        .disabled(snapshot.offset + snapshot.cells.count >= snapshot.totalCellCount)
                                }
                                .font(HikeJournalTheme.body(13))
                            }
                        } else {
                            Text("No located confirmed plant photos match these filters. Your journal has no record in this view yet.")
                                .font(HikeJournalTheme.body()).foregroundStyle(HikeJournalTheme.inkMuted)
                        }
                        if !snapshot.unlocatedEvidence.isEmpty {
                            unlocatedSection(snapshot.unlocatedEvidence)
                        }
                        if !snapshot.placesWithoutCoordinates.isEmpty {
                            VStack(alignment: .leading, spacing: 8) {
                                Text("PLACE TAGS WITHOUT A MAP CELL").font(HikeJournalTheme.label(11)).tracking(1.1).foregroundStyle(HikeJournalTheme.trailText)
                                Text("Place tags add to place totals without locating a plant along a route.")
                                    .font(HikeJournalTheme.body(13)).foregroundStyle(HikeJournalTheme.inkMuted)
                                ForEach(snapshot.placesWithoutCoordinates) { place in
                                    HStack {
                                        Text(place.name).font(HikeJournalTheme.body(14)).foregroundStyle(HikeJournalTheme.ink)
                                        Spacer()
                                        Text("\(place.speciesCount) plants · \(place.visitCount) visits")
                                            .font(HikeJournalTheme.label(11)).foregroundStyle(HikeJournalTheme.inkMuted)
                                    }
                                }
                            }
                        }
                        Text(snapshot.guidance)
                            .font(HikeJournalTheme.body(13)).foregroundStyle(HikeJournalTheme.inkMuted)
                    }
                }
                .padding(.horizontal, 22)
                .padding(.top, 18)
                .padding(.bottom, 42)
            }
            .background(HikeJournalTheme.paper)
            .navigationTitle("Botanical atlas")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .topBarTrailing) { Button("Done") { dismiss() } } }
            .sheet(item: $previewPhoto) { photo in BotanicalAtlasPhotoPreview(photo: photo) }
            .onChange(of: year) { _, _ in offset = 0 }
            .onChange(of: month) { _, _ in offset = 0 }
            .onChange(of: taxonID) { _, _ in offset = 0 }
            .onChange(of: phenophase) { _, _ in offset = 0 }
            .onChange(of: ecologyStatus) { _, _ in offset = 0 }
            .onChange(of: offset) { _, _ in comparisonCellIDs = [] }
            .task(id: "\(placeID)|\(year)|\(month.map { String($0) } ?? "all")|\(taxonID.map { String($0) } ?? "all")|\(phenophase ?? "all")|\(ecologyStatus ?? "all")|\(offset)") {
                await load()
            }
        }
    }

    private var filters: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                Text("YEAR").font(HikeJournalTheme.label(11)).foregroundStyle(HikeJournalTheme.inkMuted)
                Spacer()
                Button { year = max(1800, year - 1) } label: { Image(systemName: "chevron.left") }
                    .accessibilityLabel("Previous year")
                Text(String(year)).font(HikeJournalTheme.label(15)).foregroundStyle(HikeJournalTheme.ink)
                Button { year = min(2200, year + 1) } label: { Image(systemName: "chevron.right") }
                    .accessibilityLabel("Next year")
            }
            Picker("Month", selection: $month) {
                Text("All months").tag(Int?.none)
                ForEach(1...12, id: \.self) { value in
                    Text(Calendar.current.monthSymbols[value - 1]).tag(Int?.some(value))
                }
            }
            .pickerStyle(.menu)
            Picker("Plant", selection: $taxonID) {
                Text("Every plant").tag(Int64?.none)
                ForEach(availableSpecies) { species in
                    Text(species.commonName).tag(species.taxonId)
                }
            }
            .pickerStyle(.menu)
            Picker("Stage", selection: $phenophase) {
                Text("Any stage").tag(String?.none)
                ForEach(["budding", "flowering", "fruiting"], id: \.self) { stage in
                    Text(stage.capitalized).tag(String?.some(stage))
                }
            }
            .pickerStyle(.menu)
            Picker("Native status", selection: $ecologyStatus) {
                Text("Any status").tag(String?.none)
                Text("Native").tag(String?.some("native"))
                Text("Non-native").tag(String?.some("non_native"))
                Text("Invasive").tag(String?.some("invasive"))
                Text("Unknown").tag(String?.some("unknown"))
            }
            .pickerStyle(.menu)
            if let region = snapshot?.cells.flatMap(\.species).first(where: { !$0.ecologyRegionCode.isEmpty })?.ecologyRegionCode {
                Text("Regional source status: \(region). Unknown records stay unclassified.")
                    .font(HikeJournalTheme.body(12)).foregroundStyle(HikeJournalTheme.inkMuted)
            }
        }
        .font(HikeJournalTheme.body(14))
        .tint(HikeJournalTheme.moss)
    }

    private var availableSpecies: [BotanicalAtlasSpecies] {
        let pairs: [(String, BotanicalAtlasSpecies)] = (snapshot?.cells.flatMap(\.species) ?? []).compactMap { species in
            guard species.taxonId != nil else { return nil }
            return (species.speciesKey, species)
        }
        return Dictionary(pairs, uniquingKeysWith: { first, _ in first })
            .values.sorted { $0.commonName.localizedCaseInsensitiveCompare($1.commonName) == .orderedAscending }
    }

    private func atlasSummary(_ value: BotanicalAtlasSnapshot) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text("\(value.totalCellCount) grid cells · \(value.assignedPhotoObservations) located records")
                .font(HikeJournalTheme.display(22, relativeTo: .title2)).foregroundStyle(HikeJournalTheme.ink)
            Text("\(value.uncertainPhotoObservations) uncertain assignments · \(value.unlocatedPhotoObservations) unlocated")
                .font(HikeJournalTheme.body(13)).foregroundStyle(HikeJournalTheme.inkMuted)
            if !value.routeCoverageComplete {
                Text("Route lines are incomplete for this large journal; observation summaries remain available.")
                    .font(HikeJournalTheme.body(13)).foregroundStyle(HikeJournalTheme.inkMuted)
            }
        }
    }

    private func atlasGrid(_ cells: [BotanicalAtlasCell]) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("YOUR RECORDED GROUND").font(HikeJournalTheme.label(11)).tracking(1.1).foregroundStyle(HikeJournalTheme.trailText)
            Canvas { context, size in
                let minX = cells.map(\.gridX).min() ?? 0
                let maxX = cells.map(\.gridX).max() ?? 0
                let minY = cells.map(\.gridY).min() ?? 0
                let maxY = cells.map(\.gridY).max() ?? 0
                let columns = max(1, maxX - minX + 1)
                let rows = max(1, maxY - minY + 1)
                let side = min(size.width / CGFloat(columns), size.height / CGFloat(rows))
                for cell in cells {
                    let rect = CGRect(
                        x: CGFloat(cell.gridX - minX) * side,
                        y: CGFloat(maxY - cell.gridY) * side,
                        width: max(3, side - 2),
                        height: max(3, side - 2)
                    )
                    context.fill(Path(roundedRect: rect, cornerRadius: 3), with: .color(cell.uncertainCount > 0 ? HikeJournalTheme.trail.opacity(0.7) : HikeJournalTheme.moss.opacity(0.78)))
                }
            }
            .frame(height: 170)
            .accessibilityLabel("Grid map of \(cells.count) approximate 100 meter cells. The list below provides the same records.")
            Text("Each square is an approximate 100 m cell. Select a cell below to inspect its visits and photos.")
                .font(HikeJournalTheme.body(12)).foregroundStyle(HikeJournalTheme.inkMuted)
        }
    }

    private func cellDetails(_ cell: BotanicalAtlasCell) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .firstTextBaseline) {
                Text("\(cell.speciesCount) plants")
                    .font(HikeJournalTheme.display(21, relativeTo: .title3)).foregroundStyle(HikeJournalTheme.ink)
                Spacer()
                Text("\(cell.visitCount) visits")
                    .font(HikeJournalTheme.label(12)).foregroundStyle(HikeJournalTheme.inkMuted)
            }
            Text("Approx. \(cell.centerLatitude, specifier: "%.3f"), \(cell.centerLongitude, specifier: "%.3f") · \(cell.routeMeters / 1609.344, specifier: "%.2f") route mi")
                .font(HikeJournalTheme.label(11)).foregroundStyle(HikeJournalTheme.inkMuted)
            Button(comparisonCellIDs.contains(cell.cellId) ? "Remove from section comparison" : "Compare this section") {
                if comparisonCellIDs.contains(cell.cellId) {
                    comparisonCellIDs.removeAll { $0 == cell.cellId }
                } else if comparisonCellIDs.count < 2 {
                    comparisonCellIDs.append(cell.cellId)
                } else {
                    comparisonCellIDs = [comparisonCellIDs.last!, cell.cellId]
                }
            }
            .font(HikeJournalTheme.body(13))
            ForEach(cell.species) { species in
                VStack(alignment: .leading, spacing: 3) {
                    Text(species.commonName).font(HikeJournalTheme.body(15)).foregroundStyle(HikeJournalTheme.ink)
                    Text("\(species.scientificName) · \(species.visitCount) visits · \(species.firstDate ?? "date unknown") to \(species.latestDate ?? "date unknown")")
                        .font(HikeJournalTheme.body(12)).foregroundStyle(HikeJournalTheme.inkMuted)
                    Text("\(ecologyLabel(species.ecologyLabel))\(species.ecologyRegionCode.isEmpty ? "" : " · \(species.ecologyRegionCode)")\(species.ecologyPlaceName.isEmpty ? "" : " · \(species.ecologyPlaceName)")")
                        .font(HikeJournalTheme.body(12)).foregroundStyle(HikeJournalTheme.inkMuted)
                    if let sourceURL = URL(string: species.ecologySourceURL), sourceURL.scheme?.lowercased() == "https" {
                        Link("Source: \(species.ecologySource.isEmpty ? "regional ecology reference" : species.ecologySource)", destination: sourceURL)
                            .font(HikeJournalTheme.body(12)).foregroundStyle(HikeJournalTheme.trailText)
                    }
                    if !species.phenophases.isEmpty {
                        Text(species.phenophases.map(\.capitalized).joined(separator: " · "))
                            .font(HikeJournalTheme.label(11)).foregroundStyle(HikeJournalTheme.trailText)
                    }
                    evidenceStrip(species.photos, label: "Supporting photos")
                    if !species.uncertainPhotos.isEmpty {
                        evidenceStrip(species.uncertainPhotos, label: "Uncertain location matches")
                    }
                }
                .padding(.vertical, 8)
                Rectangle().fill(HikeJournalTheme.line).frame(height: 1)
            }
            ForEach(Array(cell.cooccurrences.enumerated()), id: \.offset) { element in
                let pair = element.element
                let namesByKey = Dictionary(uniqueKeysWithValues: cell.species.map { ($0.speciesKey, $0.commonName) })
                let names = pair.speciesKeys.compactMap { namesByKey[$0] }.joined(separator: " and ")
                Text("\(names.isEmpty ? "Plants" : names) were documented together on \(pair.jointVisitCount) recorded visits")
                    .font(HikeJournalTheme.body(13)).foregroundStyle(HikeJournalTheme.inkMuted)
            }
            if cell.everydayCount > 0 {
                Text("\(cell.everydayCount) Everyday record\(cell.everydayCount == 1 ? "" : "s") without a route visit")
                    .font(HikeJournalTheme.body(12)).foregroundStyle(HikeJournalTheme.inkMuted)
            }
        }
        .padding(.vertical, 8)
    }

    private func sectionComparison(_ first: BotanicalAtlasCell, _ second: BotanicalAtlasCell) -> some View {
        let secondKeys = Set(second.species.map(\.speciesKey))
        let shared = first.species.filter { secondKeys.contains($0.speciesKey) }.map(\.commonName)
        return VStack(alignment: .leading, spacing: 5) {
            Text("SECTION COMPARISON").font(HikeJournalTheme.label(11)).tracking(1.1).foregroundStyle(HikeJournalTheme.trailText)
            Text("Section 1 · approx. \(first.centerLatitude, specifier: "%.3f"), \(first.centerLongitude, specifier: "%.3f") · \(first.speciesCount) plants · \(first.visitCount) visits")
                .font(HikeJournalTheme.body(13)).foregroundStyle(HikeJournalTheme.ink)
            Text("Section 2 · approx. \(second.centerLatitude, specifier: "%.3f"), \(second.centerLongitude, specifier: "%.3f") · \(second.speciesCount) plants · \(second.visitCount) visits")
                .font(HikeJournalTheme.body(13)).foregroundStyle(HikeJournalTheme.ink)
            Text("Shared confirmed plants: \(shared.isEmpty ? "none in the recorded sample" : shared.joined(separator: ", "))")
                .font(HikeJournalTheme.body(13)).foregroundStyle(HikeJournalTheme.inkMuted)
        }
        .padding(.vertical, 10)
    }

    private func ecologyLabel(_ value: String) -> String {
        switch value {
        case "native": "Native"
        case "non_native": "Non-native"
        case "invasive": "Invasive"
        default: "Status unknown"
        }
    }

    private func evidenceStrip(_ photos: [BotanicalAtlasPhoto], label: String) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            if !photos.isEmpty {
                Text(label).font(HikeJournalTheme.label(10)).foregroundStyle(HikeJournalTheme.inkMuted)
                ScrollView(.horizontal) {
                    HStack(spacing: 8) {
                        ForEach(photos) { photo in
                            Button { previewPhoto = photo } label: {
                                JournalRemoteImage(urlString: photo.url, fallback: "photo")
                                    .frame(width: 66, height: 58)
                                    .clipShape(RoundedRectangle(cornerRadius: 4))
                                    .accessibilityLabel(photo.caption.isEmpty ? "Open plant evidence photo" : "Open \(photo.caption)")
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
                .scrollIndicators(.hidden)
            }
        }
    }

    private func unlocatedSection(_ evidence: [BotanicalAtlasUnlocatedEvidence]) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("EVIDENCE WITHOUT A CELL").font(HikeJournalTheme.label(11)).tracking(1.1).foregroundStyle(HikeJournalTheme.trailText)
            Text("Place tags contribute to place totals, but they do not locate a plant along a route.")
                .font(HikeJournalTheme.body(13)).foregroundStyle(HikeJournalTheme.inkMuted)
            ForEach(evidence) { item in
                HStack(spacing: 10) {
                    if let photo = item.photo {
                        Button { previewPhoto = photo } label: {
                            JournalRemoteImage(urlString: photo.url, fallback: "photo")
                                .frame(width: 54, height: 54).clipShape(RoundedRectangle(cornerRadius: 4))
                                .accessibilityLabel("Open unlocated evidence photo")
                        }
                        .buttonStyle(.plain)
                    }
                    VStack(alignment: .leading, spacing: 3) {
                        Text(item.commonName).font(HikeJournalTheme.body(14)).foregroundStyle(HikeJournalTheme.ink)
                        Text([item.placeName, item.date].compactMap { $0 }.filter { !$0.isEmpty }.joined(separator: " · "))
                            .font(HikeJournalTheme.label(11)).foregroundStyle(HikeJournalTheme.inkMuted)
                    }
                }
            }
        }
    }

    private func load() async {
        isLoading = true
        defer { isLoading = false }
        do {
            let result = try await journal.botanicalAtlas(
                placeID: placeID,
                year: year,
                month: month,
                taxonID: taxonID,
                phenophase: phenophase,
                ecologyStatus: ecologyStatus,
                offset: offset
            )
            snapshot = result.value
            fromCache = result.fromCache
            errorMessage = nil
        } catch is CancellationError {
            return
        } catch {
            errorMessage = (error as? LocalizedError)?.errorDescription ?? "The botanical atlas is unavailable."
        }
    }
}

private struct BotanicalAtlasPhotoPreview: View {
    let photo: BotanicalAtlasPhoto
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            VStack(spacing: 12) {
                JournalRemoteImage(urlString: photo.url, fallback: "photo")
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .accessibilityLabel(photo.caption.isEmpty ? "Plant evidence photo" : photo.caption)
                Text(photo.caption.isEmpty ? "Journal photo" : photo.caption)
                    .font(HikeJournalTheme.body()).foregroundStyle(HikeJournalTheme.ink)
                Text(photo.takenAt ?? "Date not recorded")
                    .font(HikeJournalTheme.label(12)).foregroundStyle(HikeJournalTheme.inkMuted)
            }
            .padding(18)
            .background(HikeJournalTheme.paper)
            .navigationTitle("Photo evidence")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .topBarTrailing) { Button("Done") { dismiss() } } }
        }
    }
}

struct PersonalCoverageView: View {
    @ObservedObject var journal: JournalStore
    let hikeID: String
    let placeName: String

    @Environment(\.dismiss) private var dismiss
    @State private var coverage: PersonalCoverage?
    @State private var isLoading = false
    @State private var fromCache = false
    @State private var errorMessage: String?

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 20) {
                    VStack(alignment: .leading, spacing: 5) {
                        Text("PERSONAL ROUTE COVERAGE").font(HikeJournalTheme.label(11)).tracking(1.2).foregroundStyle(HikeJournalTheme.trailText)
                        Text(placeName).font(HikeJournalTheme.display(32, relativeTo: .largeTitle)).foregroundStyle(HikeJournalTheme.ink)
                        Text("This compares your recorded routes with earlier walks in your journal.")
                            .font(HikeJournalTheme.body(15)).foregroundStyle(HikeJournalTheme.inkMuted)
                    }
                    if fromCache { Label("Saved coverage available offline", systemImage: "icloud.slash").font(HikeJournalTheme.body(13)).foregroundStyle(HikeJournalTheme.inkMuted) }
                    if isLoading { ProgressView().tint(HikeJournalTheme.moss) }
                    if let errorMessage { Text(errorMessage).font(HikeJournalTheme.body()).foregroundStyle(HikeJournalTheme.inkMuted) }
                    if let coverage {
                        HStack(alignment: .firstTextBaseline) {
                            metric(String(format: "%.2f mi", coverage.newGroundMiles), "New in this outing")
                            Spacer()
                            metric(String(format: "%.2f mi", coverage.currentTraveledMiles), "Travelled")
                        }
                        HStack(alignment: .firstTextBaseline) {
                            metric(String(format: "%.2f mi", coverage.uniqueRecordedMilesNearby), "Unique nearby")
                            Spacer()
                            metric(String(format: "%.2f mi", coverage.traveledMilesNearby), "All recorded walks")
                        }
                        Text("PERSONAL RECORDS ONLY").font(HikeJournalTheme.label(11)).tracking(1.1).foregroundStyle(HikeJournalTheme.trailText)
                        Text(coverage.mappedTrailGapAvailable ? "Mapped trail coverage is available." : "A verified trail network is not available here, so this view does not estimate unrecorded trail miles.")
                            .font(HikeJournalTheme.body(14)).foregroundStyle(HikeJournalTheme.inkMuted)
                        coverageSketch(coverage.segments)
                        ForEach(coverage.segments) { segment in
                            HStack {
                                Text(segment.state.replacingOccurrences(of: "_", with: " ").capitalized)
                                    .font(HikeJournalTheme.body(14)).foregroundStyle(HikeJournalTheme.ink)
                                Spacer()
                                Text("\(segment.distanceMeters / 1609.344, specifier: "%.2f") mi")
                                    .font(HikeJournalTheme.label(12)).foregroundStyle(HikeJournalTheme.inkMuted)
                            }
                        }
                        Text(coverage.guidance).font(HikeJournalTheme.body(13)).foregroundStyle(HikeJournalTheme.inkMuted)
                    }
                }
                .padding(22)
            }
            .background(HikeJournalTheme.paper)
            .navigationTitle("My coverage")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .topBarTrailing) { Button("Done") { dismiss() } } }
            .task(id: hikeID) { await load() }
        }
    }

    private func metric(_ value: String, _ label: String) -> some View {
        VStack(alignment: .leading, spacing: 3) {
            Text(value).font(HikeJournalTheme.display(25, relativeTo: .title2)).foregroundStyle(HikeJournalTheme.ink)
            Text(label.uppercased()).font(HikeJournalTheme.label(10)).foregroundStyle(HikeJournalTheme.inkMuted)
        }
    }

    private func coverageSketch(_ segments: [PersonalCoverageSegment]) -> some View {
        let points = segments.flatMap(\.coordinates)
        return Canvas { context, size in
            guard !points.isEmpty else { return }
            let minLat = points.map(\.latitude).min() ?? 0
            let maxLat = points.map(\.latitude).max() ?? 1
            let minLng = points.map(\.longitude).min() ?? 0
            let maxLng = points.map(\.longitude).max() ?? 1
            for segment in segments {
                var path = Path()
                for (index, point) in segment.coordinates.enumerated() {
                    let x = (point.longitude - minLng) / max(0.00001, maxLng - minLng) * size.width
                    let y = size.height - (point.latitude - minLat) / max(0.00001, maxLat - minLat) * size.height
                    let position = CGPoint(x: x, y: y)
                    if index == 0 { path.move(to: position) } else { path.addLine(to: position) }
                }
                let color: Color = switch segment.state {
                case "recorded_before": Color(red: 0.09, green: 0.42, blue: 0.33)
                case "uncertain": Color(red: 0.55, green: 0.45, blue: 0.33)
                default: Color(red: 0.71, green: 0.42, blue: 0.15)
                }
                context.stroke(path, with: .color(color), style: StrokeStyle(lineWidth: 3, lineCap: .round, lineJoin: .round, dash: segment.state == "uncertain" ? [6, 4] : []))
            }
        }
        .frame(height: 180)
        .accessibilityLabel("Route sections colored as new ground, recorded before, or uncertain. A list below gives the distance for each section.")
    }

    private func load() async {
        isLoading = true
        defer { isLoading = false }
        do {
            let result = try await journal.personalCoverage(hikeID: hikeID)
            coverage = result.value
            fromCache = result.fromCache
            errorMessage = nil
        } catch is CancellationError {
            return
        } catch {
            errorMessage = (error as? LocalizedError)?.errorDescription ?? "Personal coverage is unavailable."
        }
    }
}
