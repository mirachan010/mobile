import API
import Domain
import Foundation
import Testing

/// What an edit of a post starts with, and what it sends: the server replaces everything that `editStatus` takes.
struct EditPostTests {
    private let transport = StubTransport(failingWith: URLError(.notConnectedToInternet))

    private func attached(_ id: String, _ description: String) -> SavedMedia {
        var media = SavedMedia(id: id, description: description)
        media.fromPost = true
        return media
    }

    private func edit(_ media: [SavedMedia] = []) -> PostDraft {
        var draft = PostDraft()
        draft.editingPostID = ThreadRequestTests.id
        draft.text = "Edited"
        draft.language = "en"
        draft.savedMedia = media
        return draft
    }

    /// The body of the edit `draft`, which is the only request.
    private func body(of draft: PostDraft, mediaIDs: [String] = []) async throws -> [String: Any] {
        _ = try? await ThreadRequestTests.client(transport).editPost(draft, mediaIDs: mediaIDs, key: "key")
        #expect(transport.sent.map(\.operationID) == ["editStatus"])
        let sent = try #require(transport.sent.first)
        #expect(sent.request.path?.hasSuffix("/statuses/\(ThreadRequestTests.id)") == true)
        return sent.json
    }

    private func media(_ body: [String: Any]) -> [[String]] {
        (body["media"] as? [[String: Any]] ?? []).map {
            [$0["id"] as? String ?? "", $0["description"] as? String ?? ""]
        }
    }

    @Test(arguments: [nil, false]) func anEditThatLeavesTheQuoteAloneDoesNotSpeakOfIt(_ removes: Bool?) async throws {
        var draft = edit()
        draft.quotesPost = true
        draft.removesQuote = removes
        #expect(try await body(of: draft)["remove_quote"] as? Bool != true)
    }

    @Test func anEditTakesTheQuoteAway() async throws {
        var draft = edit()
        draft.quotesPost = true
        draft.removesQuote = true
        #expect(try await body(of: draft)["remove_quote"] as? Bool == true)
    }

    @Test func anEditKeepsTheAttachmentsOfAPostWithoutText() async throws {
        var draft = edit([attached("a", "A bird"), attached("b", "")])
        draft.text = ""
        let body = try await body(of: draft)
        #expect(body["text"] as? String == "")
        #expect(media(body) == [["a", "A bird"], ["b", ""]])
    }

    @Test func addedMovedAndDescribedAttachmentsAreSentInTheirOrder() async throws {
        var draft = edit([attached("a", "A bird"), attached("b", "A tree")])
        draft.media = [DraftMedia(id: "staged", name: "c.png", mimeType: "image/png", description: "A cat")]
        draft.savedMedia?[1].description = "An old tree"
        draft.moveAttachment("staged", by: -1)
        draft.moveAttachment("a", by: 1)
        let body = try await body(of: draft, mediaIDs: ["uploaded"])
        #expect(media(body) == [["uploaded", "A cat"], ["a", "A bird"], ["b", "An old tree"]])
    }

    @Test func aRemovedAttachmentIsNotSent() async throws {
        var draft = edit([attached("a", ""), attached("b", "")])
        draft.savedMedia?.removeFirst()
        #expect(media(try await body(of: draft)) == [["b", ""]])
    }

    @Test(arguments: [("", false, false), ("", true, true), ("Spoiler", false, true)])
    func anEditSaysWhetherTheMediaAreSensitive(_ warning: String, _ marked: Bool, _ sent: Bool) async throws {
        var draft = edit([attached("a", "")])
        draft.spoilerText = warning
        draft.sensitive = marked
        let body = try await body(of: draft)
        #expect(body["sensitive"] as? Bool == sent)
        #expect(body["spoiler_text"] as? String ?? "" == warning)
    }

    /// The post and its source as one answer, which both requests read what they know of.
    private func answer(_ changes: [String: Any]) throws -> StubTransport {
        let data = try SharedFixture.data("thread/status.json")
        var post = try #require(JSONSerialization.jsonObject(with: data) as? [String: Any])
        post["text"] = ""
        post.merge(changes) { $1 }
        return StubTransport(
            status: .ok, contentType: "application/json", body: try JSONSerialization.data(withJSONObject: post))
    }

    private func medium(_ id: String) -> [String: Any] {
        [
            "id": id, "type": "image", "state": "ready", "meta": ["focus": ["x": 0, "y": 0]],
            "url": "https://my.example/\(id).webp", "preview_url": "https://my.example/\(id)-small.webp",
        ]
    }

    @Test func anEditStartsWithAllThatThePostHasAndSendsItBack() async throws {
        let server = try answer([
            "sensitive": true, "quote": ["state": "deleted"],
            "media_attachments": [
                medium("a").merging(["description": "A bird"]) { $1 }, medium("b"),
            ],
        ])
        let client = ThreadRequestTests.client(server)
        let draft = try await client.postSource(ThreadRequestTests.id)
        #expect(Set(server.sent.map(\.operationID)) == ["getStatus", "getStatusSource"])
        #expect(draft.editingPostID == ThreadRequestTests.id)
        #expect(draft.editingArticleID == nil)
        #expect(draft.text.isEmpty)
        #expect(draft.sensitive)
        #expect(draft.quotesPost == true, "a quote that cannot be shown can be taken away too")
        #expect(draft.removesQuote != true)
        #expect(draft.savedMedia?.map(\.id) == ["a", "b"])
        #expect(draft.savedMedia?.allSatisfy { $0.fromPost == true } == true)

        let body = try await body(of: draft)
        #expect(media(body) == [["a", "A bird"], ["b", ""]])
        #expect(body["sensitive"] as? Bool == true)
        #expect(body["remove_quote"] as? Bool != true)
    }

    @Test func aPostWithoutAQuoteHasNoneToTakeAway() async throws {
        let client = ThreadRequestTests.client(try answer([:]))
        #expect(try await client.postSource(ThreadRequestTests.id).quotesPost != true)
    }
}
