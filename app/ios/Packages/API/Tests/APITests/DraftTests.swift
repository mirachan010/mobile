import API
import Domain
import Foundation
import HTTPTypes
import OpenAPIRuntime
import Testing

struct DraftTests {
    let origin = URL(string: "https://example.org")!

    @Test func onlyUnattachedMediaCanHaveTheirFocusChanged() async throws {
        let transport = StubTransport(failingWith: URLError(.notConnectedToInternet))
        let client = APIClient(origin: origin, transport: transport)
        var draft = PostDraft()
        draft.text = "Image"
        var saved = SavedMedia(id: "image", description: "Edited")
        saved.focus = AttachmentFocus()
        saved.focus?.x = 0.5
        draft.savedMedia = [saved]
        _ = try? await client.createStatus(draft, mediaIDs: [], key: "first")
        saved.fromPost = true
        draft.savedMedia = [saved]
        _ = try? await client.createStatus(draft, mediaIDs: [], key: "second")
        #expect(transport.sent.map(\.operationID) == ["updateMedia", "createStatus"])
        #expect(transport.sent.first?.request.path?.hasSuffix("/media/image") == true)
    }

    /// A file is uploaded before its point is chosen, or with it: either way the server has to hear of it.
    @Test func theFocalPointOfANewFileIsSentWithThePost() async throws {
        let transport = ThreadRequestTests.answer(.ok, body: #"{"id":"uploaded","kind":"image","description":""}"#)
        let client = APIClient(origin: origin, transport: transport)
        var media = DraftMedia(id: "file", name: "photo.jpg", mimeType: "image/jpeg")
        media.focus = AttachmentFocus(x: 0.5, y: -0.25)
        var draft = PostDraft()
        draft.media = [media]
        _ = try? await client.deliver(draft, mediaIDs: ["uploaded"], key: "key")
        let change = try #require(transport.sent.first { $0.operationID == "updateMedia" })
        #expect(change.request.path?.hasSuffix("/media/uploaded") == true)
        #expect(change.json["focus"] as? [String: Double] == ["x": 0.5, "y": -0.25])
    }

    /// Every way to write a post or a draft, by the operation that the server answers.
    private static let writes: [String: @Sendable (APIClient) async throws -> Void] = {
        var article = PostDraft()
        article.text = "Text"
        article.article = ArticleDraft(title: "Trip")
        var edit = article
        edit.editingArticleID = "article"
        var saved = article
        saved.serverID = "draft"
        saved.serverETag = "1"
        let (new, changed, kept) = (article, edit, saved)
        return [
            "createStatus": {
                var post = PostDraft()
                post.text = "Text"
                _ = try await $0.createStatus(post, mediaIDs: [], key: "key")
            },
            "publishArticle": { _ = try await $0.publishArticle(new, mediaIDs: [], key: "key") },
            "editArticle": { _ = try await $0.publishArticle(changed, mediaIDs: [], key: "key") },
            "createDraft": { _ = try await $0.saveDraftVersion(new, mediaIDs: [], key: "key") },
            "updateDraft": { _ = try await $0.saveDraftVersion(kept, mediaIDs: [], key: "key") },
            "scheduleDraft": { try await $0.scheduleDraft("draft", at: .now, key: "key") },
            "publishDraft": { _ = try await $0.publishDraft("draft", key: "key") },
        ]
    }()

    @Test(arguments: writes.keys.sorted())
    func aRepeatOfARequestThatStillRunsIsToWaitAndNotRefused(_ name: String) async throws {
        let write = try #require(Self.writes[name])
        func error(_ headers: [HTTPField.Name: String]) async -> TimelineLoadError? {
            let transport = ThreadRequestTests.answer(
                .conflict, headers: headers, body: ThreadRequestTests.problem(409))
            let client = APIClient(origin: origin, transport: transport)
            return await ThreadRequestTests.error { try await write(client) }
        }
        #expect(await error([.retryAfter: "1"]) == .rateLimited(retryAfter: 1))
        #expect(await error([:]) == .problem(title: "Problem", status: 409))
    }

    @Test func aShareLinkIsScopedAndUsesTheLastValueAndReplyPrecedence() throws {
        let url = URL(
            string:
                "https://example.org/share?text=ignore&title=Hello&text=Hello+there&url=https%3A%2F%2Fa.test&renoteId=q&replyId=r&visibility=hidden"
        )!
        let link = try #require(SharedLink(url, for: origin))
        #expect(link.text == "Hello there\nhttps://a.test")
        #expect(link.target == "r")
        #expect(link.isReply)
        #expect(!link.isURI)
        #expect(link.visibility == nil)
        #expect(SharedLink(url, for: URL(string: "https://other.org")!) == nil)
    }

    @Test func aSharedReplyHasTheMentionsBeforeItsText() async throws {
        let body = String(decoding: try SharedFixture.data("thread/status.json"), as: UTF8.self)
        let client = APIClient(origin: origin, transport: ThreadRequestTests.answer(.ok, body: body))
        let link = try #require(
            SharedLink(URL(string: "https://example.org/share?text=Hello&replyId=r")!, for: origin))
        let me = SignedInAccount(origin: origin, accountID: "me", username: "me", displayName: "Me")
        let draft = try await client.sharedDraft(link, as: me, defaults: PostingDefaults(visibility: .public))
        #expect(draft.replyTo != nil)
        #expect(draft.text == "@carol Hello")
    }

