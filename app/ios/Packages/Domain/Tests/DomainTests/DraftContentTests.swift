import Domain
import Foundation
import Testing

struct DraftContentTests {
    /// What the version before this one stored for an article that was being edited.
    @Test func aStoredDraftWithoutAnOriginStillOpens() throws {
        let stored = """
            {"id":"local","serverID":"draft","serverETag":"1","text":"Mine","spoilerText":"","language":"en",\
            "sensitive":false,"visibility":"public","media":[]}
            """
        let draft = try JSONDecoder().decode(PostDraft.self, from: Data(stored.utf8))
        #expect(draft.savedContent == nil)
        #expect(draft.isServerCopy)
        var fetched = PostDraft()
        fetched.serverID = "draft"
        fetched.serverETag = "1"
        fetched.text = "Old"
        #expect(draft.isBased(on: fetched))
        fetched.serverETag = "2"
        #expect(!draft.isBased(on: fetched))
    }

    @Test func contentIsWhatThePersonWroteAndNotHowItIsStored() throws {
        var draft = PostDraft()
        draft.policyJSON = Data(#"{"reply":{"b":1,"a":2},"boost":{}}"#.utf8)
        var other = PostDraft()
        other.policyJSON = Data(#"{"boost":{},"reply":{"a":2,"b":1}}"#.utf8)
        other.serverETag = "2"
        other.scheduledAt = .now
        other.savedMedia = []
        #expect(draft.content == other.content)
        other.savedMedia = [SavedMedia(id: "photo", description: "")]
        let without = other.content
        other.savedMedia?[0].preview = URL(string: "https://example.org/photo")
        #expect(other.content == without)
        other.savedMedia?[0].description = "A bird"
        #expect(other.content != without)

        let restored = try JSONDecoder().decode(PostDraft.self, from: JSONEncoder().encode(draft))
        #expect(restored.content == draft.content)
    }

    @Test func anArticleBegunHereIsNoCopyOfTheServers() {
        var draft = PostDraft()
        draft.originalTarget = ""
        draft.serverID = "draft"
        #expect(!draft.isServerCopy)
        draft.originalTarget = "saved:draft"
        #expect(draft.isServerCopy)
    }
}
