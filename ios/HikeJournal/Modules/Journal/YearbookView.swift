import Foundation
import SwiftUI
import UIKit

private enum YearbookBeat: String, Identifiable {
    case cover, numbers, place, fieldGuide, rhythm, nextTime
    var id: String { rawValue }
}

struct YearbookView: View {
    @Environment(\.dismiss) private var dismiss
    @ObservedObject var journal: JournalStore
    @State private var periodType = "month"
    @State private var periodStart = Self.lastMonthStart()
    @State private var showingPeriodPicker = false
    @State private var showingEditor = false
    @State private var showingShare = false
    @State private var showingDetails = false
    @State private var pageIndex = 0
    @State private var shareItems: [Any] = []
    @State private var shareFileURL: URL?

    private var snapshot: YearbookSnapshot? {
        guard let value = journal.yearbookSnapshot,
              value.period.type == periodType,
              value.period.start == periodStart else { return nil }
        return value
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 10) {
                if let snapshot {
                    let beats = storyBeats(for: snapshot)
                    HStack(spacing: 5) {
                        ForEach(beats.indices, id: \.self) { index in
                            Capsule()
                                .fill(index <= pageIndex ? HikeJournalTheme.moss : HikeJournalTheme.line)
                                .frame(height: 3)
                        }
                    }
                    .padding(.horizontal, 20)
                    .padding(.top, 8)
                    .accessibilityHidden(true)
                    .animation(.easeInOut(duration: 0.2), value: pageIndex)

                    TabView(selection: $pageIndex) {
                        ForEach(beats.indices, id: \.self) { index in
                            YearbookStoryPage(beat: beats[index], snapshot: snapshot, monthName: monthName, formatMiles: format)
                                .tag(index)
                                .padding(.horizontal, 18)
                                .padding(.bottom, 4)
                        }
                    }
                    .tabViewStyle(.page(indexDisplayMode: .never))
                    .onChange(of: "\(periodType):\(periodStart)") { _, _ in pageIndex = 0 }

                    HStack(spacing: 10) {
                        Button { showingDetails = true } label: {
                            Label("Field log", systemImage: "list.bullet").font(HikeJournalTheme.label(14))
                        }
                        .buttonStyle(TrailButtonStyle())
                        Button { showingEditor = true } label: {
                            Image(systemName: "slider.horizontal.3")
                                .font(.system(size: 17, weight: .semibold))
                                .frame(width: 52, height: 52)
                                .foregroundStyle(HikeJournalTheme.moss)
                                .background(HikeJournalTheme.lichen, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                        }
                        .accessibilityLabel("Edit yearbook")
                        Menu {
                            Button("Share summary", systemImage: "square.and.arrow.up") { shareSummary(snapshot) }
                            Button("Create printable PDF", systemImage: "doc.richtext") { sharePDF(snapshot) }
                        } label: {
                            Image(systemName: "square.and.arrow.up")
                                .font(.system(size: 17, weight: .semibold))
                                .frame(width: 52, height: 52)
                                .foregroundStyle(HikeJournalTheme.paper)
                                .background(HikeJournalTheme.moss, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                        }
                        .accessibilityLabel("Share yearbook")
                    }
                    .padding(.horizontal, 18)
                    .padding(.bottom, 8)
                } else if journal.isYearbookLoading {
                    ProgressView("Gathering your field year…")
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                } else {
                    ContentUnavailableView(
                        "Yearbook unavailable",
                        systemImage: "calendar.badge.exclamationmark",
                        description: Text("This edition is not saved on this device yet. Reconnect to open it.")
                    )
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                }
            }
            .background(ParchmentBackground())
            .navigationTitle("Yearbook")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Done") { dismiss() } }
                ToolbarItem(placement: .principal) {
                    HStack(spacing: 12) {
                        Button { shift(-1) } label: { Image(systemName: "chevron.left") }
                            .accessibilityLabel("Previous period")
                        Button { showingPeriodPicker = true } label: {
                            Label(snapshot?.period.label ?? periodStart, systemImage: "calendar")
                                .labelStyle(.titleAndIcon)
                        }
                        .accessibilityLabel("Choose month or year")
                        Button { shift(1) } label: { Image(systemName: "chevron.right") }
                            .accessibilityLabel("Next period")
                    }
                    .font(.system(size: 14, weight: .medium, design: .rounded))
                    .foregroundStyle(HikeJournalTheme.moss)
                }
            }
            .task(id: "\(periodType):\(periodStart)") {
                await journal.loadYearbook(periodType: periodType, periodStart: periodStart)
            }
            .onChange(of: periodType) { _, type in
                let year = String(periodStart.prefix(4))
                if type == "year" { periodStart = year + "-01-01" }
                else if periodStart.count >= 7 { periodStart = String(periodStart.prefix(7)) + "-01" }
            }
            .sheet(isPresented: $showingPeriodPicker) { periodPicker }
            .sheet(isPresented: $showingEditor) {
                if let snapshot {
                    YearbookEditorSheet(snapshot: snapshot) { coverPhotoID, hiddenPhotoIDs, note in
                        Task { await journal.saveYearbookEdits(snapshot: snapshot, coverPhotoID: coverPhotoID, hiddenPhotoIDs: hiddenPhotoIDs, note: note) }
                    }
                }
            }
            .sheet(isPresented: $showingShare, onDismiss: cleanupShareFile) {
                HikeJournalActivityShareView(items: shareItems)
                    .presentationDetents([.medium, .large])
            }
            .sheet(isPresented: $showingDetails) {
                if let snapshot {
                    YearbookDetailsSheet(
                        snapshot: snapshot,
                        monthName: monthName,
                        formatMiles: format,
                        onSelectCover: { photoID in
                            Task { await journal.saveYearbookEdits(snapshot: snapshot, coverPhotoID: photoID, hiddenPhotoIDs: snapshot.hiddenPhotoIDs, note: snapshot.cover.note) }
                        },
                        onTogglePhoto: { photoID in
                            var hidden = snapshot.hiddenPhotoIDs
                            if hidden.contains(photoID) { hidden.removeAll { $0 == photoID } } else { hidden.append(photoID) }
                            let coverID = hidden.contains(snapshot.cover.photoID ?? "")
                                ? snapshot.photos.first(where: { !hidden.contains($0.photoID) })?.photoID
                                : snapshot.cover.photoID
                            Task { await journal.saveYearbookEdits(snapshot: snapshot, coverPhotoID: coverID, hiddenPhotoIDs: hidden, note: snapshot.cover.note) }
                        }
                    )
                }
            }
        }
    }

    private func storyBeats(for value: YearbookSnapshot) -> [YearbookBeat] {
        var beats: [YearbookBeat] = [.cover, .numbers]
        if !value.summary.places.isEmpty { beats.append(.place) }
        if !value.firstRecords.isEmpty || !value.firstAtPlace.isEmpty || !value.firstThisYear.isEmpty || !value.rediscoveries.isEmpty || !value.season.species.isEmpty {
            beats.append(.fieldGuide)
        }
        if value.period.type == "year", value.monthlySequence.count > 1 { beats.append(.rhythm) }
        if !value.openQuestions.isEmpty || !value.milestones.isEmpty { beats.append(.nextTime) }
        return beats
    }

    private var periodPicker: some View {
        NavigationStack {
            List {
                Picker("Edition", selection: $periodType) {
                    Text("Month").tag("month")
                    Text("Year").tag("year")
                }
                .pickerStyle(.segmented)
                if periodType == "month" {
                    let year = Int(periodStart.prefix(4)) ?? Calendar.current.component(.year, from: .now)
                    ForEach(1...12, id: \.self) { month in
                        Button(monthName(month) + " \(year)") {
                            periodStart = String(format: "%04d-%02d-01", year, month)
                            showingPeriodPicker = false
                        }
                        .foregroundStyle(HikeJournalTheme.ink)
                    }
                } else {
                    ForEach((1800...Calendar.current.component(.year, from: .now)).reversed(), id: \.self) { year in
                        Button(String(year)) {
                            periodStart = String(format: "%04d-01-01", year)
                            showingPeriodPicker = false
                        }
                        .foregroundStyle(HikeJournalTheme.ink)
                    }
                }
            }
            .scrollContentBackground(.hidden)
            .background(ParchmentBackground())
            .navigationTitle("Choose an edition")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { showingPeriodPicker = false } } }
        }
        .presentationDetents([.medium, .large])
    }

    private func shift(_ amount: Int) {
        guard let date = ISO8601DateFormatter.yearbookDate.date(from: periodStart) else { return }
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: snapshot?.period.timeZone ?? "") ?? .current
        let component: Calendar.Component = periodType == "month" ? .month : .year
        guard let shifted = calendar.date(byAdding: component, value: amount, to: date) else { return }
        periodStart = ISO8601DateFormatter.yearbookDate.string(from: shifted)
    }

    private func shareSummary(_ value: YearbookSnapshot) {
        let first = value.firstRecords.first.map { " First record: \($0.displayTitle)." } ?? ""
        shareItems = ["\(value.period.label) in the field — \(value.summary.outingCount) outings, \(format(value.summary.miles)) miles, \(value.summary.speciesCount) species photographed.\(first)"]
        showingShare = true
    }

    private func sharePDF(_ value: YearbookSnapshot) {
        guard let url = YearbookPDF.write(value) else { return }
        shareFileURL = url
        shareItems = [url]
        showingShare = true
    }

    private func cleanupShareFile() {
        if let shareFileURL { try? FileManager.default.removeItem(at: shareFileURL) }
        shareFileURL = nil
        shareItems = []
    }

    private func format(_ value: Double) -> String { String(format: "%.1f", value) }
    private func monthName(_ value: Int) -> String {
        Calendar.current.monthSymbols[max(0, min(11, value - 1))]
    }

    private static func lastMonthStart() -> String {
        let calendar = Calendar.current
        let current = calendar.date(from: calendar.dateComponents([.year, .month], from: .now)) ?? .now
        let last = calendar.date(byAdding: .month, value: -1, to: current) ?? current
        return ISO8601DateFormatter.yearbookDate.string(from: last)
    }
}

