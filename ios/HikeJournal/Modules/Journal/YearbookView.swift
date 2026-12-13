import Foundation
import SwiftUI
import UIKit

struct YearbookView: View {
    @Environment(\.dismiss) private var dismiss
    @ObservedObject var journal: JournalStore
    @State private var periodType = "month"
    @State private var periodStart = Self.lastMonthStart()
    @State private var showingPeriodPicker = false
    @State private var showingEditor = false
    @State private var showingShare = false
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
            ScrollView {
                if let snapshot {
                    edition(snapshot)
                } else if journal.isYearbookLoading {
                    ProgressView("Gathering your field year…")
                        .frame(maxWidth: .infinity, minHeight: 240)
                } else {
                    ContentUnavailableView(
                        "Yearbook unavailable",
                        systemImage: "calendar.badge.exclamationmark",
                        description: Text("This edition is not saved on this device yet. Reconnect to open it.")
                    )
                    .padding(.top, 60)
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
                if type == "year" {
                    periodStart = year + "-01-01"
                } else if periodStart.count >= 7 {
                    periodStart = String(periodStart.prefix(7)) + "-01"
                }
            }
            .sheet(isPresented: $showingPeriodPicker) { periodPicker }
            .sheet(isPresented: $showingEditor) {
                if let snapshot {
                    YearbookEditorSheet(snapshot: snapshot) { coverPhotoID, hiddenPhotoIDs, note in
                        Task {
                            await journal.saveYearbookEdits(
                                snapshot: snapshot,
                                coverPhotoID: coverPhotoID,
                                hiddenPhotoIDs: hiddenPhotoIDs,
                                note: note
                            )
                        }
                    }
                }
            }
            .sheet(isPresented: $showingShare, onDismiss: cleanupShareFile) {
                HikeJournalActivityShareView(items: shareItems)
                    .presentationDetents([.medium, .large])
            }
        }
    }

    @ViewBuilder
    private func edition(_ value: YearbookSnapshot) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            if let cover = value.photos.first(where: { $0.photoID == value.cover.photoID }) ?? value.photos.first,
               let url = URL(string: cover.url) {
                JournalRemoteImage(urlString: url.absoluteString, fallback: "leaf")
                    .frame(height: 265)
                    .clipped()
                    .accessibilityLabel(cover.caption.isEmpty ? "Yearbook cover photograph" : cover.caption)
            }
            VStack(alignment: .leading, spacing: 11) {
                Text(value.period.label.uppercased())
                    .font(HikeJournalTheme.label(12))
                    .tracking(1.4)
                    .foregroundStyle(HikeJournalTheme.trailText)
                Text(value.period.type == "month" ? "\(monthTitle(value.period.start)) in the field" : "\(String(value.period.start.prefix(4))) in the field")
                    .font(HikeJournalTheme.display(39, relativeTo: .largeTitle))
                    .foregroundStyle(HikeJournalTheme.ink)
                if !value.cover.note.isEmpty {
                    Text(value.cover.note)
                        .font(HikeJournalTheme.body(17))
                        .foregroundStyle(HikeJournalTheme.inkMuted)
                }
                Text("\(value.summary.outingCount) outings · \(format(value.summary.miles)) miles · \(value.summary.speciesCount) species photographed")
                    .font(HikeJournalTheme.body(16))
                    .foregroundStyle(HikeJournalTheme.ink)
                if !value.period.isComplete {
                    Text(value.period.type == "month" ? "Month so far" : "Year so far")
                        .font(HikeJournalTheme.label(12))
                        .foregroundStyle(HikeJournalTheme.trailText)
                }
                HStack(spacing: 10) {
                    Button("Edit edition") { showingEditor = true }
                        .buttonStyle(TrailButtonStyle())
                    Menu {
                        Button("Share summary") { shareSummary(value) }
                        Button("Create printable PDF", systemImage: "doc.richtext") { sharePDF(value) }
                    } label: {
                        Label("Share", systemImage: "square.and.arrow.up")
                            .font(HikeJournalTheme.label(14))
                            .foregroundStyle(HikeJournalTheme.moss)
                    }
                    .padding(.horizontal, 10)
                }
                .padding(.top, 7)
            }
            .padding(.horizontal, 22)
            .padding(.vertical, 24)

            HStack(alignment: .firstTextBaseline, spacing: 0) {
                Metric(value: "\(value.summary.outingCount)", label: "OUTINGS")
                Metric(value: format(value.summary.miles), label: "MILES")
                Metric(value: "\(value.summary.placeCount)", label: "PLACES")
                Metric(value: "\(value.summary.speciesCount)", label: "SPECIES")
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 15)

            if !value.outings.isEmpty {
                section("On the trail", detail: "Outings kept in this edition") {
                    ForEach(value.outings) { outing in
                        textRow(outing.title, detail: "\(String(outing.hikeDate.prefix(10))) · \(outing.locationName.isEmpty ? "Recorded outing" : outing.locationName) · \(format(outing.distanceMiles)) mi")
                    }
                }
            }
            if !value.firstRecords.isEmpty {
                section("New to your guide", detail: "First confirmed records across your journal") {
                    ForEach(value.firstRecords) { row in recordRow(row) }
                }
            }
            if !value.firstAtPlace.isEmpty {
                section("First at a place", detail: "A new record in a familiar area") {
                    ForEach(value.firstAtPlace) { row in recordRow(row) }
                }
            }
            if !value.firstThisYear.isEmpty {
                section("First this year", detail: "The first dated record in its calendar year") {
                    ForEach(value.firstThisYear) { row in recordRow(row) }
                }
            }
            if !value.rediscoveries.isEmpty {
                section("Rediscovered", detail: "A dated return after a long gap") {
                    ForEach(value.rediscoveries) { row in recordRow(row) }
                }
            }
            if !value.season.phenophaseCounts.isEmpty {
                section("The season", detail: "Life stages you explicitly tagged") {
                    textRow(value.season.phenophaseCounts.keys.sorted().map { "\($0.replacingOccurrences(of: "_", with: " ")) \(value.season.phenophaseCounts[$0] ?? 0)" }.joined(separator: " · "))
                }
            }
            if !value.milestones.isEmpty {
                section("Milestones", detail: "Dated medals and completed field work") {
                    ForEach(value.milestones) { row in recordRow(row) }
                }
            }
            if !value.openQuestions.isEmpty {
                section("Next time", detail: "Questions to bring back outside") {
                    ForEach(value.openQuestions) { row in textRow(row.displayTitle, detail: row.date ?? "Open field question") }
                }
            }
            if value.monthlySequence.count > 1 {
                section("A year in visits", detail: "Distinct totals by month") {
                    ForEach(value.monthlySequence) { month in
                        textRow(monthName(month.month), detail: "\(month.outingCount) outings · \(format(month.miles)) mi · \(month.speciesCount) species · \(month.photoCount) photos")
                    }
                }
            }
            if !value.photos.isEmpty || !value.hiddenPhotos.isEmpty {
                section("Photographs", detail: "Choose a cover or remove a photo from this edition") {
                    ForEach((value.photos + value.hiddenPhotos).sorted { $0.date > $1.date }) { photo in
                        HStack(spacing: 12) {
                            JournalRemoteImage(urlString: photo.url, fallback: "leaf")
                                .frame(width: 64, height: 64)
                                .clipShape(RoundedRectangle(cornerRadius: 3))
                            VStack(alignment: .leading, spacing: 4) {
                                Text(photo.commonName.isEmpty ? photo.caption : photo.commonName)
                                    .font(HikeJournalTheme.label(15, relativeTo: .headline))
                                    .foregroundStyle(HikeJournalTheme.ink)
                                Text(String(photo.date.prefix(10)))
                                    .font(HikeJournalTheme.body(12))
                                    .foregroundStyle(HikeJournalTheme.inkMuted)
                            }
                            Spacer(minLength: 4)
                            Button(value.hiddenPhotoIDs.contains(photo.photoID) ? "Restore" : "Hide") {
                                var hidden = value.hiddenPhotoIDs
                                if hidden.contains(photo.photoID) { hidden.removeAll { $0 == photo.photoID } }
                                else { hidden.append(photo.photoID) }
                                let cover = hidden.contains(value.cover.photoID ?? "") ? value.photos.first(where: { !hidden.contains($0.photoID) })?.photoID : value.cover.photoID
                                Task { await journal.saveYearbookEdits(snapshot: value, coverPhotoID: cover, hiddenPhotoIDs: hidden, note: value.cover.note) }
                            }
                            .font(HikeJournalTheme.label(12))
                            .foregroundStyle(HikeJournalTheme.moss)
                        }
                        .contentShape(Rectangle())
                        .onTapGesture {
                            guard !value.hiddenPhotoIDs.contains(photo.photoID) else { return }
                            Task { await journal.saveYearbookEdits(snapshot: value, coverPhotoID: photo.photoID, hiddenPhotoIDs: value.hiddenPhotoIDs, note: value.cover.note) }
                        }
                        Divider().overlay(HikeJournalTheme.line)
                    }
                }
            }
            Text(value.guidance)
                .font(HikeJournalTheme.body(12))
                .foregroundStyle(HikeJournalTheme.inkMuted)
                .padding(22)
        }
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

    private func section<Content: View>(_ title: String, detail: String, @ViewBuilder content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(title).font(HikeJournalTheme.display(27, relativeTo: .title2)).foregroundStyle(HikeJournalTheme.ink)
            Text(detail).font(HikeJournalTheme.body(13)).foregroundStyle(HikeJournalTheme.inkMuted)
            content()
        }
        .padding(.horizontal, 22)
        .padding(.top, 25)
    }

    private func textRow(_ title: String, detail: String? = nil) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(title).font(HikeJournalTheme.label(15, relativeTo: .headline)).foregroundStyle(HikeJournalTheme.ink)
            if let detail, !detail.isEmpty {
                Text(detail).font(HikeJournalTheme.body(12)).foregroundStyle(HikeJournalTheme.inkMuted)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.vertical, 7)
        .overlay(alignment: .bottom) { Divider().overlay(HikeJournalTheme.line) }
    }

    private func recordRow(_ row: YearbookRecord) -> some View {
        textRow(row.displayTitle, detail: [row.scientificName, row.date, row.placeIDOrName, row.firstType?.replacingOccurrences(of: "_", with: " ")].compactMap { $0 }.filter { !$0.isEmpty }.joined(separator: " · "))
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
    private func monthTitle(_ value: String) -> String { monthName(Int(value.dropFirst(5).prefix(2)) ?? 1) }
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

private struct Metric: View {
    let value: String
    let label: String

    var body: some View {
        VStack(spacing: 3) {
            Text(value).font(HikeJournalTheme.display(24, relativeTo: .title3)).foregroundStyle(HikeJournalTheme.ink)
            Text(label).font(HikeJournalTheme.label(10)).foregroundStyle(HikeJournalTheme.trailText)
        }
        .frame(maxWidth: .infinity)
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
