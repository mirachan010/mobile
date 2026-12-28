import Domain
import Foundation
import GeneratedAPI
import HTTPTypes
import OpenAPIRuntime
import Synchronization
import Testing

@testable import API

/// The app reads the answers of a server older and newer than itself (ADR-0003 §4): every kind that the API document has
/// for the operations of the apps, as shared/fixtures/server-versions makes them.
struct ServerVersionTests {
    /// Answers each operation with the sample of its kind, and remembers the kinds.
    private final class Server: ClientTransport, @unchecked Sendable {
        let operations: [String: [String: Any]]
        private let answers: [String: Any]
        private let lock = NSLock()
        private var kinds: Set<String> = []

        init(_ version: String) throws {
            func read(_ name: String) throws -> [String: Any] {
                let data = try SharedFixture.data("server-versions/\(name).json")
                return try #require(JSONSerialization.jsonObject(with: data) as? [String: Any])
            }
            operations = try #require(read("operations") as? [String: [String: Any]])
            answers = try read(version)
        }

        var known: Set<String> { Set(operations.values.compactMap { $0["answer"] as? String }) }
        var answered: Set<String> { lock.withLock { kinds } }

        func send(_ request: HTTPRequest, body: HTTPBody?, baseURL: URL, operationID: String) async throws
            -> (HTTPResponse, HTTPBody?)
        {
            guard let operation = operations[operationID], let kind = operation["answer"] as? String,
                let status = operation["status"] as? Int
            else { return (HTTPResponse(status: .noContent), nil) }
            var answer = answers[kind]
            // The page after the first is the last.
            if request.path?.contains("cursor=") == true, var page = answer as? [String: Any] {
                page["next_cursor"] = nil
                answer = page
            }
            lock.withLock { _ = kinds.insert(kind) }
            var fields = HTTPFields()
            fields[.contentType] = "application/json"
            fields[.eTag] = "\"1\""
            let data = try JSONSerialization.data(withJSONObject: try #require(answer))
            return (HTTPResponse(status: .init(code: status), headerFields: fields), HTTPBody(data))
        }
    }

    private static let id = "01890a5d-ac96-774b-bcce-b30209990001"

