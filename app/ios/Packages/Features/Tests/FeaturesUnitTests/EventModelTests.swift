import Domain
import Foundation
import Testing

@testable import Features

@MainActor
struct EventModelTests {
    @Test func descriptionOpensOnlyDirectWebLinks() {
        var draft = EventDraft(schedule: .unchanged)
        draft.details = "Visit https://example.org/entry. Skip file:///tmp/x and https://trusted.org@other.org"
        let linked = draft.linkedDescription
        #expect(String(linked.characters) == draft.details)
        #expect(linked.runs.compactMap { $0.link?.absoluteString } == ["https://example.org/entry"])
    }

    /// The text says the time itself. A format of `Text` read the time of another zone to VoiceOver.
    @Test func anEventSaysItsTimeInTheZoneAskedFor() throws {
        let start = try Date("2027-01-11T12:00:00Z", strategy: .iso8601)
        let dates = EventTime(start: start)
        let locale = Locale(identifier: "en_GB")
        let lisbon = try #require(TimeZone(identifier: "Europe/Lisbon"))
        let tokyo = try #require(TimeZone(identifier: "Asia/Tokyo"))
        #expect(dates.start(in: lisbon, locale: locale).contains("12:00"))
        #expect(dates.end(in: lisbon, locale: locale).contains("13:00"))
        #expect(dates.start(in: tokyo, locale: locale).contains("21:00"))
        #expect(dates.end(in: tokyo, locale: locale).contains("22:00"))
    }

    @Test func fixedDatePollAndEditsHaveDifferentValidation() {
        let now = Date.now
        let period = EventTime(start: now.addingTimeInterval(10000))
        var draft = EventDraft(schedule: .fixed(period))
        #expect(!draft.isValid(editing: false))
        draft.title = "Book Club"
        #expect(draft.isValid(editing: false))
        draft.schedule = .poll([period, period])
        #expect(!draft.isValid(editing: false))
        draft.schedule = .poll([period])
        #expect(draft.isValid(editing: false))
        #expect(!draft.isValid(editing: true))
        draft.schedule = .unchanged
        #expect(!draft.isValid(editing: false))
        #expect(draft.isValid(editing: true))
        var web = EventPlace(.url)
        web.name = "Watch"
        web.url = "file:///etc/hosts"
        draft.places = [web]
        #expect(!draft.isValid(editing: true))
        web.url = "https://example.org"
        draft.places = [web]
        #expect(draft.isValid(editing: true))
    }

    @Test func aRetryWithTheSameSettingsUsesTheSameKey() {
        var creation = EventCreation()
        var draft = EventDraft(schedule: .unchanged)
        let first = creation.key(for: draft)
        #expect(creation.key(for: draft) == first)
        draft.title = "Updated"
        #expect(creation.key(for: draft) != first)
    }

    @Test func remindersAllowDefaultsAndExplicitOptOut() {
        #expect(EventReminders().isValid)
        #expect(EventReminders(minutes: [], defaults: false).isValid)
        #expect(EventReminders(minutes: [5, 60, 10080], defaults: false).isValid)
        #expect(!EventReminders(minutes: [5, 5], defaults: false).isValid)
        #expect(!EventReminders(minutes: [10081], defaults: false).isValid)
        #expect(!EventReminders(minutes: [4], defaults: false).isValid)
    }

    @Test func anotherReminderIsOfferedUntilThereAreThree() throws {
        var reminders = EventReminders(minutes: [], defaults: false)
        for count in 1...3 {
            let next = try #require(reminders.next)
            reminders.minutes.append(next)
            #expect(reminders.minutes.count == count && reminders.isValid)
        }
        #expect(reminders.next == nil)
        let custom = EventReminders(minutes: [97, 1440], defaults: false)
        #expect(custom.isValid)
        #expect(!custom.minutes.contains(try #require(custom.next)))
    }

    @Test func eachListOfEventsAsksForItsOwn() {
        #expect(EventScope.upcoming.query(for: "me") == EventQuery())
        #expect(EventScope.past.query(for: "me") == EventQuery(ended: true))
        #expect(EventScope.organizing.query(for: "me") == EventQuery(organizer: "me"))
    }

    /// The store has one list for each of the reader's, which another account's would take the place of.
    @Test func onlyTheReadersOwnEventsAreKept() {
        #expect(OrganizedEventsScreen.records(own: true, ended: false) == .ownEvents)
        #expect(OrganizedEventsScreen.records(own: true, ended: true) == .ownPastEvents)
        #expect(OrganizedEventsScreen.records(own: false, ended: false) == nil)
        #expect(OrganizedEventsScreen.records(own: false, ended: true) == nil)
    }