private struct YearbookStoryPage: View {
    let beat: YearbookBeat
    let snapshot: YearbookSnapshot
    let monthName: (Int) -> String
    let formatMiles: (Double) -> String

    var body: some View {
        Group {
            switch beat {
            case .cover: cover
            case .numbers: numbers
            case .place: place
            case .fieldGuide: fieldGuide
            case .rhythm: rhythm
            case .nextTime: nextTime
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .clipShape(RoundedRectangle(cornerRadius: 24, style: .continuous))
    }

    private var cover: some View {
        let photo = snapshot.photos.first { $0.photoID == snapshot.cover.photoID } ?? snapshot.photos.first
        return ZStack(alignment: .bottomLeading) {
            Color(red: 0.12, green: 0.23, blue: 0.16)
            if let photo {
                JournalRemoteImage(urlString: photo.url, fallback: "leaf.fill")
                    .accessibilityLabel(photo.caption.isEmpty ? "Yearbook cover photograph" : photo.caption)
            }
            LinearGradient(colors: [.clear, .black.opacity(0.78)], startPoint: .center, endPoint: .bottom)
            VStack(alignment: .leading, spacing: 12) {
                Spacer()
                Text("HIKEJOURNAL  ·  FIELD YEARBOOK")
                    .font(HikeJournalTheme.label(12)).tracking(1.3)
                    .foregroundStyle(.white.opacity(0.83))
                Text(snapshot.period.type == "month" ? "\(monthName(Int(snapshot.period.start.dropFirst(5).prefix(2)) ?? 1)) in the field" : "\(String(snapshot.period.start.prefix(4))) in the field")
                    .font(HikeJournalTheme.display(43, relativeTo: .largeTitle))
                    .foregroundStyle(.white)
                    .fixedSize(horizontal: false, vertical: true)
                if !snapshot.cover.note.isEmpty {
                    Text(snapshot.cover.note)
                        .font(HikeJournalTheme.body(16)).foregroundStyle(.white.opacity(0.9))
                        .lineLimit(3)
                }
                if !snapshot.period.isComplete {
                    Text(snapshot.period.type == "month" ? "MONTH SO FAR" : "YEAR SO FAR")
                        .font(HikeJournalTheme.label(11)).tracking(1)
                        .foregroundStyle(.white.opacity(0.78)).padding(.top, 4)
                }
            }
            .padding(24)
        }
    }

    private var numbers: some View {
        VStack(alignment: .leading, spacing: 0) {
            Text("YOUR TRAIL, BY THE NUMBERS")
                .font(HikeJournalTheme.label(12)).tracking(1.2).foregroundStyle(HikeJournalTheme.trailText)
            Spacer(minLength: 12)
            Text(formatMiles(snapshot.summary.miles))
                .font(HikeJournalTheme.display(92, relativeTo: .largeTitle))
                .foregroundStyle(HikeJournalTheme.ink)
                .minimumScaleFactor(0.6).lineLimit(1)
            Text("MILES WANDERED")
                .font(HikeJournalTheme.label(13)).tracking(1.2).foregroundStyle(HikeJournalTheme.moss)
            Rectangle().fill(HikeJournalTheme.line).frame(height: 1).padding(.vertical, 20)
            HStack(alignment: .top, spacing: 0) {
                number("\(snapshot.summary.outingCount)", label: "OUTINGS")
                number("\(snapshot.summary.placeCount)", label: "PLACES")
                number("\(snapshot.summary.speciesCount)", label: "SPECIES")
            }
            Spacer(minLength: 20)
            Text(snapshot.summary.activeSeconds > 0
                 ? "\(snapshot.summary.photoCount) field photos · \(duration(snapshot.summary.activeSeconds)) on the trail."
                 : "\(snapshot.summary.photoCount) field photos came along for the walk.")
                .font(HikeJournalTheme.body(17)).foregroundStyle(HikeJournalTheme.inkMuted)
        }
        .padding(28)
        .background(LinearGradient(colors: [HikeJournalTheme.paper, HikeJournalTheme.lichen.opacity(0.72)], startPoint: .topLeading, endPoint: .bottomTrailing))
    }

    private func number(_ value: String, label: String) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(value).font(HikeJournalTheme.display(34, relativeTo: .title)).foregroundStyle(HikeJournalTheme.ink)
            Text(label).font(HikeJournalTheme.label(10)).tracking(0.6).foregroundStyle(HikeJournalTheme.trailText)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private func duration(_ seconds: Int) -> String {
        let hours = seconds / 3_600
        let minutes = max(seconds > 0 && hours == 0 ? 1 : 0, (seconds % 3_600) / 60)
        if hours == 0 { return "\(minutes) min" }
        if minutes == 0 { return "\(hours) hr" }
        return "\(hours) hr \(minutes) min"
    }

    private var place: some View {
        let top = snapshot.summary.places.first
        let visits = top?.outingCount ?? 0
        return ZStack(alignment: .bottomLeading) {
            LinearGradient(colors: [HikeJournalTheme.moss, HikeJournalTheme.fern], startPoint: .topLeading, endPoint: .bottomTrailing)
            Circle().stroke(.white.opacity(0.15), lineWidth: 1).frame(width: 280).offset(x: 180, y: -120)
            Circle().stroke(.white.opacity(0.13), lineWidth: 1).frame(width: 210).offset(x: 220, y: -90)
            VStack(alignment: .leading, spacing: 12) {
                Text("YOUR MOST VISITED PLACE").font(HikeJournalTheme.label(12)).tracking(1.1).foregroundStyle(.white.opacity(0.8))
                Spacer()
                Text(top?.name ?? "Out on the trail")
                    .font(HikeJournalTheme.display(46, relativeTo: .largeTitle)).foregroundStyle(.white)
                    .lineLimit(3).minimumScaleFactor(0.65)
                Text("\(visits) \(visits == 1 ? "visit" : "visits") · \(snapshot.summary.placeCount) places explored")
                    .font(HikeJournalTheme.body(18)).foregroundStyle(.white.opacity(0.9))
                Text("Some trails become part of the story.")
                    .font(HikeJournalTheme.body(15)).italic().foregroundStyle(.white.opacity(0.75)).padding(.top, 5)
            }
            .padding(28)
        }
    }

    private var fieldGuide: some View {
        let record = snapshot.firstRecords.first ?? snapshot.rediscoveries.first ?? snapshot.firstAtPlace.first ?? snapshot.firstThisYear.first
        let photoID = record?.photoID ?? snapshot.season.species.first?.photoIDs.first
        let photo = snapshot.photos.first { $0.photoID == photoID } ?? snapshot.photos.first
        return ZStack(alignment: .bottomLeading) {
            Color(red: 0.13, green: 0.22, blue: 0.16)
            if let photo {
                JournalRemoteImage(urlString: photo.url, fallback: "leaf.fill")
                    .accessibilityLabel(photo.caption.isEmpty ? "Field guide photograph" : photo.caption)
            }
            LinearGradient(colors: [.clear, .black.opacity(0.82)], startPoint: .center, endPoint: .bottom)
            VStack(alignment: .leading, spacing: 10) {
                Text(record == nil ? "IN STEP WITH THE SEASON" : "A NEW PAGE IN YOUR FIELD GUIDE")
                    .font(HikeJournalTheme.label(11)).tracking(1.1).foregroundStyle(.white.opacity(0.84))
                Spacer()
                if let record {
                    Text(record.displayTitle)
                        .font(HikeJournalTheme.display(40, relativeTo: .largeTitle)).foregroundStyle(.white)
                        .lineLimit(3).minimumScaleFactor(0.68)
                    if let scientificName = record.scientificName, !scientificName.isEmpty {
                        Text(scientificName).italic().font(HikeJournalTheme.body(16)).foregroundStyle(.white.opacity(0.8))
                    }
                    Text(record.firstType?.replacingOccurrences(of: "_", with: " ").uppercased() ?? "FIRST FIELD RECORD")
                        .font(HikeJournalTheme.label(11)).tracking(0.8).foregroundStyle(.white.opacity(0.82)).padding(.top, 3)
                } else if let species = snapshot.season.species.first {
                    Text(species.name).font(HikeJournalTheme.display(40, relativeTo: .largeTitle)).foregroundStyle(.white).lineLimit(3)
                    Text(species.phases.map { $0.replacingOccurrences(of: "_", with: " ") }.joined(separator: " · "))
                        .font(HikeJournalTheme.body(15)).foregroundStyle(.white.opacity(0.82))
                }
                let count = snapshot.firstRecords.count + snapshot.firstAtPlace.count + snapshot.firstThisYear.count + snapshot.rediscoveries.count + snapshot.season.species.count
                Text("\(count) notable field guide \(count == 1 ? "moment" : "moments") this edition")
                    .font(HikeJournalTheme.body(14)).foregroundStyle(.white.opacity(0.78)).padding(.top, 6)
            }
            .padding(26)
        }
    }

    private var rhythm: some View {
        let months = snapshot.monthlySequence.sorted { $0.month < $1.month }
        let peak = months.max { $0.miles < $1.miles }
        let maxMiles = max(months.map(\.miles).max() ?? 0, 1)
        return VStack(alignment: .leading, spacing: 0) {
            Text("THE YEAR HAD A RHYTHM")
                .font(HikeJournalTheme.label(12)).tracking(1.2).foregroundStyle(HikeJournalTheme.trailText)
            Text("Every month left a trace.")
                .font(HikeJournalTheme.display(35, relativeTo: .title)).foregroundStyle(HikeJournalTheme.ink).padding(.top, 10)
            Spacer(minLength: 20)
            HStack(alignment: .bottom, spacing: 7) {
                ForEach(months) { month in
                    let height = CGFloat(month.miles / maxMiles) * 150 + 8
                    VStack(spacing: 9) {
                        RoundedRectangle(cornerRadius: 5, style: .continuous)
                            .fill(month.month == peak?.month ? HikeJournalTheme.trail : HikeJournalTheme.fern)
                            .frame(maxWidth: .infinity).frame(height: height)
                        Text(String(monthName(month.month).prefix(1)))
                            .font(HikeJournalTheme.label(10)).foregroundStyle(HikeJournalTheme.inkMuted)
                    }
                    .frame(maxWidth: .infinity, maxHeight: 178, alignment: .bottom)
                }
            }
            .frame(height: 190, alignment: .bottom)
            Rectangle().fill(HikeJournalTheme.line).frame(height: 1).padding(.top, 18)
            if let peak {
                Text("\(monthName(peak.month)) was your biggest month: \(formatMiles(peak.miles)) miles across \(peak.outingCount) \(peak.outingCount == 1 ? "outing" : "outings").")
                    .font(HikeJournalTheme.body(17)).foregroundStyle(HikeJournalTheme.ink).padding(.top, 18)
            }
            Spacer(minLength: 20)
        }
        .padding(28)
        .background(LinearGradient(colors: [HikeJournalTheme.paper, HikeJournalTheme.parchment], startPoint: .top, endPoint: .bottomTrailing))
    }

    private var nextTime: some View {
        let question = snapshot.openQuestions.first
        let milestone = snapshot.milestones.first
        return VStack(alignment: .leading, spacing: 14) {
            Text(question == nil ? "A MARK WORTH KEEPING" : "TAKE THIS QUESTION WITH YOU")
                .font(HikeJournalTheme.label(12)).tracking(1.2).foregroundStyle(HikeJournalTheme.trailText)
            Spacer()
            Image(systemName: question == nil ? "rosette" : "questionmark.circle")
                .font(.system(size: 42, weight: .light)).foregroundStyle(HikeJournalTheme.fern)
            Text(question?.displayTitle ?? milestone?.displayTitle ?? "The next trail is waiting.")
                .font(HikeJournalTheme.display(39, relativeTo: .largeTitle)).foregroundStyle(HikeJournalTheme.ink)
                .fixedSize(horizontal: false, vertical: true)
            if let question, let date = question.date, !date.isEmpty {
                Text("NOTED \(date.prefix(10))").font(HikeJournalTheme.label(11)).tracking(0.8).foregroundStyle(HikeJournalTheme.trailText)
            } else if question != nil {
                Text("OPEN FIELD QUESTION").font(HikeJournalTheme.label(11)).tracking(0.8).foregroundStyle(HikeJournalTheme.trailText)
            } else if let milestone {
                Text(milestone.date.map { "\($0.prefix(10)) · MILESTONE" } ?? "MILESTONE")
                    .font(HikeJournalTheme.label(11)).tracking(0.8).foregroundStyle(HikeJournalTheme.trailText)
            }
            Spacer()
            Text("Keep looking closely. There’s always another good reason to head back out.")
                .font(HikeJournalTheme.body(17)).foregroundStyle(HikeJournalTheme.inkMuted)
        }
        .padding(28)
        .background(LinearGradient(colors: [HikeJournalTheme.lichen, HikeJournalTheme.paper], startPoint: .topLeading, endPoint: .bottomTrailing))
    }
}

private struct YearbookDetailsSheet: View {
    @Environment(\.dismiss) private var dismiss
    let snapshot: YearbookSnapshot
    let monthName: (Int) -> String
    let formatMiles: (Double) -> String
    let onSelectCover: (String) -> Void
    let onTogglePhoto: (String) -> Void

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 24) {
                    if !snapshot.outings.isEmpty {
                        section("On the trail", detail: "\(snapshot.outings.count) outings") {
                            ForEach(snapshot.outings) { outing in
                                row(outing.title, "\(String(outing.hikeDate.prefix(10))) · \(outing.locationName.isEmpty ? "Recorded outing" : outing.locationName) · \(formatMiles(outing.distanceMiles)) mi")
                            }
                        }
                    }
                    recordSection("New to your guide", records: snapshot.firstRecords)
                    recordSection("First at a place", records: snapshot.firstAtPlace)
                    recordSection("First this year", records: snapshot.firstThisYear)
                    recordSection("Rediscovered", records: snapshot.rediscoveries)
                    if !snapshot.season.phenophaseCounts.isEmpty {
                        section("The season", detail: "Life stages you tagged") {
                            row(snapshot.season.phenophaseCounts.keys.sorted().map { "\($0.replacingOccurrences(of: "_", with: " ")) \(snapshot.season.phenophaseCounts[$0] ?? 0)" }.joined(separator: " · "), "")
                        }
                    }
                    if !snapshot.season.species.isEmpty {
                        section("Species in season", detail: "\(snapshot.season.species.count) species with seasonal observations") {
                            ForEach(snapshot.season.species) { species in
                                row(species.name, species.phases.map { $0.replacingOccurrences(of: "_", with: " ") }.joined(separator: " · "))
                            }
                        }
                    }
                    if !snapshot.milestones.isEmpty { recordSection("Milestones", records: snapshot.milestones) }
                    if !snapshot.openQuestions.isEmpty {
                        section("Next time", detail: "Questions to bring back outside") {
                            ForEach(snapshot.openQuestions) { item in row(item.displayTitle, item.date ?? "Open field question") }
                        }
                    }
                    if snapshot.monthlySequence.count > 1 {
                        section("A year in visits", detail: "Distinct totals by month") {
                            ForEach(snapshot.monthlySequence) { month in
                                row(monthName(month.month), "\(month.outingCount) outings · \(formatMiles(month.miles)) mi · \(month.speciesCount) species · \(month.photoCount) photos")
                            }
                        }
                    }
                    let photos = (snapshot.photos + snapshot.hiddenPhotos).sorted { $0.date > $1.date }
                    if !photos.isEmpty {
                        section("Photographs", detail: "Choose which images appear in this edition") {
                            ForEach(photos) { photo in
                                HStack(spacing: 12) {
                                    JournalRemoteImage(urlString: photo.url, fallback: "leaf")
                                        .frame(width: 64, height: 64).clipShape(RoundedRectangle(cornerRadius: 4))
                                    VStack(alignment: .leading, spacing: 4) {
                                        Text(photo.commonName.isEmpty ? photo.caption : photo.commonName)
                                            .font(HikeJournalTheme.label(14)).foregroundStyle(HikeJournalTheme.ink).lineLimit(2)
                                        Text(String(photo.date.prefix(10))).font(HikeJournalTheme.body(12)).foregroundStyle(HikeJournalTheme.inkMuted)
                                    }
                                    Spacer(minLength: 4)
                                    VStack(spacing: 4) {
                                        if !snapshot.hiddenPhotoIDs.contains(photo.photoID) {
                                            Button(snapshot.cover.photoID == photo.photoID ? "Cover ✓" : "Cover") { onSelectCover(photo.photoID) }
                                        }
                                        Button(snapshot.hiddenPhotoIDs.contains(photo.photoID) ? "Restore" : "Hide") { onTogglePhoto(photo.photoID) }
                                    }
                                    .font(HikeJournalTheme.label(11)).foregroundStyle(HikeJournalTheme.moss)
                                }
                                Divider().overlay(HikeJournalTheme.line)
                            }
                        }
                    }
                    Text(snapshot.guidance).font(HikeJournalTheme.body(12)).foregroundStyle(HikeJournalTheme.inkMuted)
                }
                .padding(22)
            }
            .background(ParchmentBackground())
            .navigationTitle("Field log")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() } } }
        }
    }

    @ViewBuilder
    private func recordSection(_ title: String, records: [YearbookRecord]) -> some View {
        if !records.isEmpty {
            section(title, detail: "\(records.count) field \(records.count == 1 ? "moment" : "moments")") {
                ForEach(records) { record in
                    row(record.displayTitle, [record.scientificName, record.date, record.placeIDOrName, record.firstType?.replacingOccurrences(of: "_", with: " ")].compactMap { $0 }.filter { !$0.isEmpty }.joined(separator: " · "))
                }
            }
        }
    }

    private func section<Content: View>(_ title: String, detail: String, @ViewBuilder content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(title).font(HikeJournalTheme.display(27, relativeTo: .title2)).foregroundStyle(HikeJournalTheme.ink)
            Text(detail).font(HikeJournalTheme.body(13)).foregroundStyle(HikeJournalTheme.inkMuted)
            content()
        }
    }

    private func row(_ title: String, _ detail: String) -> some View {
        VStack(alignment: .leading, spacing: 3) {
            Text(title).font(HikeJournalTheme.label(15, relativeTo: .headline)).foregroundStyle(HikeJournalTheme.ink)
            if !detail.isEmpty { Text(detail).font(HikeJournalTheme.body(12)).foregroundStyle(HikeJournalTheme.inkMuted) }
        }
        .frame(maxWidth: .infinity, alignment: .leading).padding(.vertical, 6)
        .overlay(alignment: .bottom) { Divider().overlay(HikeJournalTheme.line) }
    }
}