    /// Everything the app asks a server for, once for each kind of answer at the least.
    private static let requests: [(String, @Sendable (APIClient) async throws -> Void)] = [
        ("the server", { _ = try await $0.instance() }),
        ("the profile of the server", { _ = try await $0.serverProfile() }),
        ("the account", { _ = try await $0.signedInAccount() }),
        ("the own profile", { _ = try await $0.profile(nil) }),
        ("a profile", { _ = try await $0.profile(id) }),
        (
            "editing the profile",
            {
                var changes = ProfileDraft()
                changes.name = "New"
                _ = try await $0.editProfile(ProfileDraft(), changes: changes)
            }
        ),
        ("the home timeline", { _ = try await $0.page(of: .home) }),
        ("the local timeline", { _ = try await $0.page(of: .local) }),
        ("a post", { _ = try await $0.post(id: id) }),
        ("a thread", { _ = try await $0.context(of: id) }),
        // A post on the board of an event has no preview, and the text of an article is read as an article.
        ("a preview", { do { _ = try await $0.preview(id) } catch TimelineLoadError.notFound {} }),
        (
            "the source of a post",
            { client in
                let post = try #require(try await client.post(id: id).posts.first)
                if post.article == nil {
                    _ = try await client.source(id)
                } else {
                    _ = try await client.articleSource(post)
                }
            }
        ),
        ("the history", { _ = try await $0.details(id, request: .history, cursor: nil) }),
        ("a translation", { _ = try await $0.details(id, request: .translation("en"), cursor: nil) }),
        ("who reacted", { _ = try await $0.details(id, request: .reactions, cursor: nil) }),
        ("the quotes", { _ = try await $0.details(id, request: .quotes, cursor: nil) }),
        ("found accounts", { _ = try await $0.page(.accounts("a")) }),
        ("found tags", { _ = try await $0.page(.tags("a")) }),
        ("found posts", { _ = try await $0.page(.posts("a")) }),
        ("the posts of an account", { _ = try await $0.page(.accountPosts(id)) }),
        ("followers", { _ = try await $0.page(.followers(id)) }),
        ("blocks", { _ = try await $0.page(.blocks) }),
        ("mutes", { _ = try await $0.page(.mutes) }),
        ("conversations", { _ = try await $0.page(.conversations) }),
        ("a conversation", { _ = try await $0.conversation(id, markRead: true) }),
        ("suggested accounts", { _ = try await $0.suggestedAccounts() }),
        ("the tags of a profile", { _ = try await $0.featuredTags(id) }),
        ("relationships", { _ = try await $0.relationships([id]) }),
        ("following", { _ = try await $0.changeRelationship(id, action: .follow) }),
        ("notifications", { _ = try await $0.notifications() }),
        ("a notification", { _ = try await $0.notification(id) }),
        ("what is unread", { _ = try await $0.notificationMarker() }),
        ("held back notifications", { _ = try await $0.requests(.notifications, cursor: nil) }),
        ("how many are held back", { _ = try await $0.notificationRequestSummary() }),
        ("those of one account", { _ = try await $0.notificationRequest(id) }),
        ("the notifications of one", { _ = try await $0.requestedNotifications(id, cursor: nil) }),
        ("requests to interact", { _ = try await $0.requests(.interaction(nil), cursor: nil) }),
        ("answering one", { try await $0.updateCommunity(.request(.interaction(nil), id, accept: true), key: "k") }),
        ("lists", { _ = try await $0.lists() }),
        ("a list", { _ = try await $0.listInfo(id) }),
        ("followed tags", { _ = try await $0.followedTags() }),
        ("a tag", { _ = try await $0.tagInfo("a") }),
        ("filters", { _ = try await $0.filters() }),
        (
            "a new filter",
            {
                var rule = KeywordRule()
                rule.title = "a"
                rule.words = [.init(text: "a")]
                try await $0.updateCommunity(.saveFilter(rule), key: "k")
            }
        ),
        ("announcements", { _ = try await $0.announcements() }),
        ("earlier announcements", { _ = try await $0.announcementHistory(cursor: nil) }),
        ("an announcement", { _ = try await $0.announcement(id) }),
        ("reports", { _ = try await $0.reports(cursor: nil) }),
        (
            "a report",
            {
                let account = Account(id: id, displayName: [], handle: "@a", avatar: nil)
                try await $0.report(ReportDraft(.person(account)), key: "k")
            }
        ),
        ("decisions of the moderators", { _ = try await $0.moderation(cursor: nil) }),
        ("an appeal", { _ = try await $0.appealAction(id, text: "a", key: "k") }),
        ("the appeal of a refusal", { _ = try await $0.hookAppeal(id) }),
        ("preferences", { _ = try await $0.preferences() }),
        ("what a new post starts with", { _ = try await $0.postingDefaults() }),
        ("emoji", { _ = try await $0.composerEmojis() }),
        ("own emoji", { _ = try await $0.ownEmojis(cursor: nil) }),
        ("hiding an own emoji", { _ = try await $0.updateEmoji(id, .visibleInPicker(false)) }),
        ("withdrawing a request of emoji", { _ = try await $0.withdrawEmojiRequest(id) }),
        ("requests of emoji", { _ = try await $0.emojiRequests(cursor: nil) }),
        ("how notifications come", { _ = try await $0.notificationDelivery() }),
        ("whose notifications come", { _ = try await $0.notificationRules() }),
        ("badges", { _ = try await $0.badges() }),
        ("a badge", { _ = try await $0.setBadge(id, displayed: true) }),
        ("whether listed as a supporter", { _ = try await $0.isListedAsSupporter() }),
        // What someone pays is not guessed from a state that the app does not know.
        ("the membership", { do { _ = try await $0.supporterStatus() } catch TimelineLoadError.invalidAnswer {} }),
        ("supporters", { _ = try await $0.supporters(cursor: nil) }),
        ("restricted servers", { _ = try await $0.domainRestrictions(cursor: nil) }),
        ("muted servers", { _ = try await $0.mutedDomains(cursor: nil) }),
        ("muting a server", { _ = try await $0.muteDomain("a.example") }),
        ("aliases", { _ = try await $0.aliases() }),
        ("how long posts are kept", { _ = try await $0.retention() }),
        ("the push subscription", { _ = try await $0.pushSubscription() }),
        ("drafts", { _ = try await $0.drafts(scheduled: nil, cursor: nil) }),
        ("how an article looks", { _ = try await $0.preview(PostDraft()) }),
        ("a draft", { _ = try await $0.serverDraft(id) }),
        ("a medium", { _ = try await $0.mediaPreview(id) }),
        ("events", { _ = try await $0.events(organizer: nil, ended: false, cursor: nil) }),
        ("an event", { _ = try await $0.event(id) }),
        ("who attends", { _ = try await $0.eventPeople(id, list: .attendees, cursor: nil) }),
        ("who is invited", { _ = try await $0.eventPeople(id, list: .invitations, cursor: nil) }),
        ("who voted", { _ = try await $0.eventPeople(id, list: .ballots(candidate: id, filter: nil), cursor: nil) }),
        ("dates", { _ = try await $0.candidates(id) }),
        ("reminders", { _ = try await $0.reminders(nil) }),
        ("a board", { _ = try await $0.board(id, cursor: nil) }),
        ("voting for a date", { _ = try await $0.changeEvent(id, .vote(id, .yes), key: "k") }),
        ("approving a guest", { _ = try await $0.changeEvent(id, .approval(id, enabled: true), key: "k") }),
        ("inviting a guest", { _ = try await $0.changeEvent(id, .invite(id), key: "k") }),
        ("rooms", { _ = try await $0.rooms(history: false, tag: "", cursor: nil) }),
        ("earlier rooms", { _ = try await $0.rooms(history: true, tag: "", cursor: nil) }),
        ("a room", { _ = try await $0.room(id) }),
        ("a summary of a room", { _ = try await $0.roomSummary(id) }),
        ("who is invited to a room", { _ = try await $0.invitations(id, cursor: nil) }),
        ("inviting to a room", { _ = try await $0.perform(.invite(id, speaker: true), in: id) }),
        ("entering a room", { _ = try await $0.joinRoom(id) }),
        ("staying in a room", { _ = try await $0.renewGrant(id, session: "s") }),
    ]