    @Test func aBoardReplyIsScopedToTheEvent() {
        let writer = SignedInAccount(
            origin: URL(string: "https://example.org")!, accountID: "a", username: "a", displayName: "A")
        let author = Account(id: "b", displayName: [], handle: "@b", avatar: nil)
        var post = Post(id: "post", accountID: "b", visibility: .direct, createdAt: .now, content: [])
        post.eventID = "event"
        let draft = PostComposer.newDraft(replyingTo: .init(id: post.id, post: post, author: author), as: writer)
        #expect(draft.eventID == "event")
        #expect(draft.replyTo == post.id)
        #expect(!draft.isNewMessage)
        #expect(draft.text == "@b ")
    }

    @Test func whatWasDeletedDuringARefreshStaysOut() async {
        let rows = PagedRows<Account>()
        await rows.load { _ in ItemsPage(["a", "b"].map(StubSocial.person), cursor: nil) }
        await rows.load { _ in
            rows.remove("a")
            return ItemsPage(["a", "b"].map(StubSocial.person), cursor: nil)
        }
        #expect(rows.items.map(\.id) == ["b"])
        // A later request asks anew.
        await rows.load { _ in ItemsPage(["a", "b"].map(StubSocial.person), cursor: nil) }
        #expect(rows.items.map(\.id) == ["a", "b"])
    }

    @Test func paginationFollowsAnEmptyFilteredPageAndIgnoresRepeatedCursors() async {
        let rows = PagedRows<Account>()
        await rows.load { _ in ItemsPage([], cursor: "more") }
        #expect(rows.cursor == "more")
        let user = Account(id: "b", displayName: [], handle: "@b", avatar: nil)
        await rows.load(more: true) { cursor in
            #expect(cursor == "more")
            return ItemsPage([user, user], cursor: "more")
        }
        #expect(rows.items == [user])
        #expect(rows.cursor == nil)
    }

    @Test func anEditIsSentAsTheDifferenceToTheEventItOpenedWith() throws {
        let author = Account(id: "b", displayName: [], handle: "@b", avatar: nil)
        var settings = EventDraft(schedule: .unchanged)
        settings.title = "Book Club"
        let period = EventTime(start: .now.addingTimeInterval(10000))
        var event = EventInfo(id: "event", settings: settings, organizer: author, dates: period, state: .scheduled)
        event.coorganizerAccess = true
        let original = EventForm(event: event)
        var form = original
        #expect(form == original)
        form.draft.title = "Reading Club"
        #expect(form != original && form.isValid)
        var edited = settings
        edited.title = "Reading Club"
        #expect(form.mutation == .edit(edited, base: settings, organizer: false))
        #expect(EventForm().mutation == nil)
    }

    @Test func removingADateKeepsTheOthersInTheirRows() {
        var form = EventForm()
        form.polling = true
        form.addDate()
        form.addDate()
        let rows = form.dates
        form.dates.removeAll { $0.id == rows[1].id }
        #expect(form.dates == [rows[0], rows[2]])
        #expect(form.submission.schedule == .poll([rows[0].dates, rows[2].dates]))
    }

    /// 2030-06-01 09:00 in Tokyo, where the clocks are 13 hours ahead of those in New York.
    private var morning: Date { Date(timeIntervalSince1970: 1_906_502_400) }
    private let ahead: TimeInterval = 13 * 3600