private struct YearbookEditorSheet: View {
    @Environment(\.dismiss) private var dismiss
    let snapshot: YearbookSnapshot
    let onSave: (String?, [String], String) -> Void
    @State private var coverPhotoID: String?
    @State private var hiddenPhotoIDs: [String]
    @State private var note: String

    init(snapshot: YearbookSnapshot, onSave: @escaping (String?, [String], String) -> Void) {
        self.snapshot = snapshot
        self.onSave = onSave
        _coverPhotoID = State(initialValue: snapshot.cover.photoID)
        _hiddenPhotoIDs = State(initialValue: snapshot.hiddenPhotoIDs)
        _note = State(initialValue: snapshot.cover.note)
    }

    var body: some View {
        NavigationStack {
            Form {
                Section("Cover photo") {
                    ForEach((snapshot.photos + snapshot.hiddenPhotos).filter { !hiddenPhotoIDs.contains($0.photoID) }) { photo in
                        Button {
                            coverPhotoID = photo.photoID
                        } label: {
                            HStack {
                                Text(photo.commonName.isEmpty ? photo.date : photo.commonName)
                                    .foregroundStyle(HikeJournalTheme.ink)
                                Spacer()
                                if coverPhotoID == photo.photoID { Image(systemName: "checkmark").foregroundStyle(HikeJournalTheme.moss) }
                            }
                        }
                    }
                }
                Section("Photo selection") {
                    ForEach((snapshot.photos + snapshot.hiddenPhotos)) { photo in
                        Toggle(photo.commonName.isEmpty ? photo.date : photo.commonName, isOn: Binding(
                            get: { !hiddenPhotoIDs.contains(photo.photoID) },
                            set: { shown in
                                if shown { hiddenPhotoIDs.removeAll { $0 == photo.photoID } }
                                else {
                                    hiddenPhotoIDs.append(photo.photoID)
                                    if coverPhotoID == photo.photoID {
                                        coverPhotoID = (snapshot.photos + snapshot.hiddenPhotos).first { $0.photoID != photo.photoID && !hiddenPhotoIDs.contains($0.photoID) }?.photoID
                                    }
                                }
                            }
                        ))
                    }
                }
                Section("Private note") {
                    TextField("A short factual note", text: $note, axis: .vertical)
                        .lineLimit(2...5)
                        .onChange(of: note) { _, value in if value.count > 500 { note = String(value.prefix(500)) } }
                }
            }
            .scrollContentBackground(.hidden)
            .background(ParchmentBackground())
            .navigationTitle("Edit yearbook")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") { onSave(coverPhotoID, Array(Set(hiddenPhotoIDs)).sorted(), note); dismiss() }
                }
            }
        }
    }
}

