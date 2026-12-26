import Foundation
import SwiftUI
import UIKit
import WidgetKit

private let appGroupId = "group.ru.palmdate.app"
private let snapshotKey = "agenda_snapshot"

struct WidgetPalette: Codable {
    let paper: String
    let ink: String
    let inkSoft: String
    let navy: String
    let nowLine: String
    let fill: String
    let onFill: String
    let rule: String
}

struct WidgetPalettes: Codable {
    let light: WidgetPalette
    let dark: WidgetPalette
}

struct WidgetTemplates: Codable {
    let today: String
    let tomorrow: String
    let emptyToday: String
}

struct WidgetDayInfo: Codable {
    let label: String
    let weekday: String
    let weekend: Bool
}

struct WidgetEventInfo: Codable {
    let id: Int64
    let instanceStart: Int64
    let start: Int64
    let end: Int64
    let allDay: Bool
    let startDate: String
    let startTime: String
    let title: String
    let subtitle: String
    let color: String
    let plaqueLight: String
    let plaqueDark: String
    let dimmed: Bool
}

struct WidgetSnapshot: Codable {
    let generatedAt: Int64
    let themeMode: String
    let transparency: Int
    let templates: WidgetTemplates
    let days: [String: WidgetDayInfo]
    let palettes: WidgetPalettes
    let events: [WidgetEventInfo]
}

extension Color {
    init(hex: String) {
        var s = hex
        if s.hasPrefix("#") { s.removeFirst() }
        var value: UInt64 = 0
        Scanner(string: s).scanHexInt64(&value)
        let r = Double((value >> 16) & 0xFF) / 255.0
        let g = Double((value >> 8) & 0xFF) / 255.0
        let b = Double(value & 0xFF) / 255.0
        self = Color(.sRGB, red: r, green: g, blue: b, opacity: 1.0)
    }
}

struct AgendaEntry: TimelineEntry {
    let date: Date
    let snapshot: WidgetSnapshot?
}

struct AgendaProvider: TimelineProvider {
    func placeholder(in context: Context) -> AgendaEntry {
        AgendaEntry(date: Date(), snapshot: Self.loadSnapshot())
    }

    func getSnapshot(in context: Context, completion: @escaping (AgendaEntry) -> Void) {
        completion(AgendaEntry(date: Date(), snapshot: Self.loadSnapshot()))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<AgendaEntry>) -> Void) {
        let now = Date()
        let snap = Self.loadSnapshot()
        let entry = AgendaEntry(date: now, snapshot: snap)
        let next = nextUpdateDate(now: now, snapshot: snap)
        completion(Timeline(entries: [entry], policy: .after(next)))
    }

    static func loadSnapshot() -> WidgetSnapshot? {
        guard let json = UserDefaults(suiteName: appGroupId)?.string(forKey: snapshotKey),
              let data = json.data(using: .utf8) else { return nil }
        return try? JSONDecoder().decode(WidgetSnapshot.self, from: data)
    }

    private func nextUpdateDate(now: Date, snapshot: WidgetSnapshot?) -> Date {
        let cal = Calendar.current
        let todayStart = cal.startOfDay(for: now)
        var next = cal.date(byAdding: .day, value: 1, to: todayStart) ?? now.addingTimeInterval(3600)
        if let snap = snapshot {
            for e in snap.events where !e.allDay {
                let s = Date(timeIntervalSince1970: TimeInterval(e.start))
                let en = Date(timeIntervalSince1970: TimeInterval(e.end))
                if s < next && en > now && en < next { next = en }
            }
        } else {
            next = now.addingTimeInterval(30 * 60)
        }
        return max(next, now.addingTimeInterval(60))
    }
}

private struct PlanRow: Identifiable {
    enum Kind {
        case section(text: String, weekend: Bool)
        case empty(text: String)
        case event(WidgetEventInfo, time: String, anchor: String)
    }
    let id: String
    let kind: Kind
}

private struct RightRoundedRectangle: Shape {
    let radius: CGFloat
    func path(in rect: CGRect) -> Path {
        let path = UIBezierPath(
            roundedRect: rect,
            byRoundingCorners: [.topRight, .bottomRight],
            cornerRadii: CGSize(width: radius, height: radius)
        )
        return Path(path.cgPath)
    }
}

private func isoDate(_ date: Date) -> String {
    let f = DateFormatter()
    f.locale = Locale(identifier: "en_US_POSIX")
    f.calendar = Calendar(identifier: .gregorian)
    f.timeZone = TimeZone.current
    f.dateFormat = "yyyy-MM-dd"
    return f.string(from: date)
}

private func sortedEvents(_ list: [WidgetEventInfo]) -> [WidgetEventInfo] {
    list.sorted { a, b in
        if a.allDay != b.allDay { return a.allDay }
        if a.start != b.start { return a.start < b.start }
        return a.title < b.title
    }
}

