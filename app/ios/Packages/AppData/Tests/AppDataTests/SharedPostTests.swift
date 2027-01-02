import Domain
import Foundation
import Testing

@testable import API
@testable import AppData

struct SharedPostTests {
    private let directory = URL.temporaryDirectory.appending(component: UUID().uuidString)
    private let account = SignedInAccount(
        origin: ReaderContext.test.origin, accountID: "one", username: "one", displayName: "One")

    @Test func interruptedTextIsAdoptedOnceWithTheOriginalKeyAndDeadline() async throws {
        defer { try? FileManager.default.removeItem(at: directory) }
        let inbox = ShareInbox(directory: directory.appending(path: "Shares"), appGroup: nil)
        let store = try PostingStore(directory: directory.appending(path: "Outbox")) { context in
            account.context == context ? account : nil
        }
        let receiver = ShareReceiver(inbox: inbox, store: store)
        var draft = PostDraft()
        draft.text = "From the share sheet"
        let interrupted = SharedPost(context: account.context, draft: draft, now: .now.addingTimeInterval(-180))
        try inbox.submit(interrupted)
        let posts = await receiver.receive(finished: nil)
        #expect(posts.count == 1)
        #expect(posts.first?.key == interrupted.key)
        #expect(posts.first?.deadline == interrupted.deadline)
        #expect(posts.first?.isUnsent == false)
        #expect(inbox.pending().isEmpty)
        #expect(await receiver.receive(finished: nil).isEmpty)
    }

    @Test func signOutDuringImportLeavesNoAppCopy() throws {
        defer { try? FileManager.default.removeItem(at: directory) }
        let inbox = ShareInbox(directory: directory.appending(path: "Shares"), appGroup: nil)
        let store = try PostingStore(directory: directory.appending(path: "Outbox")) { _ in nil }
        let delivery = ShareDelivery(inbox: inbox)
        let provider = directory.appending(component: "input.png")
        try Data([1, 2, 3]).write(to: provider)
        let media = try delivery.stage(provider, mimeType: "image/png")
        var draft = PostDraft()
        draft.text = "Interrupted"
        draft.media = [media]
        let share = SharedPost(context: account.context, draft: draft)
        try inbox.submit(share)
        #expect(throws: AuthenticationError.signedOut) { try store.importShare(share, from: inbox, uploaded: []) }
        #expect(!FileManager.default.fileExists(atPath: store.file(media.id).path(percentEncoded: false)))
        #expect(inbox.pending().count == 1)
    }

    @Test func expiredMediaIsUnsentAndOnlyTheAppCopyRemains() async throws {
        defer { try? FileManager.default.removeItem(at: directory) }
        let inbox = ShareInbox(directory: directory.appending(path: "Shares"), appGroup: nil)
        let store = try PostingStore(directory: directory.appending(path: "Outbox")) { _ in account }
        let delivery = ShareDelivery(inbox: inbox)
        let provider = directory.appending(component: "input.png")
        try Data([1, 2, 3]).write(to: provider)
        let media = try delivery.stage(provider, mimeType: "image/png")
        let original = try Data(contentsOf: inbox.file(media))
        var draft = PostDraft()
        draft.text = "Expired"
        draft.media = [media]
        let expired = SharedPost(context: account.context, draft: draft, now: .now.addingTimeInterval(-86401))
        try inbox.submit(expired)
        let posts = await ShareReceiver(inbox: inbox, store: store).receive(finished: nil)
        #expect(posts.first?.isUnsent == true)
        #expect(posts.first?.draft == draft)
        #expect(try Data(contentsOf: store.file(media.id)) == original)
        #expect(!FileManager.default.fileExists(atPath: inbox.file(media).path(percentEncoded: false)))
        #expect(inbox.pending().isEmpty)
    }

    @Test func aShareWhoseFileIsGoneIsKeptAsUnsent() async throws {
        defer { try? FileManager.default.removeItem(at: directory) }
        let inbox = ShareInbox(directory: directory.appending(path: "Shares"), appGroup: nil)
        let store = try PostingStore(directory: directory.appending(path: "Outbox")) { _ in account }
        let provider = directory.appending(component: "input.png")
        try Data([1, 2, 3]).write(to: provider)
        let media = try ShareDelivery(inbox: inbox).stage(provider, mimeType: "image/png")
        var draft = PostDraft()
        draft.text = "Shared"
        draft.media = [media]
        try inbox.submit(SharedPost(context: account.context, draft: draft, now: .now.addingTimeInterval(-180)))
        try FileManager.default.removeItem(at: inbox.file(media))
        let receiver = ShareReceiver(inbox: inbox, store: store)
        let posts = await receiver.receive(finished: nil)
        #expect(posts.first?.isUnsent == true && posts.first?.failure == .missingFile)
        #expect(posts.first?.draft.text == "Shared")
        #expect(inbox.pending().isEmpty)
        #expect(await receiver.takeFailures().isEmpty)
    }