private enum YearbookPDF {
    static func write(_ snapshot: YearbookSnapshot) -> URL? {
        let page = CGRect(x: 0, y: 0, width: 612, height: 792)
        let renderer = UIGraphicsPDFRenderer(bounds: page)
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("hikejournal-yearbook-\(snapshot.period.type)-\(snapshot.period.start).pdf")
        let text = NSMutableAttributedString()
        let title = NSAttributedString(string: "HikeJournal · \(snapshot.period.label)\n", attributes: [.font: UIFont(name: "Georgia", size: 27) ?? .systemFont(ofSize: 27), .foregroundColor: UIColor(HikeJournalTheme.ink)])
        text.append(title)
        text.append(NSAttributedString(string: "\(snapshot.summary.outingCount) outings · \(String(format: "%.1f", snapshot.summary.miles)) miles · \(snapshot.summary.speciesCount) species photographed\n\n", attributes: [.font: UIFont.systemFont(ofSize: 13), .foregroundColor: UIColor(HikeJournalTheme.ink)]))
        if !snapshot.cover.note.isEmpty {
            text.append(NSAttributedString(string: "\(snapshot.cover.note)\n\n", attributes: [.font: UIFont.italicSystemFont(ofSize: 12), .foregroundColor: UIColor(HikeJournalTheme.inkMuted)]))
        }
        func addSection(_ heading: String, _ records: [String]) {
            guard !records.isEmpty else { return }
            text.append(NSAttributedString(string: "\(heading)\n", attributes: [.font: UIFont(name: "Georgia", size: 18) ?? .boldSystemFont(ofSize: 18), .foregroundColor: UIColor(HikeJournalTheme.moss)]))
            for record in records { text.append(NSAttributedString(string: "• \(record)\n", attributes: [.font: UIFont.systemFont(ofSize: 11), .foregroundColor: UIColor(HikeJournalTheme.ink)])) }
            text.append(NSAttributedString(string: "\n"))
        }
        addSection("First records", snapshot.firstRecords.prefix(18).map { "\($0.displayTitle) · \($0.date ?? "date unknown")" })
        addSection("Outings", snapshot.outings.prefix(18).map { "\($0.title) · \(String($0.hikeDate.prefix(10))) · \(String(format: "%.1f", $0.distanceMiles)) mi" })
        addSection("Milestones", snapshot.milestones.prefix(12).map(\.displayTitle))
        do {
            try renderer.writePDF(to: url) { context in
                context.beginPage()
                let inset = CGRect(x: 44, y: 44, width: page.width - 88, height: page.height - 88)
                text.draw(in: inset)
            }
            return url
        } catch {
            return nil
        }
    }
}

private extension ISO8601DateFormatter {
    static let yearbookDate: ISO8601DateFormatter = {
        let formatter = ISO8601DateFormatter()
        formatter.formatOptions = [.withFullDate]
        return formatter
    }()
}