private func buildRows(snapshot: WidgetSnapshot, now: Date) -> [PlanRow] {
    let cal = Calendar.current
    let todayStart = cal.startOfDay(for: now)
    guard let tomorrowStart = cal.date(byAdding: .day, value: 1, to: todayStart) else { return [] }
    let todayKey = isoDate(todayStart)
    let tomorrowKey = isoDate(tomorrowStart)

    let todayEvents = sortedEvents(snapshot.events.filter { e in
        let s = Date(timeIntervalSince1970: TimeInterval(e.start))
        let en = Date(timeIntervalSince1970: TimeInterval(e.end))
        guard s < tomorrowStart && en > todayStart else { return false }
        return e.allDay || en > now
    })

    func eventRow(_ e: WidgetEventInfo, anchor: String) -> PlanRow {
        let time: String
        if e.allDay {
            time = "•"
        } else if e.startDate < anchor {
            time = "→"
        } else {
            time = e.startTime
        }
        return PlanRow(id: "e-\(e.id)-\(e.instanceStart)-\(anchor)", kind: .event(e, time: time, anchor: anchor))
    }

    var rows: [PlanRow] = []
    if todayEvents.isEmpty {
        rows.append(PlanRow(id: "empty-\(todayKey)", kind: .empty(text: snapshot.templates.emptyToday)))
    } else {
        for e in todayEvents { rows.append(eventRow(e, anchor: todayKey)) }
    }

    let future = snapshot.events.filter { $0.startDate > todayKey }
    let byDay = Dictionary(grouping: future, by: { $0.startDate })
    for date in byDay.keys.sorted() {
        let info = snapshot.days[date]
        let label = info?.label ?? date
        let text: String
        if date == tomorrowKey {
            text = snapshot.templates.tomorrow.replacingOccurrences(of: "%s", with: label)
        } else if let wd = info?.weekday, !wd.isEmpty {
            text = "\(wd), \(label)"
        } else {
            text = label
        }
        rows.append(PlanRow(id: "s-\(date)", kind: .section(text: text, weekend: info?.weekend ?? false)))
        for e in sortedEvents(byDay[date] ?? []) { rows.append(eventRow(e, anchor: date)) }
    }
    return rows
}

private func fitRows(_ rows: [PlanRow], available: CGFloat) -> [PlanRow] {
    var left = available
    var out: [PlanRow] = []
    var i = 0
    let rowH: CGFloat = 38
    let sectionH: CGFloat = 24
    let emptyH: CGFloat = 28
    while i < rows.count {
        switch rows[i].kind {
        case .empty:
            if left < emptyH { return out }
            out.append(rows[i])
            left -= emptyH
            i += 1
        case .event:
            if left < rowH { return out }
            out.append(rows[i])
            left -= rowH
            i += 1
        case .section:
            var hasEvent = false
            if i + 1 < rows.count {
                switch rows[i + 1].kind {
                case .event: hasEvent = true
                default: break
                }
            }
            let needed = sectionH + (hasEvent ? rowH : 0)
            if left < needed { return out }
            out.append(rows[i])
            left -= sectionH
            i += 1
        }
    }
    return out
}

private func headerText(snapshot: WidgetSnapshot, now: Date) -> String {
    let key = isoDate(now)
    let label = snapshot.days[key]?.label ?? key
    return snapshot.templates.today.replacingOccurrences(of: "%s", with: label)
}

private func resolvedDark(snapshot: WidgetSnapshot, scheme: ColorScheme) -> Bool {
    switch snapshot.themeMode {
    case "LIGHT": return false
    case "DARK": return true
    default: return scheme == .dark
    }
}

private struct AgendaContent: View {
    let entry: AgendaEntry
    let snapshot: WidgetSnapshot
    let palette: WidgetPalette
    let dark: Bool

    private var bgOpacity: Double {
        Double(max(0, min(100, 100 - snapshot.transparency))) / 100.0
    }

    var body: some View {
        GeometryReader { geo in
            let rows = fitRows(
                buildRows(snapshot: snapshot, now: entry.date),
                available: max(0, geo.size.height - 44 - 10)
            )
            VStack(spacing: 0) {
                header
                VStack(spacing: 0) {
                    ForEach(rows) { row in
                        rowView(row)
                    }
                }
                .padding(.leading, 10)
                .padding(.trailing, 12)
                .padding(.top, 4)
                Spacer(minLength: 0)
            }
            .frame(width: geo.size.width, height: geo.size.height, alignment: .top)
        }
    }

    private var header: some View {
        let onFill = Color(hex: palette.onFill)
        let fill = Color(hex: palette.fill).opacity(bgOpacity)
        return HStack(spacing: 0) {
            Text(headerText(snapshot: snapshot, now: entry.date))
                .font(.system(size: 16, weight: .bold))
                .foregroundColor(onFill)
                .lineLimit(1)
                .padding(.leading, 14)
            Spacer(minLength: 4)
            Link(destination: URL(string: "datebook://widget/settings")!) {
                Image(systemName: "gearshape.fill")
                    .font(.system(size: 20, weight: .semibold))
                    .foregroundColor(onFill)
                    .frame(width: 44, height: 44)
            }
            .buttonStyle(.plain)
        }
        .frame(height: 44)
        .background(fill)
    }