    @Test func aRefusedShareSaysWhyAndCanBeAppealed() async throws {
        defer { try? FileManager.default.removeItem(at: directory) }
        let inbox = ShareInbox(directory: directory.appending(path: "Shares"), appGroup: nil)
        let store = try PostingStore(directory: directory.appending(path: "Outbox")) { _ in account }
        var draft = PostDraft()
        draft.text = "Shared"
        let share = SharedPost(context: account.context, draft: draft)
        try inbox.submit(share)
        inbox.fail(
            share, SendProblem(PostRejection(text: "Against the rules", decisionID: "decision"), sending: draft))
        let post = try #require(await ShareReceiver(inbox: inbox, store: store).receive(finished: nil).first)
        let shown = post.presentation(transfer: 0)
        #expect(shown.isUnsent && shown.failure == .refused)
        #expect(shown.reason == "Against the rules" && shown.decisionID == "decision")
        #expect(shown.appealableDecision == "decision")
        let reopened = try PostingStore(directory: directory.appending(path: "Outbox")) { _ in account }
        let kept = try await reopened.writer.read { try StoredPost.read($0).first }
        #expect(kept?.presentation(transfer: 0).appealableDecision == "decision")
    }

    /// The app goes on with the draft that the server made of the share, and makes no second one.
    @Test(arguments: [true, false])
    func aShareWhoseDraftIsSavedIsTakenOverWhole(_ failed: Bool) async throws {
        defer { try? FileManager.default.removeItem(at: directory) }
        let inbox = ShareInbox(directory: directory.appending(path: "Shares"), appGroup: nil)
        let store = try PostingStore(directory: directory.appending(path: "Outbox")) { _ in account }
        var draft = PostDraft()
        draft.text = "Shared"
        draft.language = "en"
        draft.spoilerText = "Food"
        var poll = DraftPollSettings()
        poll.options = ["Yes", "No"]
        poll.minutes = 97
        draft.poll = poll
        draft.setRule(PostRule(automatic: .followers), for: .reply)
        draft.delivery = .schedule(Date(timeIntervalSince1970: 1_906_502_400))
        let share = SharedPost(context: account.context, draft: draft, now: .now.addingTimeInterval(-180))
        try inbox.submit(share)
        inbox.saved(share, as: "draft")
        if failed {
            inbox.fail(share, SendProblem(TimelineLoadError.problem(title: "Too soon", status: 422), sending: draft))
        }
        let post = try #require(await ShareReceiver(inbox: inbox, store: store).receive(finished: nil).first)
        #expect(post.draft == draft && post.key == share.key)
        #expect(post.isUnsent == failed)
        #expect(post.savedServerID == "draft")
        #expect(inbox.pending().isEmpty && inbox.savedDraft(of: share) == nil)
        if failed {
            _ = try store.retry(draft.id, in: account.context)
            let again = try await store.writer.read { try StoredPost.read($0).first }
            #expect(again?.savedServerID == "draft" && again?.draft == draft)
        }
    }

    /// The released version of the extension left an empty file.
    @Test func aFailedShareWithoutAReasonIsStillTakenOver() async throws {
        defer { try? FileManager.default.removeItem(at: directory) }
        let folder = directory.appending(path: "Shares")
        let inbox = ShareInbox(directory: folder, appGroup: nil)
        let store = try PostingStore(directory: directory.appending(path: "Outbox")) { _ in account }
        var draft = PostDraft()
        draft.text = "Shared"
        let share = SharedPost(context: account.context, draft: draft)
        try inbox.submit(share)
        try Data().write(to: folder.appending(component: share.key + ".failed"))
        let post = try #require(await ShareReceiver(inbox: inbox, store: store).receive(finished: nil).first)
        #expect(post.isUnsent && post.failure == nil && post.reason == nil)
        #expect(inbox.pending().isEmpty)
    }

    @Test func aShareThatCannotBeTakenOverIsReportedOnceAndStays() async throws {
        defer { try? FileManager.default.removeItem(at: directory) }
        let inbox = ShareInbox(directory: directory.appending(path: "Shares"), appGroup: nil)
        let outbox = directory.appending(path: "Outbox")
        let store = try PostingStore(directory: outbox) { _ in account }
        let provider = directory.appending(component: "input.png")
        try Data([1, 2, 3]).write(to: provider)
        let media = try ShareDelivery(inbox: inbox).stage(provider, mimeType: "image/png")
        var draft = PostDraft()
        draft.media = [media]
        try inbox.submit(SharedPost(context: account.context, draft: draft, now: .now.addingTimeInterval(-180)))
        try FileManager.default.removeItem(at: store.file(media.id).deletingLastPathComponent())
        let receiver = ShareReceiver(inbox: inbox, store: store)
        #expect(await receiver.receive(finished: nil).isEmpty)
        #expect(await receiver.takeFailures() == [draft.id])
        #expect(await receiver.receive(finished: nil).isEmpty)
        #expect(await receiver.takeFailures().isEmpty)
        #expect(inbox.pending().count == 1)
    }
}
