import Domain
import SwiftUI

struct EventsScreen: View {
    let session: ReaderSession
    let account: SignedInAccount
    @State private var client: (any EventService)?
    @State private var scope = EventScope.upcoming
    @State private var creating = false
    @State private var reminders = false
    @Environment(\.openSocial) private var openSocial

    var body: some View {
        Group {
            if let client {
                EventList(
                    client: client, feeds: session.social(in: account.context)?.feeds,
                    query: scope.query(for: account.accountID), records: scope.records, empty: scope.empty
                ) {
                    Picker("Show Events", selection: $scope) {
                        ForEach(EventScope.allCases, id: \.self) { Text($0.title) }
                    }
                    .pickerStyle(.segmented)
                    .listFilter()
                    .id(TabListAnchor.start)
                    if scope == .organizing {
                        NavigationLink(value: SocialRoute.organizedEvents(account.accountID, ended: true)) {
                            Label("Past Events You Organized", systemImage: "clock.arrow.circlepath")
                        }
                    }
                }
                .id(scope)
                .toolbar {
                    if account.createsEvents != false {
                        ToolbarItem(placement: .primaryAction) {
                            Button("New Event", systemImage: "calendar.badge.plus") { creating = true }
                        }
                    }
                    ToolbarItem(placement: .secondaryAction) {
                        Button("Event Reminders", systemImage: "bell") { reminders = true }
                    }
                }
                .sheet(isPresented: $creating) {
                    EventEditor(client: client, event: nil, hostsVoice: account.hostsVoice) { event in
                        creating = false
                        openSocial?.open(.event(event.id))
                    }
                }
                .sheet(isPresented: $reminders) { EventRemindersScreen(client: client) }
            } else {
                ContentUnavailableView("Events Unavailable", systemImage: "calendar.badge.exclamationmark")
            }
        }
        .navigationTitle("Events")
        .onAppear { client = (session.accountManager as? any EventAccounts)?.eventService(for: account) }
    }
}

/// What a list of events asks for: those of one organizer or of everyone, ahead or over.
struct EventQuery: Hashable {
    var organizer: String?
    var ended = false
}

enum EventScope: CaseIterable {
    case upcoming, past, organizing

    func query(for reader: String) -> EventQuery {
        EventQuery(organizer: self == .organizing ? reader : nil, ended: self == .past)
    }

    var title: LocalizedStringKey {
        switch self {
        case .upcoming: "Upcoming"
        case .past: "Past"
        case .organizing: "Organizing"
        }
    }

    var empty: LocalizedStringKey {
        switch self {
        case .upcoming: "No Upcoming Events"
        case .past: "No Past Events"
        case .organizing: "You Are Not Organizing an Upcoming Event"
        }
    }

    var records: SocialRecordKind {
        switch self {
        case .upcoming: .events
        case .past: .pastEvents
        case .organizing: .ownEvents
        }
    }
}

/// The events that one account organizes, which its profile leads to.
struct OrganizedEventsScreen: View {
    let session: ReaderSession
    let account: SignedInAccount
    let organizer: String
    @State var ended: Bool

    var body: some View {
        Group {
            if let client = (session.accountManager as? any EventAccounts)?.eventService(for: account) {
                EventList(
                    client: client, feeds: session.social(in: account.context)?.feeds,
                    query: EventQuery(organizer: organizer, ended: ended),
                    records: Self.records(own: organizer == account.accountID, ended: ended),
                    empty: ended ? "No Past Events" : "No Upcoming Events"
                ) {
                    Picker("Show Events", selection: $ended) {
                        Text("Upcoming").tag(false)
                        Text("Past").tag(true)
                    }
                    .pickerStyle(.segmented)
                    .listFilter()
                    .id(TabListAnchor.start)
                }
                .id(ended)
            } else {
                ContentUnavailableView("Events Unavailable", systemImage: "calendar.badge.exclamationmark")
            }
        }
        .navigationTitle("Events")
        .navigationBarTitleDisplayMode(.inline)
    }

    /// Where the store keeps the list. It has one of the reader's own events, and none for each other account.
    static func records(own: Bool, ended: Bool) -> SocialRecordKind? {
        guard own else { return nil }
        return ended ? .ownPastEvents : .ownEvents
    }
}

private struct EventList<Header: View>: View {
    let client: any EventService
    let feeds: (any SocialFeeds)?
    let query: EventQuery
    /// The list of the store that shows until the server answers, where there is one.
    let records: SocialRecordKind?
    let empty: LocalizedStringKey
    @ViewBuilder let header: () -> Header
    @State private var rows = PagedRows<EventInfo>()
    /// When the newest of the pages was asked for. An event that changed since is not written over.
    @State private var asked = Date.now
    @Environment(\.keptScreen) private var kept

    private var stored: StoredRows<EventInfo>? { records.map { StoredRows($0) } }
    private var name: String { stored?.name ?? "events \(query.organizer ?? "") \(query.ended)" }