    @ViewBuilder
    private func rowView(_ row: PlanRow) -> some View {
        switch row.kind {
        case .section(let text, let weekend):
            HStack(spacing: 0) {
                Text(text)
                    .font(.system(size: 12, weight: .bold))
                    .foregroundColor(Color(hex: weekend ? palette.nowLine : palette.navy))
                    .lineLimit(1)
                    .padding(.trailing, 6)
                Rectangle()
                    .fill(Color(hex: palette.rule))
                    .frame(height: 1)
            }
            .frame(height: 24)
        case .empty(let text):
            HStack {
                Text(text)
                    .font(.system(size: 13))
                    .foregroundColor(Color(hex: palette.inkSoft))
                    .lineLimit(1)
                    .padding(.leading, 4)
                Spacer(minLength: 0)
            }
            .frame(height: 28)
        case .event(let event, let time, let anchor):
            eventRow(event, time: time, anchor: anchor)
        }
    }

    private func eventRow(_ event: WidgetEventInfo, time: String, anchor: String) -> some View {
        let urlString = "datebook://event/\(event.id)/\(event.instanceStart)?date=\(event.startDate)&anchor=\(anchor)"
        let url = URL(string: urlString) ?? URL(string: "datebook://today")!
        return Link(destination: url) {
            HStack(spacing: 0) {
                Text(time)
                    .font(.system(size: 13, weight: .bold))
                    .foregroundColor(Color(hex: palette.navy))
                    .lineLimit(1)
                    .frame(width: 48, alignment: .trailing)
                    .padding(.trailing, 8)
                ZStack(alignment: .leading) {
                    RightRoundedRectangle(radius: 6)
                        .fill(Color(hex: dark ? event.plaqueDark : event.plaqueLight))
                    HStack(spacing: 0) {
                        Rectangle()
                            .fill(Color(hex: event.color))
                            .frame(width: 3, height: 28)
                            .padding(.trailing, 8)
                        VStack(alignment: .leading, spacing: 1) {
                            Text(event.title)
                                .font(.system(size: 14, weight: .bold))
                                .foregroundColor(Color(hex: event.dimmed ? palette.inkSoft : palette.ink))
                                .lineLimit(1)
                            if !event.subtitle.isEmpty {
                                Text(event.subtitle)
                                    .font(.system(size: 11))
                                    .foregroundColor(Color(hex: palette.inkSoft))
                                    .lineLimit(1)
                            }
                        }
                        Spacer(minLength: 0)
                    }
                    .padding(.trailing, 6)
                }
                .frame(height: 34)
            }
            .frame(height: 38)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}

struct AgendaWidgetView: View {
    let entry: AgendaEntry
    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        if let snap = entry.snapshot {
            let dark = resolvedDark(snapshot: snap, scheme: colorScheme)
            let pal = dark ? snap.palettes.dark : snap.palettes.light
            let opacity = Double(max(0, min(100, 100 - snap.transparency))) / 100.0
            AgendaContent(entry: entry, snapshot: snap, palette: pal, dark: dark)
                .widgetBackground(Color(hex: pal.paper).opacity(opacity))
        } else {
            ZStack {
                Color(hex: "#F8F7F2")
                VStack(spacing: 6) {
                    Text("DateBook")
                        .font(.system(size: 17, weight: .bold))
                        .foregroundColor(Color(hex: "#1E3A6E"))
                    Text("Откройте DateBook")
                        .font(.system(size: 13))
                        .foregroundColor(Color(hex: "#5B6272"))
                }
            }
            .widgetBackground(Color(hex: "#F8F7F2"))
        }
    }
}

extension View {
    @ViewBuilder
    func widgetBackground(_ color: Color) -> some View {
        if #available(iOS 17.0, *) {
            self.containerBackground(for: .widget) { color }
        } else {
            self.background(color)
        }
    }
}

extension WidgetConfiguration {
    func contentMarginsDisabledIfNeeded() -> some WidgetConfiguration {
        if #available(iOSApplicationExtension 17.0, *) {
            return contentMarginsDisabled()
        } else {
            return self
        }
    }
}

struct AgendaWidget: Widget {
    let kind = "DateBookAgendaWidget"

    var body: some WidgetConfiguration {
        StaticConfiguration(kind: kind, provider: AgendaProvider()) { entry in
            AgendaWidgetView(entry: entry)
                .widgetURL(URL(string: "datebook://today")!)
        }
        .configurationDisplayName("DateBook")
        .description("Расписание на сегодня и ближайшие дни")
        .supportedFamilies([.systemMedium, .systemLarge])
        .contentMarginsDisabledIfNeeded()
    }
}

@main
struct DateBookWidgetBundle: WidgetBundle {
    var body: some Widget {
        AgendaWidget()
    }
}
