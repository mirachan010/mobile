import CoreGraphics
import Domain
import Foundation
import Testing

/// What the composer and the share sheet let a writer set, and what becomes of a refused post (#359, #362).
struct PostOptionsTests {
    @Test func aRuleIsSetOnlyForWhatOthersCouldDo() {
        var draft = PostDraft()
        draft.visibility = .public
        #expect(Set(draft.ruledInteractions) == [.reply, .announce, .quote])
        draft.visibility = .unlisted
        #expect(Set(draft.ruledInteractions) == [.reply, .announce, .quote])
        draft.visibility = .private
        #expect(draft.ruledInteractions == [.reply])
        draft.visibility = .direct
        #expect(draft.ruledInteractions.isEmpty)
        draft.visibility = .public
        draft.editingPostID = "post"
        #expect(draft.ruledInteractions.isEmpty)
        draft.editingPostID = nil
        draft.eventID = "event"
        #expect(draft.ruledInteractions.isEmpty)
    }

    @Test func aRuleIsKeptUntilItIsLeftToTheDefaultOfTheAccount() {
        var draft = PostDraft()
        let rule = PostRule(automatic: .followers, manual: .everyone)
        draft.setRule(rule, for: .reply)
        draft.setRule(PostRule(automatic: .nobody), for: .quote)
        #expect(draft.rules == ["reply": rule, "quote": PostRule(automatic: .nobody)])
        draft.setRule(nil, for: .quote)
        #expect(draft.rules == ["reply": rule])
    }

    // MARK: Focal points

    @Test func onlyAPictureHasAFocalPoint() {
        func takes(_ type: String) -> Bool { DraftMedia(id: "file", name: "file", mimeType: type).takesFocus }
        #expect(takes("image/jpeg") && takes("image/gif"))
        #expect(!takes("video/mp4") && !takes("audio/mpeg"))
    }

    @Test func aTouchSetsThePointFromTheCenterAndNeverBeyondThePicture() throws {
        let size = CGSize(width: 200, height: 100)
        func point(_ x: Double, _ y: Double) -> AttachmentFocus? { AttachmentFocus(at: CGPoint(x: x, y: y), in: size) }
        #expect(point(100, 50) == AttachmentFocus())
        // Up is positive, as the API has it.
        #expect(point(0, 0) == AttachmentFocus(x: -1, y: 1))
        #expect(point(150, 75) == AttachmentFocus(x: 0.5, y: -0.5))
        #expect(point(500, -20) == AttachmentFocus(x: 1, y: 1))
        #expect(AttachmentFocus(at: .zero, in: .zero) == nil)
        let beyond = AttachmentFocus(x: -3, y: 2)
        #expect(beyond.x == -1 && beyond.y == 1)
    }

    // MARK: Appeals

    @Test func onlyARefusalWithADecisionCanBeAppealed() {
        func decision(unsent: Bool, _ failure: PostFailure?, _ id: String?) -> String? {
            var post = QueuedPost(draft: PostDraft(), isUnsent: unsent, reason: "Against the rules")
            post.failure = failure
            post.decisionID = id
            return post.appealableDecision
        }
        #expect(decision(unsent: true, .refused, "decision") == "decision")
        #expect(decision(unsent: true, .refused, nil) == nil)
        #expect(decision(unsent: false, nil, "decision") == nil)
    }

    /// The page of the appeal asks for the text, which the server did not keep.
    @Test func whatIsCopiedIsAllThatTheAuthorWrote() {
        var draft = PostDraft()
        #expect(draft.plainText.isEmpty)
        draft.text = "Line one\nLine two"
        #expect(draft.plainText == "Line one\nLine two")
        draft.spoilerText = "Food"
        #expect(draft.plainText == "Food\n\nLine one\nLine two")
        draft.text = " \n"
        #expect(draft.plainText == "Food")
        draft.text = "**Body**"
        draft.spoilerText = ""
        draft.article = ArticleDraft(title: "Trip")
        #expect(draft.plainText == "Trip\n\n**Body**")
        draft.article?.summary = "Day 1"
        #expect(draft.plainText == "Trip\n\nDay 1\n\n**Body**")
    }
}
