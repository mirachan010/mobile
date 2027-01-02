import API
import AppData
import Domain
import Foundation
import XCTest

extension AccountIntegrationTests {
    /// Only the small account directory, Keychain and file inbox are available to the sender.
    /// The reader opens its own outbox after the share has handed the transfer to URLSession.
    func testShareSendsALinkAndTheAppFinishesAPhotoAfterTheSheetCloses() async throws {
        let manager = manager()
        let (account, tokens) = try await signedIn(to: manager)
        let inbox = ShareInbox(directory: directory.appending(path: "Shares"), appGroup: nil)
        let sender = ShareDelivery(
            inbox: inbox, directory: accounts, credentials: credentials, lease: lease, session: LocalMySignIn.session,
            finishInExtension: false)
        XCTAssertEqual(sender.accounts().map(\.context), [account.context])
        let client = APIClient(
            origin: account.origin, session: LocalMySignIn.session, tokens: manager.tokens(of: account))
        let marker = UUID().uuidString
        var link = PostDraft()
        link.text = "A shared link \(marker) https://example.org/"
        link.visibility = .unlisted
        let sent = try await sender.send(link, as: account)
        XCTAssertEqual(sent, .posted)
        XCTAssertTrue(inbox.pending().isEmpty)
        let first = try await client.page(of: .home)
        let posted = try XCTUnwrap(first.items.first { $0.post.content.plainText.contains(marker) })
        XCTAssertTrue(posted.post.content.plainText.contains("example.org"))
        _ = try await LocalMySignIn.changePost(token: tokens.accessToken, id: posted.post.id)

        let fixture = try XCTUnwrap(
            Bundle(for: AccountIntegrationTests.self).url(
                forResource: "sky.png", withExtension: nil, subdirectory: "posting"))
        let temporary = directory.appending(path: "Incoming.png")
        try FileManager.default.copyItem(at: fixture, to: temporary)
        var attachment = try sender.stage(temporary, mimeType: "image/png")
        try FileManager.default.removeItem(at: temporary)
        attachment.description = "A blue square"
        var photo = PostDraft()
        photo.text = "A shared photo \(marker)"
        photo.visibility = .unlisted
        photo.media = [attachment]
        let started = try await sender.send(photo, as: account)
        XCTAssertEqual(started, .uploading)
        sender.stop()
        let pending = try XCTUnwrap(inbox.pending().first)
        // Wait for the real transfer without relying on a system relaunch of the hosted test process.
        for _ in 0..<240 {
            if !inbox.uploaded(pending).isEmpty || inbox.failed(pending) { break }
            try await Task.sleep(for: .milliseconds(250))
        }
        XCTAssertEqual(inbox.uploaded(pending).count, 1)
        let queue = try PostingQueue(
            directory: directory.appending(path: "Outbox"), accounts: manager,
            sessionIdentifier: "dev.mycroblog.tests.handoff.\(UUID().uuidString)", shareInbox: inbox)
        await queue.resumeShares()
        for _ in 0..<240 {
            if try !queue.hasWork(in: account.context), inbox.pending().isEmpty { break }
            try await Task.sleep(for: .milliseconds(250))
        }
        XCTAssertFalse(try queue.hasWork(in: account.context))
        XCTAssertTrue(inbox.pending().isEmpty)
        let page = try await client.page(of: .home)
        let matches = page.items.filter { $0.post.content.plainText.contains(photo.text) }
        XCTAssertEqual(matches.count, 1)
        let result = try XCTUnwrap(matches.first)
        XCTAssertEqual(result.post.media.map(\.kind), [.image])
        XCTAssertEqual(result.post.media.first?.description, attachment.description)
        _ = try await LocalMySignIn.changePost(token: tokens.accessToken, id: result.post.id)
    }

    func testRejectedShareRemainsUnsentInTheApp() async throws {
        let manager = manager()
        let (account, _) = try await signedIn(to: manager)
        let inbox = ShareInbox(directory: directory.appending(path: "Shares"), appGroup: nil)
        let sender = ShareDelivery(
            inbox: inbox, directory: accounts, credentials: credentials, lease: lease, session: LocalMySignIn.session)
        var draft = PostDraft()
        draft.text = "A rejected share"
        draft.language = String(repeating: "x", count: 36)
        let result = try await sender.send(draft, as: account)
        XCTAssertEqual(result, .unsent)
        sender.stop()
        let queue = try PostingQueue(
            directory: directory.appending(path: "Outbox"), accounts: manager,
            sessionIdentifier: "dev.mycroblog.tests.rejected.\(UUID().uuidString)", shareInbox: inbox)
        await queue.resumeShares()
        for _ in 0..<40 {
            if inbox.pending().isEmpty { break }
            try await Task.sleep(for: .milliseconds(250))
        }
        let rows = try await queue.observe(in: account.context).first { _ in true }
        let unsent = try XCTUnwrap(rows?.first)
        XCTAssertTrue(unsent.isUnsent)
        XCTAssertEqual(unsent.draft, draft)
        try queue.discard(unsent.id, in: account.context)
        XCTAssertFalse(try queue.hasWork(in: account.context))
    }

