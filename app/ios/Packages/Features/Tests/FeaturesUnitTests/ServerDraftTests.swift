import Domain
import Foundation
import Synchronization
import Testing

@testable import Features

#if DEBUG
    /// What becomes of drafts and articles that the server has, and of the copies of them on this device.
    @MainActor
    struct ServerDraftTests {
        private let account = SessionModelsTests.account("one")
        private let outbox = StoringOutbox()
        private let server = StubSocial()

        /// A session of its own is what a relaunch leaves: only the outbox remembers.
        private func session() -> ReaderSession {
            ReaderSession(
                instanceLookup: StubLookup(answers: []), sync: nil, serverStore: NoServer(),
                accountManager: ChangingAccounts([account]), outbox: outbox)
        }

        /// The draft as it is read from the server, each time as a new value.
        private func read(_ text: String, tag: String = "1", scheduled: Date? = nil, article: Bool = false) -> PostDraft
        {
            var draft = PostDraft()
            draft.serverID = "draft"
            draft.serverETag = tag
            draft.scheduledAt = scheduled
            draft.text = text
            draft.language = "en"
            if article { draft.article = ArticleDraft(title: "Trip") }
            return draft
        }

        private func readArticle(_ text: String) -> PostDraft {
            var draft = PostDraft()
            draft.editingArticleID = "article"
            draft.article = ArticleDraft(title: "Trip")
            draft.text = text
            draft.language = "en"
            return draft
        }

        private func open(_ draft: PostDraft, in session: ReaderSession? = nil) throws -> PostComposer {
            try #require(try (session ?? self.session()).openComposer(for: account, draft: draft))
        }

        // MARK: Schedules

        @Test func theMainButtonOfAScheduledDraftKeepsItsTime() async throws {
            let time = Date.now.addingTimeInterval(7200)
            let model = try open(read("Later", scheduled: time))
            model.draft.text = "Later, revised"
            await model.confirm(using: server)
            #expect(outbox.sent.map(\.delivery) == [.schedule(time)])
            #expect(outbox.sent.map(\.text) == ["Later, revised"])
            #expect(model.isFinished)
        }

        @Test func theMainButtonTakesATimeThatWasChosenInstead() async throws {
            let model = try open(read("Later", scheduled: .now.addingTimeInterval(7200)))
            let time = Date.now.addingTimeInterval(10_800)
            model.chosenTime = time
            await model.confirm(using: server)
            #expect(outbox.sent.map(\.delivery) == [.schedule(time)])
        }

        @Test func aTimeThatHasPassedAsksForAnotherOne() async throws {
            let model = try open(read("Later", scheduled: .now.addingTimeInterval(-60)))
            await model.confirm(using: server)
            #expect(outbox.sent.isEmpty)
            #expect(model.needsTime)
            #expect(!model.isFinished)
        }

        @Test func aTimeThatTheServerDoesNotTakeAsksForAnotherOne() async throws {
            var account = account
            var defaults = PostingDefaults(visibility: .public)
            defaults.minScheduleMinutes = 5
            defaults.maxScheduleDays = 30
            account.postingDefaults = defaults
            let draft = read("Later", scheduled: .now.addingTimeInterval(240))
            let model = PostComposer(account: account, outbox: outbox, draft: draft) {}
            await model.confirm(using: server)
            #expect(model.needsTime && !model.isFinished)
            model.needsTime = false
            model.chosenTime = .now.addingTimeInterval(31 * 86400)
            await model.confirm(using: server)
            #expect(model.needsTime && !model.isFinished)
            #expect(outbox.sent.isEmpty)
            let time = Date.now.addingTimeInterval(600)
            model.schedule(at: time)
            #expect(outbox.sent.map(\.delivery) == [.schedule(time)])
        }

        @Test func aScheduledDraftIsPublishedNowOnlyWhenAsked() throws {
            let model = try open(read("Later", scheduled: .now.addingTimeInterval(7200)))
            model.send()
            #expect(outbox.sent.map(\.delivery) == [.publish])
        }

        // MARK: Saving

        @Test(arguments: [nil, Date.now.addingTimeInterval(7200)])
        func savingAServerDraftSendsItsChangesToTheServer(_ time: Date?) async throws {
            let model = try open(read("Old", scheduled: time))
            #expect(!model.asksBeforeClosing)
            #expect(!model.hidesChanges)
            model.draft.text = "New"
            #expect(model.asksBeforeClosing)
            #expect(model.hidesChanges)
            #expect(model.keeping == .draft)
            #expect(await model.keep(using: server))
            #expect(outbox.sent.map(\.text) == ["New"])
            #expect(outbox.sent.map(\.delivery) == [.save])
            #expect(outbox.rows.isEmpty)
        }

        @Test func aChangedArticleIsSavedOrDiscardedButNotLeftHere() async throws {
            let model = try open(readArticle("Old"))
            #expect(!model.asksBeforeClosing)
            model.draft.text = "New"
            #expect(model.asksBeforeClosing)
            #expect(model.hidesChanges)
            #expect(model.keeping == .changes)
            #expect(await model.keep(using: server))
            #expect(outbox.sent.map(\.text) == ["New"])
            #expect(outbox.sent.map(\.editingArticleID) == ["article"])
        }

        @Test func aDraftThatIsOnlyOnThisDeviceStaysHere() async throws {
            let model = try open(PostDraft())
            model.draft.text = "Begun"
            #expect(!model.hidesChanges)
            #expect(await model.keep(using: server))
            model.leave()
            #expect(outbox.sent.isEmpty)
            #expect(outbox.rows.map(\.text) == ["Begun"])
        }

        // MARK: Copies on this device

        @Test(arguments: [false, true])
        func aCopyWithoutChangesGivesWayToWhatTheServerHas(_ article: Bool) throws {
            let versions =
                article ? [readArticle("Old"), readArticle("Newer")] : [read("Old"), read("Newer", tag: "2")]
            // The app is killed with the draft open.
            _ = try open(versions[0])
            #expect(outbox.rows.count == 1)
            let model = try open(versions[1])
            #expect(model.draft.text == "Newer")
            #expect(model.draft.serverETag == versions[1].serverETag)
            #expect(!model.serverConflict)
            #expect(!model.asksBeforeClosing)
            #expect(outbox.rows.map(\.text) == ["Newer"])
        }

        @Test(arguments: [false, true])
        func aChangedCopyOfWhatTheServerStillHasGoesOn(_ article: Bool) throws {
            let source = { article ? readArticle("Old") : read("Old") }
            try open(source()).draft.text = "Mine"
            let model = try open(source())
            #expect(model.draft.text == "Mine")
            #expect(!model.serverConflict)
            #expect(model.asksBeforeClosing)
            #expect(model.canSend)
        }

        @Test func aNewVersionOfTheSameContentIsNoConflict() async throws {
            try open(read("Old")).draft.text = "Mine"
            let model = try open(read("Old", tag: "2"))
            #expect(!model.serverConflict)
            #expect(await model.keep(using: server))
            #expect(outbox.sent.map(\.serverETag) == ["2"])
        }

        @Test(arguments: [false, true])
        func aChangedCopyOfAnOlderVersionIsAConflict(_ article: Bool) async throws {
            let versions =
                article ? [readArticle("Old"), readArticle("Newer")] : [read("Old"), read("Newer", tag: "2")]
            try open(versions[0]).draft.text = "Mine"
            let model = try open(versions[1])
            #expect(model.serverConflict)
            #expect(model.draft.text == "Mine")
            #expect(!model.canSend)
            await model.confirm(using: server)
            #expect(outbox.sent.isEmpty)
            #expect(model.keeping == .copy)
            #expect(await model.keep(using: server))
            let copy = try #require(outbox.sent.first)
            #expect(copy.text == "Mine")
            #expect(copy.delivery == .save)
            #expect(copy.serverID == nil)
            #expect(copy.editingArticleID == nil)
        }

        /// The version before this one kept no trace of what a copy was made from.
        @Test(arguments: [(false, "1", false), (false, "2", true), (true, "1", true)])
        func aCopyOfTheVersionBeforeOpensAndIsNotTakenForCurrent(
            _ article: Bool, _ tag: String, _ conflict: Bool
        ) throws {
            let old = article ? readArticle("Mine") : read("Mine")
            try outbox.save(old, in: account.context)
            let model = try open(article ? readArticle("Theirs") : read("Theirs", tag: tag))
            #expect(model.draft.text == "Mine")
            #expect(model.serverConflict == conflict)

            let same = try open(article ? readArticle("Mine") : read("Mine", tag: "3"))
            #expect(!same.serverConflict)
            #expect(!same.asksBeforeClosing)
        }

        @Test func aRestoredDraftIsComparedWithTheServer() async throws {
            try open(read("Old")).draft.text = "Mine"
            func restored() throws -> PostComposer {
                let kept = try #require(try outbox.draft(target: "saved:draft", in: account.context))
                return try #require(session().composer(for: account, draft: kept))
            }
            server.serverDrafts["draft"] = read("Old")
            let current = try restored()
            #expect(current.draft.text == "Mine")
            #expect(current.asksBeforeClosing)
            try await current.compareWithServer(using: server)
            #expect(!current.serverConflict)
            #expect(current.draft.text == "Mine")

            server.serverDrafts["draft"] = read("Newer", tag: "2")
            let old = try restored()
            try await old.compareWithServer(using: server)
            #expect(old.serverConflict)
        }

        @Test func aRestoredArticleIsNotSavedBeforeItWasCompared() async throws {
            try open(readArticle("Old")).draft.text = "Mine"
            let kept = try #require(try outbox.draft(target: "article:article", in: account.context))
            let model = try #require(session().composer(for: account, draft: kept))
            await model.confirm(using: server)
            #expect(model.errorMessage != nil)
            #expect(!model.keepsAtOnce)
            #expect(outbox.sent.isEmpty)

            server.article = readArticle("Newer")
            await model.confirm(using: server)
            #expect(model.serverConflict)
            #expect(outbox.sent.isEmpty)
        }

        // MARK: Discarding

        @Test func discardingLeavesTheServerWithTheVersionThatWasOpened() async throws {
            server.serverDrafts["draft"] = read("Old", article: true)
            let model = try open(read("Old", article: true))
            model.draft.text = "New"
            #expect(!model.autosaves)
            await model.autosave(using: server)
            #expect(server.serverDrafts["draft"]?.text == "Old")
            await model.discard(using: server)
            #expect(model.isFinished)
            #expect(server.serverDrafts["draft"]?.text == "Old")
            #expect(outbox.rows.isEmpty)
            #expect(outbox.sent.isEmpty)
        }

        @Test func anArticleBegunHereIsSavedInPausesAndDeletedEverywhere() async throws {
            var draft = PostDraft()
            draft.article = ArticleDraft(title: "Trip")
            let model = try open(draft)
            await model.autosave(using: server)
            #expect(model.isOnServer)
            model.draft.text = "More"
            #expect(model.autosaves)
            await model.autosave(using: server)
            #expect(server.serverDrafts["begun"]?.text == "More")
            #expect(!model.hidesChanges)

            server.fails = true
            await model.discard(using: server)
            #expect(!model.isFinished)
            #expect(model.errorMessage != nil)
            server.fails = false
            await model.discard(using: server)
            #expect(model.isFinished)
            #expect(server.serverDrafts.isEmpty)
            #expect(outbox.rows.isEmpty)
        }

        @Test func anArticleThatWasSavedInAPauseLeavesNoCopyHere() async throws {
            var draft = PostDraft()
            draft.article = ArticleDraft(title: "Trip")
            let model = try open(draft)
            await model.autosave(using: server)
            model.leave()
            #expect(outbox.rows.isEmpty)
            #expect(server.serverDrafts["begun"] != nil)
        }

        // MARK: Empty composers

        @Test(arguments: ["", "@zoe @bob@two.example "])
        func anEmptyComposerLeavesNothing(_ mentions: String) throws {
            var draft = PostDraft(replyTo: mentions.isEmpty ? nil : "post")
            draft.text = mentions
            let model = try open(draft)
            model.draft.visibility = .private
            #expect(!outbox.rows.isEmpty)
            model.leave()
            #expect(outbox.rows.isEmpty)
            #expect(model.isFinished)
        }

        @Test func anEmptyDraftOfAnEarlierTimeDoesNotSetTheDefaults() throws {
            var earlier = PostDraft()
            earlier.visibility = .private
            try outbox.save(earlier, in: account.context)
            #expect(try open(PostDraft()).draft.visibility == .public)
            #expect(outbox.rows.map(\.visibility) == [.public])
        }

        @Test func aDraftWithTextStaysWhenItsComposerIsSwipedAway() throws {
            let model = try open(PostDraft())
            model.draft.text = "Begun"
            model.leave()
            #expect(!model.isFinished)
            #expect(try open(PostDraft()).draft.text == "Begun")
        }

        @Test func anUnchangedServerDraftLeavesNothing() throws {
            let model = try open(read("Old"))
            model.leave()
            #expect(outbox.rows.isEmpty)
        }
    }

    /// Keeps a draft for each target, as the store of the app does.
    private nonisolated final class StoringOutbox: PostOutbox {
        private let state = Mutex<(rows: [PostDraft], sent: [PostDraft])>(([], []))
        var rows: [PostDraft] { state.withLock { $0.rows } }
        var sent: [PostDraft] { state.withLock { $0.sent } }

        func draft(target: String, in context: ReaderContext) throws -> PostDraft? {
            rows.first { $0.storageTarget == target }
        }
        func draft(replyTo: String?, in context: ReaderContext) throws -> PostDraft? {
            try draft(target: replyTo ?? "", in: context)
        }
        func save(_ draft: PostDraft, in context: ReaderContext) throws {
            // The table has one draft for a target.
            guard !rows.contains(where: { $0.storageTarget == draft.storageTarget && $0.id != draft.id }) else {
                throw CocoaError(.fileWriteFileExists)
            }
            state.withLock {
                $0.rows.removeAll { $0.id == draft.id }
                $0.rows.append(draft)
            }
        }
        func send(_ draft: PostDraft, in context: ReaderContext) throws {
            state.withLock {
                $0.rows.removeAll { $0.id == draft.id }
                $0.sent.append(draft)
            }
        }
        func discard(_ id: String, in context: ReaderContext) { state.withLock { $0.rows.removeAll { $0.id == id } } }
        func uploadCover(_ media: DraftMedia, draftID: String, in context: ReaderContext) async throws -> String {
            "cover"
        }
        func recover(_ id: String, in context: ReaderContext) throws -> PostDraft { throw CancellationError() }
        func retry(_ id: String, in context: ReaderContext) {}
        func cancel(_ id: String, in context: ReaderContext) {}
        func hasWork(in context: ReaderContext) -> Bool { false }
        @concurrent func stage(_ url: URL, mimeType: String, in context: ReaderContext) async throws -> DraftMedia {
            throw CocoaError(.fileReadUnknown)
        }
        @concurrent func copy(of media: DraftMedia) async throws -> URL { throw CocoaError(.fileReadNoSuchFile) }
        func observe(in context: ReaderContext) -> AsyncThrowingStream<[QueuedPost], any Error> {
            AsyncThrowingStream { $0.finish() }
        }
    }
#endif
