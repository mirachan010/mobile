import Domain
import Foundation
import Testing

@testable import API

struct ShareInboxTests {
    private let directory = URL.temporaryDirectory.appending(component: UUID().uuidString)
    private let context = ReaderContext(origin: URL(string: "https://example.invalid")!, accountID: "one")

    @Test func copiesOutliveProviderCallbacksAndCompletionsCanArriveOutOfOrder() throws {
        defer { try? FileManager.default.removeItem(at: directory) }
        let inbox = ShareInbox(directory: directory, appGroup: nil)
        let delivery = ShareDelivery(inbox: inbox)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        let provider = directory.appending(component: "input.jpg")
        try Data([0, 1, 2]).write(to: provider)
        var draft = PostDraft()
        draft.text = "A link https://example.org"
        draft.media = try (0..<2).map { _ in try delivery.stage(provider, mimeType: "image/jpeg") }
        try FileManager.default.removeItem(at: provider)
        let share = SharedPost(context: context, draft: draft)
        try inbox.submit(share)
        delivery.stop()
        let reopened = ShareInbox(directory: directory, appGroup: nil)
        let pending = try #require(reopened.pending().first)
        #expect(pending.draft == draft)
        #expect(pending.context == context)
        #expect(ShareInbox.key(for: share.sessionIdentifier) == share.key)
        #expect(ShareInbox.key(for: share.sessionIdentifier + "/unexpected") == nil)
        try reopened.completed(share.uploadKey(1), mediaID: "second")
        #expect(reopened.uploaded(pending).isEmpty)
        try reopened.completed(share.uploadKey(0), mediaID: "first")
        #expect(reopened.uploaded(pending) == ["first", "second"])
        reopened.remove(pending)
        #expect(try FileManager.default.contentsOfDirectory(atPath: directory.path(percentEncoded: false)).isEmpty)
    }

    @Test func missingFilesAndAnonymousInputCannotBecomePendingShares() throws {
        defer { try? FileManager.default.removeItem(at: directory) }
        let inbox = ShareInbox(directory: directory, appGroup: nil)
        var draft = PostDraft()
        draft.text = "Text"
        let anonymous = ReaderContext(origin: context.origin)
        #expect(throws: (any Error).self) { try inbox.submit(SharedPost(context: anonymous, draft: draft)) }
        draft.media = [DraftMedia(id: UUID().uuidString, name: "missing.jpg", mimeType: "image/jpeg")]
        #expect(throws: (any Error).self) { try inbox.submit(SharedPost(context: context, draft: draft)) }
        #expect(inbox.pending().isEmpty)
    }

    @Test func aPhotoIsSharedWithoutText() throws {
        defer { try? FileManager.default.removeItem(at: directory) }
        let inbox = ShareInbox(directory: directory, appGroup: nil)
        #expect(throws: (any Error).self) {
            try inbox.submit(SharedPost(context: context, draft: PostDraft()))
        }
        var draft = PostDraft()
        draft.media = [DraftMedia(id: UUID().uuidString, name: "photo.jpg", mimeType: "image/jpeg")]
        try Data([1]).write(to: inbox.file(draft.media[0]))
        try inbox.submit(SharedPost(context: context, draft: draft))
        #expect(inbox.pending().count == 1)
    }

    @Test func aFailedShareKeepsWhatStoppedItFirst() throws {
        defer { try? FileManager.default.removeItem(at: directory) }
        let inbox = ShareInbox(directory: directory, appGroup: nil)
        var draft = PostDraft()
        draft.text = "Text"
        let share = SharedPost(context: context, draft: draft)
        try inbox.submit(share)
        inbox.fail(share, SendProblem(TimelineLoadError.unreachable, sending: draft))
        #expect(inbox.failed(share) && inbox.problem(of: share)?.failure == nil)
        let refused = SendProblem(PostRejection(text: "Against the rules", decisionID: "decision"), sending: draft)
        inbox.fail(share, refused)
        inbox.fail(share, SendProblem(TimelineLoadError.unreachable, sending: draft))
        inbox.fail(share)
        #expect(inbox.problem(of: share) == refused)
        inbox.remove(share)
        #expect(!inbox.failed(share) && inbox.problem(of: share) == nil)
    }

    /// The ID goes with the share, so that nothing is left behind and no other share takes it for its own.
    @Test func theDraftThatTheServerMadeIsKnownUntilTheShareIsDone() throws {
        defer { try? FileManager.default.removeItem(at: directory) }
        let inbox = ShareInbox(directory: directory, appGroup: nil)
        var draft = PostDraft()
        draft.text = "Text"
        draft.delivery = .schedule(.now.addingTimeInterval(3600))
        let share = SharedPost(context: context, draft: draft)
        let other = SharedPost(context: context, draft: draft)
        try inbox.submit(share)
        #expect(inbox.savedDraft(of: share) == nil)
        inbox.saved(share, as: "draft")
        let reopened = ShareInbox(directory: directory, appGroup: nil)
        #expect(reopened.savedDraft(of: share) == "draft")
        #expect(reopened.savedDraft(of: other) == nil)
        #expect(reopened.pending().map(\.draft) == [draft])
        reopened.remove(share)
        #expect(reopened.savedDraft(of: share) == nil)
        #expect(try FileManager.default.contentsOfDirectory(atPath: directory.path(percentEncoded: false)).isEmpty)
    }

    @Test func onlyOldFilesThatNoShareNamesAreRemoved() throws {
        defer { try? FileManager.default.removeItem(at: directory) }
        let inbox = ShareInbox(directory: directory, appGroup: nil)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        let named = DraftMedia(id: UUID().uuidString, name: "photo.jpg", mimeType: "image/jpeg")
        let abandoned = DraftMedia(id: UUID().uuidString, name: "photo.jpg", mimeType: "image/jpeg")
        for media in [named, abandoned] { try Data([1]).write(to: inbox.file(media)) }
        var draft = PostDraft()
        draft.media = [named]
        try inbox.submit(SharedPost(context: context, draft: draft))
        func exists(_ media: DraftMedia) -> Bool {
            FileManager.default.fileExists(atPath: inbox.file(media).path(percentEncoded: false))
        }
        inbox.removeAbandoned()
        #expect(exists(named) && exists(abandoned))
        inbox.removeAbandoned(now: .now.addingTimeInterval(25 * 3600))
        #expect(exists(named) && !exists(abandoned))
        #expect(inbox.pending().count == 1)
    }
}