    @Test(arguments: ["oldest", "newer"]) func everyKindOfAnswerIsRead(version: String) async throws {
        let server = try Server(version)
        let client = APIClient(origin: URL(string: "https://my.example")!, transport: server)
        for (name, request) in Self.requests {
            await #expect(throws: Never.self, "\(name), of the \(version) server") { try await request(client) }
        }
        let unread = server.known.subtracting(server.answered).sorted()
        #expect(unread == [], "no request of this test is answered with these: add one that reads them")
    }

    /// What a newer server means by a value that the app does not know lets nobody in, and hides nothing else.
    @Test func anUnknownValueReadsAsTheNarrowestOne() async throws {
        let client = APIClient(origin: URL(string: "https://my.example")!, transport: try Server("newer"))
        let defaults = try await client.postingDefaults()
        #expect(defaults.visibility == .private && defaults.rules["reply"]?.automatic == .nobody)
        let event = try await client.event(Self.id)
        #expect(event.settings.audience == .invited && event.settings.writers == .organizer)
        let draft = try await client.serverDraft(Self.id).draft
        #expect(draft.visibility == .direct)
        #expect(draft.policyJSON.map { String(decoding: $0, as: UTF8.self) } == "{}")
        #expect(try await client.notificationRules().isEmpty)
    }

    /// A server of 0.1.0 knows one candidate in a signal, and refuses several.
    @Test func candidatesThatAreRefusedTogetherAreSentOneByOne() async throws {
        let refusals = Mutex(1)
        let transport = StubTransport {
            let refuses = refusals.withLock { left in
                defer { left -= 1 }
                return left > 0
            }
            guard refuses else { return (HTTPResponse(status: .noContent), nil) }
            var fields = HTTPFields()
            fields[.contentType] = "application/problem+json"
            let body = #"{"type":"about:blank","title":"Invalid","status":422}"#
            return (HTTPResponse(status: .unprocessableContent, headerFields: fields), HTTPBody(body))
        }
        let client = APIClient(origin: URL(string: "https://my.example")!, transport: transport)
        let signal = #"{"session":"a","to":"b","kind":"candidate","candidates":["1","2"]}"#
        try await client.signal(Self.id, json: signal, key: "k")
        #expect(transport.sent.count == 3)
    }
}