    @Test func aNewEventIsInTheZoneOfTheAccountAndKeepsItsClockTimesInAnother() throws {
        let tokyo = try #require(TimeZone(identifier: "Asia/Tokyo"))
        var form = EventForm(zone: tokyo, now: morning.addingTimeInterval(-86400))
        #expect(form.draft.zone == "Asia/Tokyo")
        form.addDate()
        let before = form.dates.map(\.dates)
        #expect(before.first?.start == morning)
        form.move(to: "America/New_York")
        #expect(form.draft.zone == "America/New_York")
        #expect(
            form.dates.map(\.dates)
                == before.map {
                    EventTime(start: $0.start.addingTimeInterval(ahead), end: $0.end.addingTimeInterval(ahead))
                })
        form.move(to: "Asia/Tokyo")
        #expect(form.dates.map(\.dates) == before)
    }

    @Test func anotherZoneLeavesTheMomentsOfAnEventThatWereNotChanged() {
        var settings = EventDraft(schedule: .unchanged)
        settings.zone = "Asia/Tokyo"
        let event = EventInfo(
            id: "event", settings: settings, organizer: Account(id: "b", displayName: [], handle: "@b", avatar: nil),
            dates: EventTime(start: morning), state: .scheduled)
        var form = EventForm(event: event)
        form.move(to: "America/New_York")
        #expect(form.dates.map(\.dates) == [event.dates])
        let end = event.dates.end.addingTimeInterval(3600)
        form.dates[0].dates.end = end
        form.move(to: "Asia/Tokyo")
        #expect(form.dates[0].dates.start == event.dates.start)
        #expect(form.dates[0].dates.end == end.addingTimeInterval(-ahead))
    }

    @Test func theEndMovesWithTheStart() {
        var dates = EventTime(start: morning, end: morning.addingTimeInterval(7200))
        dates.move(to: morning.addingTimeInterval(600))
        #expect(dates.end == morning.addingTimeInterval(7800))
    }

    @Test func aPlaceNeedsNoAddress() {
        var place = EventPlace(.physical)
        #expect(!place.isValid)
        place.name = "Park"
        #expect(place.isValid)
        place.address = String(repeating: "a", count: 501)
        #expect(!place.isValid)
    }

    @Test func anEmptyCapacityIsNoLimit() {
        var form = EventForm()
        #expect(form.limit == nil)
        form.limit = 10
        #expect(form.submission.capacity == 10)
        form.limit = nil
        #expect(form.submission.capacity == 0)
    }

    @Test func aVoiceRoomIsAwaitedOnlyBetweenTheStartAndTheEndOfTheEvent() {
        let event = running
        let start = event.dates.start
        #expect(!event.opensRoom(at: start.addingTimeInterval(-1)))
        #expect(event.opensRoom(at: start))
        #expect(!event.opensRoom(at: event.dates.end))
        var changed = event
        changed.settings.places[0].roomID = "room"
        #expect(!changed.opensRoom(at: start))
        changed.settings.places[0].roomID = nil
        changed.settings.places[0].roomUnavailable = "disabled"
        #expect(!changed.opensRoom(at: start))
        changed.settings.places = []
        #expect(!changed.opensRoom(at: start))
        let canceled = EventInfo(
            id: event.id, settings: event.settings, organizer: event.organizer, dates: event.dates, state: .canceled)
        #expect(!canceled.opensRoom(at: start))
    }

    @Test func anEventIsReadAgainUntilItsVoiceRoomIsThere() async throws {
        let waiting = running
        var opened = waiting
        opened.settings.places[0].roomID = "room"
        let service = StubEvents()
        service.result = .success(waiting)
        let detail = EventDetail(id: "event", client: service)
        await detail.refresh()
        let following = Task { await detail.followRoom(every: .zero) }
        #expect(await eventually { service.reads > 2 })
        service.result = .success(opened)
        #expect(await eventually { detail.event == opened })
        let reads = service.reads
        try await Task.sleep(for: .milliseconds(30))
        #expect(detail.event == opened && service.reads == reads)
        following.cancel()
        await following.value
    }

    /// An event with a voice place that has started, and whose room is not there yet.
    private var running: EventInfo {
        var settings = EventDraft(schedule: .unchanged)
        settings.places = [EventPlace(.voice)]
        return EventInfo(
            id: "event", settings: settings, organizer: Account(id: "b", displayName: [], handle: "@b", avatar: nil),
            dates: EventTime(start: .now.addingTimeInterval(-60)), state: .scheduled)
    }

    @Test func onlyPeopleWhoMayComeAwaitApproval() {
        let account = Account(id: "b", displayName: [], handle: "@b", avatar: nil)
        #expect(EventPerson(account, answer: .going).awaitsApproval)
        #expect(EventPerson(account, answer: .maybe).awaitsApproval)
        #expect(!EventPerson(account, answer: .declined).awaitsApproval)
        #expect(!EventPerson(account, answer: .going, approved: true).awaitsApproval)
        #expect(!EventPerson(account, answer: .going, organizes: true).awaitsApproval)
    }

    @Test func aFailedSearchForPeopleIsRunAgainWithTheSameText() async {
        let user = Account(id: "b", displayName: [], handle: "@b", avatar: nil)
        let search = PeopleSearch()
        search.text = " bob "
        let first = search.request
        await search.run(after: .zero) { _ in throw TimelineLoadError.unreachable }
        #expect(search.error != nil && search.answered.isEmpty)
        search.retry()
        #expect(search.request != first)
        await search.run(after: .zero) { term in
            #expect(term == "bob")
            return [user]
        }
        #expect(search.error == nil && search.results == [user] && search.answered == "bob")
    }

    private var meeting: EventInfo {
        let author = Account(id: "b", displayName: [], handle: "@b", avatar: nil)
        let period = EventTime(start: .now.addingTimeInterval(10000))
        return EventInfo(
            id: "event", settings: EventDraft(schedule: .unchanged), organizer: author, dates: period,
            state: .scheduled)
    }

    @Test func aStoredEventShowsWithoutTheServerAndAnswersAreStored() async throws {
        let feeds = StubEventStore(meeting)
        let service = StubEvents()
        let detail = EventDetail(id: "event", client: service, feeds: feeds)
        await detail.follow()
        #expect(detail.event == feeds.stored && detail.event != nil)
        #expect(detail.error != nil)
        var answered = try #require(detail.event)
        answered.answer = .going
        service.result = .success(answered)
        try await detail.perform(.answer(.going))
        #expect(detail.event == answered && detail.error == nil)
        #expect(feeds.stored == answered)
    }

    @Test func anEventThatIsGoneLeavesTheStore() async {
        let feeds = StubEventStore(meeting)
        let service = StubEvents()
        service.result = .failure(.notFound)
        let detail = EventDetail(id: "event", client: service, feeds: feeds)
        await detail.refresh()
        #expect(detail.event == nil && detail.error != nil && feeds.stored == nil)
    }

    @Test func theScreensOfAnEventAreRestored() {
        let reader = ReaderContext(origin: URL(string: "https://example.org")!, accountID: "a")
        var paths = SocialPaths()
        paths[reader, .events] = [
            .event("event"), .eventPart("event", .dates), .eventPart("event", .ballots("one")),
            .organizedEvents("b", ended: true), .organizedEvents("b", ended: false),
        ]
        #expect(SocialPaths(rawValue: paths.rawValue) == paths)
    }
}

