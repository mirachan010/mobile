import Domain
import Foundation
import Testing

struct EditedPostTests {
    private var draft: PostDraft {
        var draft = PostDraft()
        draft.editingPostID = "post"
        draft.savedMedia = [SavedMedia(id: "a", description: ""), SavedMedia(id: "b", description: "")]
        draft.media = [DraftMedia(id: "c", name: "c.png", mimeType: "image/png")]
        return draft
    }

    private func order(_ draft: PostDraft) -> [String] { draft.orderedAttachments.map(\.id) }

    @Test func attachmentsMoveWithinThePost() {
        var draft = draft
        #expect(order(draft) == ["a", "b", "c"])
        draft.moveAttachment("c", by: -1)
        #expect(order(draft) == ["a", "c", "b"])
        draft.moveAttachment("a", by: 1)
        #expect(order(draft) == ["c", "a", "b"])
        // There is no place before the first or after the last.
        draft.moveAttachment("c", by: -1)
        draft.moveAttachment("b", by: 1)
        draft.moveAttachment("none", by: 1)
        #expect(order(draft) == ["c", "a", "b"])
    }

    @Test func anAttachmentAddedAfterAMoveComesLastAndARemovedOneLeavesTheRestInPlace() {
        var draft = draft
        draft.moveAttachment("c", by: -1)
        draft.media.append(DraftMedia(id: "d", name: "d.png", mimeType: "image/png"))
        #expect(order(draft) == ["a", "c", "b", "d"])
        draft.savedMedia?.removeFirst()
        #expect(order(draft) == ["c", "b", "d"])
    }

    @Test func everyPartOfAnEditIsAChange() throws {
        let changes: [(String, (inout PostDraft) -> Void)] = [
            ("the order", { $0.moveAttachment("a", by: 1) }), ("the quote", { $0.removesQuote = true }),
            ("a description", { $0.savedMedia?[0].description = "A bird" }), ("the mark", { $0.sensitive = true }),
            ("an attachment", { $0.savedMedia?.removeLast() }), ("the text", { $0.text = "New" }),
        ]
        for (name, change) in changes {
            var changed = draft
            changed.quotesPost = true
            let before = changed.content
            change(&changed)
            #expect(changed.content != before, "\(name)")
            let stored = try JSONDecoder().decode(PostDraft.self, from: JSONEncoder().encode(changed))
            #expect(stored == changed, "\(name)")
        }
    }

    @Test func anEditIsToldFromANewPostAndFromTheEditOfAnotherOne() {
        var other = draft
        other.editingPostID = "other"
        var article = PostDraft()
        article.editingArticleID = "article"
        #expect([draft, other, article, PostDraft()].map(\.isEdit) == [true, true, true, false])
        #expect([draft, other, article, PostDraft()].map(\.editedID) == ["post", "other", "article", nil])
        #expect(Set([draft, other, article, PostDraft()].map(\.storageTarget)).count == 4)
        #expect(SendProblem(TimelineLoadError.notFound, sending: draft).failure == .targetGone)
    }

    @Test func anAttachmentOfAPostIsNotUploadedAgain() {
        let preview = URL(string: "https://example.org/a.png")
        let media = SavedMedia(
            attached: MediaAttachment(id: "a", kind: .image, description: nil, preview: preview, blurhash: nil))
        #expect(media.id == "a" && media.description.isEmpty)
        #expect(media.fromPost == true)
        #expect(media.preview == preview)
    }

    @Test func aDraftLetsGoOfTheQuoteAndThenOfTheReply() {
        var draft = PostDraft(replyTo: "parent")
        draft.quoteID = "quoted"
        draft.quoteIsRemote = true
        draft.quoteVisibility = .unlisted
        draft.replyVisibility = .private
        draft.visibility = .private
        draft.text = "Text"
        let before = draft.content
        draft.removeTarget()
        #expect(draft.quoteID == nil && draft.replyTo == "parent")
        #expect(draft.content != before)
        #expect(draft.allowedVisibilities(singleUser: false) == [.private, .direct])
        draft.removeTarget()
        #expect(draft.replyTo == nil)
        #expect(draft.removedTarget == true)
        #expect(draft.text == "Text" && draft.visibility == .private)
        #expect(Set(draft.allowedVisibilities(singleUser: false)) == Set(PostVisibility.allCases))
    }
}

struct HashtagNameTests {
    /// What the parameter `HashtagName` of the API takes: letters, marks, digits and underscores, one letter at least.
    @Test(arguments: [
        ("swift", "swift"), (" #Swift ", "swift"), ("＃日本語", "日本語"), ("Ｃａｔｓ", "cats"), ("2026年", "2026年"),
        ("snake_case", "snake_case"), ("", nil), ("#", nil), ("2026", nil), ("_", nil), ("two words", nil),
        ("a-b", nil), ("a#b", nil), ("🍙", nil),
    ])
    func aTypedNameIsOneThatTheServerTakes(_ text: String, _ name: String?) {
        #expect(HashtagName.typed(text).map(HashtagName.folded) == name)
    }

    @Test func aNameHasALimit() {
        #expect(HashtagName.typed("#" + String(repeating: "a", count: 256)) != nil)
        #expect(HashtagName.typed(String(repeating: "a", count: 257)) == nil)
    }
}