    private func sender(_ inbox: ShareInbox) -> ShareDelivery {
        ShareDelivery(
            inbox: inbox, directory: accounts, credentials: credentials, lease: lease, session: LocalMySignIn.session,
            finishInExtension: false)
    }

    /// The drafts on the server whose text has `marker`. They are deleted once they are read.
    private func drafts(with marker: String, of client: APIClient) async throws -> [PostDraft] {
        var found: [PostDraft] = []
        for scheduled in [true, false] {
            let page = try await client.drafts(scheduled: scheduled, cursor: nil)
            found += page.items.map(\.draft).filter { $0.text.contains(marker) }
        }
        for id in found.compactMap(\.serverID) { try await client.deleteDraft(id) }
        return found
    }

    func testAScheduledShareIsOnTheServerWithItsPollAndRules() async throws {
        let manager = manager()
        let (account, _) = try await signedIn(to: manager)
        let inbox = ShareInbox(directory: directory.appending(path: "Shares"), appGroup: nil)
        let client = APIClient(
            origin: account.origin, session: LocalMySignIn.session, tokens: manager.tokens(of: account))
        let time = Date(timeIntervalSince1970: (Date.now.timeIntervalSince1970 + 86400).rounded())
        var draft = PostDraft()
        draft.text = "Tea? \(UUID().uuidString)"
        draft.visibility = .unlisted
        draft.language = "en"
        var poll = DraftPollSettings()
        poll.options = ["Yes", "No"]
        poll.minutes = 97
        draft.poll = poll
        draft.setRule(PostRule(automatic: .followers), for: .reply)
        draft.delivery = .schedule(time)
        let result = try await sender(inbox).send(draft, as: account)
        XCTAssertEqual(result, .posted)
        XCTAssertTrue(inbox.pending().isEmpty)
        let found = try await drafts(with: draft.text, of: client)
        XCTAssertEqual(found.count, 1)
        XCTAssertEqual(found.first?.scheduledAt, time)
        XCTAssertEqual(found.first?.poll, poll)
        XCTAssertEqual(found.first?.rules["reply"], PostRule(automatic: .followers))
    }

    /// The server saves the draft and refuses its time. The app gets all of it, and goes on with that same draft.
    func testAShareWhoseTimeIsRefusedLeavesOneDraft() async throws {
        let manager = manager()
        let (account, _) = try await signedIn(to: manager)
        let inbox = ShareInbox(directory: directory.appending(path: "Shares"), appGroup: nil)
        let client = APIClient(
            origin: account.origin, session: LocalMySignIn.session, tokens: manager.tokens(of: account))
        var draft = PostDraft()
        draft.text = "Too soon \(UUID().uuidString)"
        draft.visibility = .unlisted
        draft.language = "en"
        draft.delivery = .schedule(.now.addingTimeInterval(-60))
        let sender = sender(inbox)
        let result = try await sender.send(draft, as: account)
        XCTAssertEqual(result, .unsent)
        sender.stop()
        XCTAssertNotNil(inbox.pending().first.flatMap(inbox.savedDraft))
        let queue = try PostingQueue(
            directory: directory.appending(path: "Outbox"), accounts: manager,
            sessionIdentifier: "dev.mycroblog.tests.soon.\(UUID().uuidString)", shareInbox: inbox)
        func unsent() async throws -> QueuedPost? {
            for _ in 0..<40 {
                let rows = try await queue.observe(in: account.context).first { _ in true }
                if let post = rows?.first, post.isUnsent { return post }
                try await Task.sleep(for: .milliseconds(250))
            }
            return nil
        }
        await queue.resumeShares()
        let handed = try await unsent()
        XCTAssertEqual(handed?.draft, draft)
        try queue.retry(draft.id, in: account.context)
        let again = try await unsent()
        XCTAssertEqual(again?.draft, draft)
        let found = try await drafts(with: draft.text, of: client)
        XCTAssertEqual(found.count, 1)
        try queue.discard(draft.id, in: account.context)
    }
}
