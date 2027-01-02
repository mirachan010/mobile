import API
import Domain
import Foundation
import HTTPTypes
import OpenAPIRuntime
import Testing

/// What is asked of the server for the lengths of time, the addresses, the boosts of a profile, a shared post and the
/// reader's own place in a list.
struct PostOptionRequestTests {
    private static let origin = URL(string: "https://example.org")!

    private static func reply(_ status: HTTPResponse.Status, _ json: String) -> (HTTPResponse, HTTPBody?) {
        var fields = HTTPFields()
        fields[.contentType] = status.code < 400 ? "application/json" : "application/problem+json"
        fields[.eTag] = #""1""#
        return (HTTPResponse(status: status, headerFields: fields), HTTPBody(Data(json.utf8)))
    }

    /// A client of a server that answers each operation with what `answers` has, and the others with a 404.
    private func client(_ answers: [String: (HTTPResponse.Status, String)]) -> (APIClient, StubTransport) {
        let transport = StubTransport(answering: { sent in
            guard let (status, json) = answers[sent.operationID] else {
                return Self.reply(.notFound, ThreadRequestTests.problem(404))
            }
            return Self.reply(status, json)
        })
        return (APIClient(origin: Self.origin, transport: transport), transport)
    }

    private func query(_ sent: StubTransport.Sent?) -> [String: String] {
        let items = sent?.request.path.flatMap { URLComponents(string: $0)?.queryItems } ?? []
        return Dictionary(items.map { ($0.name, $0.value ?? "") }) { $1 }
    }