    @Test func customEmojiRetainAliasesCategoryAndStaticImage() async throws {
        let transport = ThreadRequestTests.answer(
            .ok,
            body: """
                {"items":[{"shortcode":"cat","aliases":["kitten"],"category":"Pets","url":"https://example.org/a.gif","static_url":"https://example.org/a.png"}]}
                """)
        let result = try await APIClient(origin: origin, transport: transport).composerEmojis()
        #expect(result.first?.aliases == ["kitten"])
        #expect(result.first?.category == "Pets")
        #expect(result.first?.image?.lastPathComponent == "a.gif")
        #expect(result.first?.staticImage?.lastPathComponent == "a.png")
    }

    @Test func draftsRetainTheETagAndExistingCoverForReplacement() async throws {
        let body = Data(
            """
            {"id":"draft","created_at":"2026-04-01T00:00:00Z","updated_at":"2026-04-01T00:00:01Z",
            "text":"# Markdown","spoiler_text":"","sensitive":true,"visibility":"private","media":[],
            "article":{"title":"Notes","summary":"Day 1","cover":{"id":"cover","description":"Photo"},"tags":["trip"],"images":[]}}
            """.utf8)
        let transport = StubTransport {
            var fields = HTTPFields()
            fields[.contentType] = "application/json"
            fields[.eTag] = #""version""#
            return (HTTPResponse(status: .ok, headerFields: fields), HTTPBody(body))
        }
        let client = APIClient(origin: origin, transport: transport)
        var draft = try await client.serverDraft("draft").draft
        #expect(draft.visibility == .private)
        #expect(draft.article?.hashtags == ["trip"])
        #expect(draft.savedMedia?.first?.id == "cover")
        #expect(draft.sensitive)
        draft.article?.summary = "Edited"
        let id = try await client.saveDraft(draft, mediaIDs: [], key: "same")
        #expect(id == "draft")
        #expect(transport.sent.last?.request.headerFields[.ifMatch] == #""version""#)
        #expect(transport.sent.map(\.operationID) == ["getDraft", "updateDraft"])
    }

    @Test func articlePreviewUsesRenderedBodyAndServerLimits() async throws {
        let body = Data(
            #"{"content":"<p>Rendered</p>","summary":"Intro","summary_from_body":true,"bytes":20,"max_bytes":10,"images":1,"max_images":5}"#
                .utf8)
        let transport = StubTransport(status: .ok, contentType: "application/json", body: body)
        let client = APIClient(origin: origin, transport: transport)
        var draft = PostDraft()
        draft.article = ArticleDraft()
        draft.text = "**Rendered**"
        let preview = try await client.preview(draft)
        #expect(!preview.content.isEmpty)
        #expect(preview.bytes > preview.maxBytes)
        #expect(preview.summary == "Intro")
    }

    @Test func aServerDraftRequiresAnETagAndAnEventPostCannotBeScheduled() async throws {
        let transport = StubTransport(status: .noContent, contentType: nil, body: nil)
        let client = APIClient(origin: origin, transport: transport)
        var draft = PostDraft()
        draft.serverID = "draft"
        await #expect(throws: TimelineLoadError.self) { try await client.saveDraft(draft, mediaIDs: [], key: "key") }
        draft.serverID = nil
        draft.eventID = "event"
        await #expect(throws: TimelineLoadError.self) { try await client.saveDraft(draft, mediaIDs: [], key: "key") }
        #expect(transport.sent.isEmpty)
    }
}