@MainActor
private final class StubEvents: EventService {
    var result: Result<EventInfo, TimelineLoadError> = .failure(.unreachable)

    private(set) var reads = 0

    @MainActor func event(_ id: String) async throws -> EventInfo {
        reads += 1
        return try result.get()
    }
    @MainActor func changeEvent(_ id: String, _ action: EventMutation, key: String) async throws -> EventInfo? {
        try result.get()
    }

    private nonisolated func unused<Value>() throws -> Value { throw TimelineLoadError.invalidAnswer }

    func events(organizer: String?, ended: Bool, cursor: String?) async throws -> ItemsPage<EventInfo> { try unused() }
    func createEvent(_ draft: EventDraft, key: String) async throws -> EventInfo { try unused() }
    func calendarFile(_ id: String) async throws -> Data { try unused() }
    func eventPeople(_ id: String, list: EventPeople, cursor: String?) async throws -> ItemsPage<EventPerson> {
        try unused()
    }
    func candidates(_ id: String) async throws -> [EventCandidate] { try unused() }
    func board(_ id: String, cursor: String?) async throws -> PostPage { try unused() }
    func reminders(_ value: EventReminders?) async throws -> EventReminders { try unused() }
    func searchInvitees(_ text: String) async throws -> [Account] { try unused() }
}

/// Holds one event. Its observation ends after the first value.
@MainActor
private final class StubEventStore: SocialFeeds {
    var stored: EventInfo?

    init(_ event: EventInfo) { stored = event }

    nonisolated func records<Value: Codable & Equatable & Sendable>(
        _ kind: SocialRecordKind, id: String?, as type: Value.Type
    ) -> AsyncThrowingStream<[SocialRecord<Value>], any Error> {
        AsyncThrowingStream { continuation in
            Task { @MainActor in
                if let value = stored as? Value { continuation.yield([SocialRecord(id: "event", value: value)]) }
                continuation.finish()
            }
        }
    }

    @MainActor func save<Value: Codable & Equatable & Sendable>(
        _ records: [SocialRecord<Value>], as kind: SocialRecordKind, replacing: Bool, unlessSavedSince start: Date
    ) async throws { stored = records.first?.value as? EventInfo }
    @MainActor func forget(_ kind: SocialRecordKind, id: String) async throws { stored = nil }

    func refreshes(for target: SocialRefresh) async -> AsyncStream<Void> { AsyncStream { $0.finish() } }
    nonisolated func observe(_ feed: SocialFeed) -> AsyncThrowingStream<SocialPage, any Error> {
        AsyncThrowingStream { $0.finish() }
    }
    nonisolated func observe(post id: String) -> AsyncThrowingStream<TimelineItem?, any Error> {
        AsyncThrowingStream { $0.finish() }
    }
    nonisolated func observeDisplayStates() -> AsyncThrowingStream<[String: PostDisplayState], any Error> {
        AsyncThrowingStream { $0.finish() }
    }
    func saveDisplayState(_ state: PostDisplayState, of postID: String) async throws {}
    func load(_ feed: SocialFeed, cursor: String?, pages: Int) async throws -> Int { 0 }
    func account(_ id: String) async -> Account? { nil }
    func remove(_ id: String, from feed: SocialFeed) async throws {}
    func markRead(_ id: String) async throws -> Conversation { throw TimelineLoadError.invalidAnswer }
    func hide(_ id: String) async throws {}
}