    var body: some View {
        AlignedList {
            header()
            ForEach(rows.items) { event in
                NavigationLink(value: SocialRoute.event(event.id)) {
                    VStack(alignment: .leading, spacing: 6) {
                        EmojiText(event.settings.title).font(.headline)
                        EventDates(dates: event.dates, zone: event.settings.zone, state: event.state)
                        RunsText(runs: event.organizer.displayName, textStyle: .subheadline)
                        if event.invited { Label("Invited", systemImage: "envelope") }
                        if let answer = event.answer { Text(answer.label).foregroundStyle(.secondary) }
                    }
                    .padding(.vertical, 6)
                }
                .keepsRow(event.id)
            }
            PageFooter(rows: rows, empty: empty, symbol: "calendar", place: .below, load: load)
        }
        .listStyle(.plain)
        .scrollOnTabReselection(to: TabListAnchor.start)
        .keepsPlace(in: name, rows: rows.items.map(\.id), loaded: rows.pages > 0, pages: rows.pages)
        .task {
            if let stored { await rows.show(stored, of: feeds, pages: kept.place(in: name)?.pages) }
            await load(false)
        }
        .refreshable { await load(false) }
    }

    private func load(_ more: Bool) async {
        if !more { asked = .now }
        await rows.load(more: more) {
            try await client.events(
                organizer: query.organizer, ended: query.ended, cursor: $0)
        }
        guard rows.error == nil, !Task.isCancelled, let feeds else { return }
        if let stored { await rows.save(stored, to: feeds) }
        try? await feeds.save(
            rows.items.map { SocialRecord(id: $0.id, value: $0) }, as: .event, replacing: false,
            unlessSavedSince: asked)
    }
}

/// The end of a paged list: the next page comes by itself, a failure waits for Try Again. A list without rows says why
/// in their place.
struct PageFooter<Item: Identifiable & Sendable>: View {
    let rows: PagedRows<Item>
    let empty: LocalizedStringKey
    let symbol: String
    var message: LocalizedStringKey?
    var place = ListStatePlace.whole
    /// Whether the screen shows no row, when it hides some of those it has.
    var isEmpty: Bool?
    let load: (Bool) async -> Void

    var body: some View {
        if let error = rows.error, rows.items.isEmpty, rows.cursor == nil {
            FailureView(message: error) { await load(false) }.listState(place)
        } else if rows.items.isEmpty, rows.pages == 0, rows.error == nil {
            ProgressView().listState(place)
        } else if rows.error != nil || rows.cursor != nil || rows.pages == 0 {
            OlderPages(
                hasOlder: rows.cursor != nil, loading: rows.loading || rows.pages == 0, failure: rows.error,
                page: rows.cursor
            ) {
                await load(rows.error == nil || rows.retryMore)
            }
        } else if isEmpty ?? rows.items.isEmpty {
            EmptyList(title: empty, symbol: symbol, message: message, place: place)
        }
    }
}

extension SignedInAccount {
    /// Whether it may host the voice room of an event.
    var hostsVoice: Bool { startsVoiceRooms != false && navigation?.voiceEnabled != false }
}

struct EventDates: View {
    @Environment(\.timeZone) private var viewerZone
    @Environment(\.locale) private var locale
    let dates: EventTime
    let zone: String
    var state: EventState = .scheduled

    var body: some View {
        VStack(alignment: .leading, spacing: 3) {
            if state == .canceled { Label("Canceled", systemImage: "xmark.circle").foregroundStyle(.red) }
            if state == .unscheduled {
                Label("Date Poll Open", systemImage: "calendar.badge.clock")
            } else {
                dateLine(in: viewerZone)
                if let location = TimeZone(identifier: zone),
                    let name = location.nameWhenForeign(device: viewerZone)
                {
                    EmojiText(name).font(.caption).foregroundStyle(.secondary)
                    dateLine(in: location).foregroundStyle(.secondary)
                }
            }
        }
    }

    private func dateLine(in zone: TimeZone) -> some View {
        Text("\(dates.start(in: zone, locale: locale)) – \(dates.end(in: zone, locale: locale))").font(.subheadline)
    }
}

/// Times as text and not as a format of `Text`, which takes the time zone around it in place of its own. VoiceOver
/// reads a row as one text, made with the time zone around the row.
extension EventTime {
    func start(in zone: TimeZone, locale: Locale) -> String {
        start.formatted(
            Date.FormatStyle(locale: locale, timeZone: zone).year().month().day().hour().minute())
    }

    func end(in zone: TimeZone, locale: Locale) -> String {
        end.formatted(Date.FormatStyle(locale: locale, timeZone: zone).month().day().hour().minute())
    }
}

extension EventAnswer {
    var label: LocalizedStringKey {
        switch self {
        case .going: "Going"
        case .maybe: "Maybe"
        case .declined: "Declined"
        }
    }
}

extension EventVote {
    var label: LocalizedStringKey {
        switch self {
        case .yes: "Yes"
        case .maybe: "Maybe"
        case .no: "No"
        }
    }
}

extension EventPlace.Kind {
    var label: LocalizedStringKey {
        switch self {
        case .physical: "In Person"
        case .url: "Online"
        case .voice: "Voice Room"
        }
    }
}

extension EventAudience {
    var label: LocalizedStringKey {
        switch self {
        case .public: "Everyone on This Server"
        case .followers: "Followers"
        case .following: "Following"
        case .mutuals: "Mutuals"
        case .invited: "Invited Only"
        }
    }
}
