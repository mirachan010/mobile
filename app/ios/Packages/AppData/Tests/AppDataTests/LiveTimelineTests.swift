import API
import Domain
import Foundation
import Testing

@testable import AppData

struct LiveTimelineTests {
    let context = ReaderContext(origin: ReaderContext.test.origin, accountID: "reader")
    let server = StubServer(pageSize: 2)
    let store: TimelineStore
    let sync: TimelineSync

    init() throws {
        store = try TimelineStore.inMemory()
        sync = TimelineSync(store: store, source: server)
    }

    func page(_ post: Post, including extra: [Post] = []) -> PostPage {
        PostPage(posts: [post] + extra, accounts: [StubServer.author], entryIDs: [post.id], nextCursor: nil)
    }

    @Test func repeatedEventsPreserveOlderPagingAndReconnectCatchesUp() async throws {
        server.set(["b", "a", "0"], of: .home, in: context)
        try await sync.apply(.connected, to: .home, in: context)
        for id in ["c", "d", "c"] {
            try await sync.apply(.update(page(StubServer.post(id))), to: .home, in: context)
        }
        #expect(try await store.entryIDs(of: .home, in: context) == ["d", "c", "b", "a"])
        try await sync.loadOlder(.home, in: context)
        #expect(try await store.entryIDs(of: .home, in: context) == ["d", "c", "b", "a", "0"])
        server.set(["e", "d", "c", "b", "a", "0"], of: .home, in: context)
        try await sync.apply(.connected, to: .home, in: context)
        #expect(try await store.entryIDs(of: .home, in: context) == ["e", "d", "c", "b", "a", "0"])
        try await sync.apply(.update(page(StubServer.post("f"))), to: .home, in: context)
        try await sync.prune(maxEntries: 2)
        #expect(try await store.entryIDs(of: .home, in: context) == ["f", "e"])
    }

    @Test(arguments: [true, false])
    func reconnectReplacesTheEntireOverlappingPage(hasTail: Bool) async throws {
        let source = StubServer(pageSize: 3)
        let reader = TimelineSync(store: store, source: source)
        source.set(["a", "b", "c", "d"], of: .home, in: context)
        try await reader.refresh(.home, in: context)
        try await reader.loadOlder(.home, in: context)
        let current = ["new", "a", "c"] + (hasTail ? ["d"] : [])
        source.set(current, of: .home, in: context)
        try await reader.apply(.connected, to: .home, in: context)
        #expect(try await store.entryIDs(of: .home, in: context) == current)
        #expect(try await !store.snapshot(of: .home, in: context).hasOlder)
    }

    @Test func reactionResultsUpdateEveryCachedCopyAndCanBeCleared() async throws {
        var original = StubServer.post("original")
        var boost = StubServer.post("boost")
        boost.boostOf = original.id
        try await sync.apply(.update(page(boost, including: [original])), to: .home, in: context)
        try await sync.apply(.update(page(original)), to: .local, in: context)
        for counts in [[PostReaction(name: "🌱", count: 1, me: true)], []] {
            original.reactions = counts
            try await sync.apply(.edit(page(original)), to: .home, in: context)
            #expect(try await store.snapshot(of: .home, in: context).items.first?.post.reactions == counts)
            #expect(try await store.snapshot(of: .local, in: context).items.first?.post.reactions == counts)
        }
    }

    @Test func deletingAnEmbeddedPostClearsTheQuoteEvenWithoutAStandaloneRecord() async throws {
        let source = StubServer.post("source")
        var post = StubServer.post("quote")
        post.quote = PostQuote(
            state: "accepted", source: TimelineItem(id: source.id, post: source, author: StubServer.author))
        try await sync.apply(.update(page(post)), to: .home, in: context)
        #expect(try await store.snapshot(of: .home, in: context).items.first?.post.quote?.isAvailable == true)
        try await sync.apply(.delete(source.id), to: .home, in: context)
        let quote = try await store.snapshot(of: .home, in: context).items.first?.post.quote
        #expect(quote?.state == "deleted")
        #expect(quote?.author == nil)
        #expect(quote?.postID == nil)
    }

    /// Whether or not the store has the post by itself, and whoever told of the edit.
    @Test(arguments: [true, false], [true, false])
    func anEditReachesTheQuotesOfThePost(isStored: Bool, byStream: Bool) async throws {
        var source = StubServer.post("source")
        var post = StubServer.post("quote")
        post.quote = PostQuote(
            state: "accepted", source: TimelineItem(id: source.id, post: source, author: StubServer.author))
        try await sync.apply(.update(page(post)), to: .home, in: context)
        if isStored { try await sync.apply(.update(page(source)), to: .local, in: context) }
        source.contentWarning = [ContentRun(content: .text("Careful"))]
        source.content = [ContentBlock(kind: .paragraph, runs: [ContentRun(content: .text("Rewritten"))])]
        if byStream {
            try await sync.apply(.edit(page(source)), to: .home, in: context)
        } else {
            await sync.apply(.post(page(source)), in: context)
        }
        let quote = try await store.snapshot(of: .home, in: context).items.first?.post.quote
        #expect(quote?.content.plainText == "Rewritten")
        #expect(quote?.contentWarning?.plainText == "Careful")
        #expect(quote?.state == "accepted")
        #expect(quote?.requiresReveal == true)
        #expect(try await store.entryIDs(of: .home, in: context) == ["quote"])
    }

    @Test func unknownEditsAndDeletionsLeaveNoRecord() async throws {
        let post = StubServer.post("not-seen")
        try await sync.apply(.edit(page(post)), to: .home, in: context)
        #expect(try await store.thread(of: post.id, in: context) == .empty)
        try await sync.apply(.delete(post.id), to: .home, in: context)
        #expect(try await store.thread(of: post.id, in: context) == .empty)
    }

    @Test func editsAndDeletionsReachBoostsAndThreadsOnlyForThisAccount() async throws {
        let post = StubServer.post("original")
        var boost = StubServer.post("boost")
        boost.boostOf = post.id
        let other = ReaderContext(origin: context.origin, accountID: "other")
        for reader in [context, other] {
            try await sync.apply(.update(page(boost, including: [post])), to: .home, in: reader)
            try await sync.apply(.update(page(post)), to: .local, in: reader)
        }
        let posts = StubPostSource()
        posts.setThread(of: post.id)
        let reader = TimelineSync(store: store, source: server, postSource: posts)
        try await reader.refreshThread(of: post.id, in: context)
        var edited = post
        edited.counts.replies = 2
        try await sync.apply(.edit(page(edited)), to: .local, in: context)
        #expect(try await store.snapshot(of: .home, in: context).items.first?.post == edited)
        #expect(try await store.thread(of: post.id, in: context).items.first?.post == edited)
        #expect(try await store.snapshot(of: .home, in: other).items.first?.post == post)
        try await sync.apply(.delete(post.id), to: .local, in: context)
        #expect(try await store.entryIDs(of: .home, in: context).isEmpty)
        #expect(try await store.entryIDs(of: .local, in: context).isEmpty)
        #expect(try await store.thread(of: post.id, in: context).isGone)
        #expect(try await store.snapshot(of: .home, in: other).items.first?.post == post)
    }
}