    private func key(_ sent: StubTransport.Sent) throws -> String? {
        sent.request.headerFields[try #require(HTTPField.Name("Idempotency-Key"))]
    }

    private static let draft = """
        {"id":"draft","created_at":"2026-04-01T00:00:00Z","updated_at":"2026-04-01T00:00:01Z","text":"Tea?",
        "spoiler_text":"","sensitive":false,"visibility":"public","media":[],
        "poll":{"options":["Yes","No"],"expires_in":97200,"multiple":true}}
        """

    // MARK: Lengths of time (#357)

    @Test func aPollOfAnyLengthIsSentWithAPostADraftAndOnABoard() async throws {
        let (client, transport) = client([:])
        var draft = PostDraft()
        draft.text = "Tea?"
        var poll = DraftPollSettings()
        poll.options = ["Yes", "No"]
        poll.minutes = 1627
        draft.poll = poll
        _ = try? await client.createStatus(draft, mediaIDs: [], key: "key")
        _ = try? await client.saveDraftVersion(draft, mediaIDs: [], key: "key")
        draft.eventID = "event"
        _ = try? await client.postToBoard("event", draft: draft, mediaIDs: [], key: "key")
        #expect(transport.sent.map(\.operationID) == ["createStatus", "createDraft", "postToEventBoard"])
        let polls = transport.sent.map { $0.json["poll"] as? [String: Any] }
        #expect(polls.map { $0?["expires_in"] as? Int } == [97620, 97620, 97620])
        #expect(polls.map { $0?["options"] as? [String] } == Array(repeating: ["Yes", "No"], count: 3))
    }

    @Test func aDraftShowsTheTimeThatItsPollHasOnTheServer() async throws {
        let (client, _) = client(["getDraft": (.ok, Self.draft)])
        let poll = try #require(try await client.serverDraft("draft").draft.poll)
        #expect(poll.minutes == 1620 && poll.multiple)
        #expect(DurationChoices.poll.offered(with: poll.minutes).contains(1620))
    }

    @Test func remindersOfAnyTimeAreSent() async throws {
        let (client, transport) = client([
            "updateEventReminders": (.ok, #"{"minutes_before":[10080,97,5],"defaults":false}"#)
        ])
        let sent = EventReminders(minutes: [10080, 97, 5], defaults: false)
        #expect(sent.isValid)
        let kept = try await client.reminders(sent)
        #expect(transport.sent.map(\.operationID) == ["updateEventReminders"])
        #expect((transport.sent.first?.json["minutes_before"] as? [Int]).map(Set.init) == [10080, 97, 5])
        #expect(kept.minutes == [10080, 97, 5] && !kept.defaults)
    }

    // MARK: Addresses (#358)

    private func status() throws -> String {
        String(decoding: try SharedFixture.data("thread/status.json"), as: UTF8.self)
    }

    private func profile() throws -> String {
        let json = try JSONSerialization.jsonObject(with: SharedFixture.data("thread/status.json"))
        let account = try #require((json as? [String: Any])?["account"])
        return String(decoding: try JSONSerialization.data(withJSONObject: account), as: UTF8.self)
    }

    @Test func aPostOfThisServerIsReadByTheIDInItsAddress() async throws {
        let (client, transport) = client(["getStatus": (.ok, try status())])
        let page = try await client.page(.address("https://example.org/@carol/status/\(ThreadRequestTests.id)"))
        #expect(page.entries.map(\.id) == [ThreadRequestTests.id])
        #expect(transport.sent.map(\.operationID) == ["getStatus"])
        #expect(transport.sent.first?.request.path?.hasSuffix("/statuses/\(ThreadRequestTests.id)") == true)
    }

    @Test func aPostOfAnotherServerIsLookedUpByItsSecureAddress() async throws {
        let (client, transport) = client(["lookupStatus": (.ok, try status())])
        let page = try await client.page(.address("http://far.example/@yuki/1"))
        #expect(page.entries.map(\.id) == [ThreadRequestTests.id])
        guard case .post = page.entries.first else {
            Issue.record("No post")
            return
        }
        #expect(transport.sent.map(\.operationID) == ["lookupStatus"])
        #expect(query(transport.sent.first) == ["uri": "https://far.example/@yuki/1"])
    }

    @Test func anAddressWithoutAPostIsThatOfAnAccount() async throws {
        let (client, transport) = client(["lookupAccount": (.ok, try profile())])
        for (address, operations) in [
            ("https://far.example/users/yuki", ["lookupStatus", "lookupAccount"]),
            ("https://far.example/@yuki", ["lookupAccount"]),
        ] {
            let before = transport.sent.count
            let page = try await client.page(.address(address))
            guard case .account = page.entries.first, page.entries.count == 1 else {
                Issue.record("No account at \(address)")
                continue
            }
            #expect(transport.sent.dropFirst(before).map(\.operationID) == operations)
        }
    }

    /// The screen says that there is no such post when the list is empty, and what went wrong when reading it throws.
    @Test func noSuchPostIsToldFromAServerThatDoesNotAnswer() async throws {
        let address = SocialFeed.address("https://far.example/@yuki/1")
        let (empty, _) = client([:])
        #expect(try await empty.page(address).entries.isEmpty)
        let offline = APIClient(
            origin: Self.origin, transport: StubTransport(failingWith: URLError(.notConnectedToInternet)))
        await #expect(throws: (any Error).self) { _ = try await offline.page(address) }
        let (busy, transport) = client([
            "lookupStatus": (.tooManyRequests, ThreadRequestTests.problem(429)),
            "lookupAccount": (.ok, try profile()),
        ])
        #expect(await ThreadRequestTests.error { _ = try await busy.page(address) } != nil)
        #expect(transport.sent.map(\.operationID) == ["lookupStatus"])
    }

    // MARK: Profiles (#358)

    @Test func boostsAreLeftOutOnlyWhenAskedFor() async throws {
        let (client, transport) = client(["listAccountStatuses": (.ok, #"{"items":[]}"#)])
        for scope in [ProfileScope.posts, .replies, .media, .links] {
            #expect(scope.hasBoosts)
            for boosts in [true, false] {
                let before = transport.sent.count
                _ = try await client.page(.accountPosts("author", scope, boosts: boosts), cursor: "older")
                let asked = transport.sent.dropFirst(before).map(query)
                #expect(asked.map { $0["exclude_boosts"] } == [boosts ? nil : "true"])
            }
        }
    }

    @Test(arguments: [true, false]) func theEventsOfAnAccountAreAskedForByTheirOrganizer(_ ended: Bool) async throws {
        let (client, transport) = client(["listEvents": (.ok, #"{"items":[]}"#)])
        _ = try await client.events(organizer: "author", ended: ended, cursor: "older")
        let asked = query(transport.sent.first)
        #expect(asked["organizer_id"] == "author" && asked["cursor"] == "older")
        #expect((asked["ended"] == "true") == ended)
    }

    // MARK: Shared posts (#359)

    private var shared: PostDraft {
        var draft = PostDraft()
        draft.text = "Tea?"
        draft.visibility = .public
        draft.language = "en"
        var poll = DraftPollSettings()
        poll.options = ["Yes", "No"]
        poll.minutes = 97
        draft.poll = poll
        draft.setRule(PostRule(automatic: .followers, manual: .everyone), for: .reply)
        draft.setRule(PostRule(automatic: .nobody), for: .quote)
        return draft
    }

    private func expectWhole(_ json: [String: Any]) {
        #expect(json["text"] as? String == "Tea?")
        #expect((json["poll"] as? [String: Any])?["expires_in"] as? Int == 97 * 60)
        let rules = json["interaction_policy"] as? [String: [String: String]]
        #expect(
            rules == ["reply": ["automatic": "followers", "manual": "everyone"], "quote": ["automatic": "nobody"]])
    }

    @Test func aSharedPostIsSentWithItsPollAndItsRules() async throws {
        let (client, transport) = client(["createStatus": (.created, try status())])
        _ = try await client.deliver(shared, mediaIDs: [], key: "key") { _ in Issue.record("A post is no draft") }
        #expect(transport.sent.map(\.operationID) == ["createStatus"])
        #expect(try transport.sent.map(key) == ["key"])
        expectWhole(try #require(transport.sent.first).json)
    }

    @Test func aSharedDraftIsSavedAndNotPosted() async throws {
        let (client, transport) = client(["createDraft": (.created, Self.draft)])
        var draft = shared
        draft.delivery = .save
        let ids = Recorded()
        _ = try await client.deliver(draft, mediaIDs: [], key: "key") { ids.append($0) }
        #expect(transport.sent.map(\.operationID) == ["createDraft"])
        #expect(try transport.sent.map(key) == ["key.draft"])
        #expect(ids.values == ["draft"])
        expectWhole(try #require(transport.sent.first).json)
    }

    @Test func aScheduledShareIsADraftThatGetsItsTime() async throws {
        let (client, transport) = client([
            "createDraft": (.created, Self.draft), "scheduleDraft": (.ok, Self.draft),
        ])
        let time = Date(timeIntervalSince1970: 1_906_502_400)
        var draft = shared
        draft.delivery = .schedule(time)
        _ = try await client.deliver(draft, mediaIDs: [], key: "key")
        #expect(transport.sent.map(\.operationID) == ["createDraft", "scheduleDraft"])
        #expect(try transport.sent.map(key) == ["key.draft", "key"])
        #expect(transport.sent.last?.request.path?.hasSuffix("/drafts/draft/schedule") == true)
        let sent = try #require(transport.sent.last?.json["publish_at"] as? String)
        #expect(try Date(sent, strategy: .iso8601) == time)
    }

    /// The draft is known before its time is refused, so that whoever goes on makes no second one; and a repeat of the
    /// whole has the same keys, by which the server tells it.
    @Test func aRefusedTimeLeavesOneDraftThatIsKnown() async throws {
        let (client, transport) = client([
            "createDraft": (.created, Self.draft),
            "scheduleDraft": (.unprocessableContent, ThreadRequestTests.problem(422)),
        ])
        var draft = shared
        draft.delivery = .schedule(.now.addingTimeInterval(60))
        let ids = Recorded()
        for _ in 0..<2 {
            await #expect(throws: TimelineLoadError.problem(title: "Problem", status: 422)) {
                _ = try await client.deliver(draft, mediaIDs: [], key: "key") { ids.append($0) }
            }
        }
        #expect(ids.values == ["draft", "draft"])
        #expect(try transport.sent.map(key) == ["key.draft", "key", "key.draft", "key"])
    }

    // MARK: Lists (#363)

    @Test func onlyARefusalOfSomeoneNotFollowedIsTold() async throws {
        func error(_ type: String, _ status: HTTPResponse.Status, add: Bool = true) async -> (any Error)? {
            let json = #"{"type":"/api/v1/problems/\#(type)","title":"Follow first","status":\#(status.code)}"#
            let (client, transport) = client(["addListAccount": (status, json), "removeListAccount": (status, json)])
            do {
                try await client.updateCommunity(.member(list: "list", account: "me", add: add), key: "key")
                return nil
            } catch {
                #expect(transport.sent.first?.request.path?.hasSuffix("/lists/list/accounts/me") == true)
                return error
            }
        }
        #expect(
            await error("not-followed", .unprocessableContent) as? NotFollowed == NotFollowed(title: "Follow first"))
        let full = await error("too-many-list-members", .unprocessableContent)
        #expect(full as? TimelineLoadError == .problem(title: "Follow first", status: 422))
        #expect(await error("not-followed", .unprocessableContent, add: false) is TimelineLoadError)
        #expect(await error("not-followed", .notFound) is TimelineLoadError)
    }
}

/// What a callback was told, in order.
private final class Recorded: @unchecked Sendable {
    private let lock = NSLock()
    private var stored: [String] = []
    var values: [String] { lock.withLock { stored } }
    func append(_ value: String) { lock.withLock { stored.append(value) } }
}
