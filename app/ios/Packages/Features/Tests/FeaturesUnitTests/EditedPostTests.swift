import Domain
import Foundation
import Testing

@testable import Features

#if DEBUG
    /// The composer with a post that the server has: what it lets its author change, and what it sends.
    @MainActor
    struct EditedPostTests {
        private let account = SessionModelsTests.account("one")
        private let outbox = StoringOutbox()
        private let server = StubSocial()

        private func post(_ text: String, media: [String] = []) -> PostDraft {
            var draft = PostDraft()
            draft.editingPostID = "post"
            draft.text = text
            draft.language = "en"
            draft.savedMedia = media.map {
                var saved = SavedMedia(id: $0, description: "")
                saved.fromPost = true
                return saved
            }
            return draft
        }

        /// A session of its own is what a relaunch leaves: only the outbox remembers.
        private func session(_ outbox: StoringOutbox? = nil) -> ReaderSession {
            ReaderSession(
                instanceLookup: StubLookup(answers: []), sync: nil, serverStore: NoServer(),
                accountManager: ChangingAccounts([account]), outbox: outbox ?? self.outbox)
        }

        private func open(_ draft: PostDraft, in outbox: StoringOutbox? = nil) throws -> PostComposer {
            try #require(try session(outbox).openComposer(for: account, draft: draft))
        }

        @Test func theAuthorIsOfferedToEditAPostOfMediaAlone() {
            var post = Post(id: "p", accountID: "me", createdAt: .now, content: [])
            post.media = [MediaAttachment(id: "a", kind: .image, description: nil, preview: nil, blurhash: nil)]
            let menu = PostMenu(
                post: post, author: StubSocial.person("me"), viewerID: "me", contentVisible: true, writes: true,
                pending: false, mutesServers: true)
            #expect(menu.groups.joined().map(\.choice).contains(.edit))
        }

        @Test func thePostNeedsATextOrMedia() throws {
            let model = try open(post("Text", media: ["a"]))
            model.draft.text = ""
            #expect(model.canSend)
            model.send()
            #expect(outbox.sent.map(\.text) == [""])
            #expect(outbox.sent.map(\.editingPostID) == ["post"])
            #expect(outbox.sent.first?.savedMedia?.map(\.id) == ["a"])

            let empty = try open(post("", media: ["a"]))
            empty.draft.savedMedia = []
            #expect(!empty.canSend)
        }

        @Test func everyChangeIsAskedAboutAndSent() async throws {
            let changes: [(String, (inout PostDraft) -> Void)] = [
                ("the quote", { $0.removesQuote = true }), ("the order", { $0.moveAttachment("a", by: 1) }),
                ("a description", { $0.savedMedia?[0].description = "A bird" }),
                ("the mark", { $0.sensitive = true }), ("an attachment", { $0.savedMedia?.removeLast() }),
                (
                    "a new attachment",
                    { $0.media.append(DraftMedia(id: "new", name: "new.png", mimeType: "image/png")) }
                ),
            ]
            for (name, change) in changes {
                let outbox = StoringOutbox()
                var quoting = post("Text", media: ["a", "b"])
                quoting.quotesPost = true
                let model = try open(quoting, in: outbox)
                #expect(!model.asksBeforeClosing, "\(name)")
                change(&model.draft)
                #expect(model.asksBeforeClosing && model.keeping == .changes, "\(name)")
                let expected = model.draft.content
                #expect(await model.keep(using: server), "\(name)")
                #expect(outbox.sent.map(\.content) == [expected], "\(name)")
            }
        }

        @Test func anEditTakesAttachmentsUpToTheLimit() throws {
            let model = try open(post("Text", media: ["a", "b", "c"]))
            #expect(model.attachmentRoom == 1)
            model.draft.media = [DraftMedia(id: "new", name: "new.png", mimeType: "image/png")]
            #expect(!model.canAttach)
            model.draft.savedMedia?.removeFirst()
            #expect(model.canAttach)
        }

        /// The edit of a post is no draft of the server.
        @Test func anEditIsOnlySent() throws {
            let model = try open(post("Text"))
            model.draft.text = "New"
            #expect(model.canSend)
            #expect(!model.canSaveOnServer)
        }

        @Test func aPostWithoutALanguageKeepsNone() throws {
            var source = post("Text")
            source.language = ""
            let model = try open(source)
            #expect(model.language.isEmpty)
            #expect(!model.asksBeforeClosing)
            model.draft.text = "New"
            model.send()
            #expect(outbox.sent.count == 1)
            #expect(outbox.sent.allSatisfy { ["", "und"].contains($0.language) })
        }

        @Test func anEditOfAnOlderVersionGoesOnOnlyWhenThePersonKeepsIt() async throws {
            try open(post("Old", media: ["a"])).draft.text = "Mine"
            let kept = try #require(outbox.rows.first)
            let model = try #require(session().composer(for: account, draft: kept))
            server.editedPost = post("Newer", media: ["a"])
            try await model.compareWithServer(using: server)
            #expect(model.serverConflict)
            #expect(!model.canSend)
            #expect(model.keeping == nil)
            await model.confirm(using: server)
            #expect(outbox.sent.isEmpty)

            model.keepEdits()
            #expect(!model.serverConflict)
            #expect(model.draft.text == "Mine")
            #expect(model.canSend)
            #expect(model.asksBeforeClosing)
            model.send()
            #expect(outbox.sent.map(\.text) == ["Mine"])
        }

        @Test func anEditThatIsRestoredGoesOnWhileThePostIsTheSame() async throws {
            try open(post("Old")).draft.removesQuote = true
            let kept = try #require(outbox.rows.first)
            let model = try #require(session().composer(for: account, draft: kept))
            server.editedPost = post("Old")
            try await model.compareWithServer(using: server)
            #expect(!model.serverConflict)
            #expect(model.draft.removesQuote == true)
            #expect(model.keeping == .changes)
        }

        // MARK: A target that is gone

        private func targeted(quote: Bool) -> PostDraft {
            var draft = PostDraft(replyTo: quote ? nil : "gone")
            if quote {
                draft.quoteID = "gone"
                draft.quoteIsRemote = true
            }
            draft.text = "Still here"
            draft.language = "en"
            draft.visibility = .unlisted
            draft.serverID = "draft"
            draft.serverETag = "1"
            return draft
        }

        @Test(arguments: [true, false])
        func aDraftWhoseTargetIsGoneIsRidOfItAndUsedAgain(_ quote: Bool) async throws {
            let uses: [(String, (PostComposer) -> Void)] = [
                ("sent", { $0.send() }), ("saved", { $0.saveOnServer() }),
                ("scheduled", { $0.schedule(at: .now.addingTimeInterval(86_400)) }),
            ]
            server.previewFailure = .notFound
            for (name, use) in uses {
                let outbox = StoringOutbox()
                let model = PostComposer(account: account, outbox: outbox, draft: targeted(quote: quote)) {}
                #expect(!model.canRemoveTarget, "\(name): nothing is known of the post yet")
                await model.restoreSource(using: server)
                #expect(model.canRemoveTarget, "\(name)")
                model.removeTarget()
                #expect(!model.canRemoveTarget && !model.targetUnavailable, "\(name)")
                #expect(model.targetID == nil, "\(name)")
                #expect(model.canSend && model.canSaveOnServer, "\(name)")
                use(model)
                #expect(outbox.sent.map(\.text) == ["Still here"], "\(name)")
                #expect(outbox.sent.allSatisfy { $0.quoteID == nil && $0.replyTo == nil }, "\(name)")
                #expect(outbox.sent.map(\.serverID) == ["draft"], "\(name)")
            }
        }

        @Test func aTargetThatCannotBeReadNowIsNotGone() async {
            let model = PostComposer(account: account, outbox: outbox, draft: targeted(quote: true)) {}
            await model.restoreSource(using: server)
            #expect(!model.canRemoveTarget)
            #expect(model.targetID == "gone")
        }
    }
#endif
