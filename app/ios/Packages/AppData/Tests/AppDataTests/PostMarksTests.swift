import API
import Domain
import Foundation
import GRDB
import Testing

@testable import AppData

/// What a list says of a post, a filter that folds it or a hashtag that brought it, is said there and nowhere else.
struct PostMarksTests {
    private let context = ReaderContext(origin: ReaderContext.test.origin, accountID: "reader")
    private let store: TimelineStore
    private let sync: TimelineSync
    private let marks = PostMarks(filterTitles: ["word"], quoteFilter: "Sports", followedTags: ["cats"])

    init() throws {
        store = try TimelineStore.inMemory()
        sync = TimelineSync(store: store, source: StubServer(pageSize: 10))
    }

    private func post(_ marks: PostMarks = PostMarks(), id: String = "p") -> Post {
        var post = StubServer.post(id)
        let quoted = TimelineItem(id: "q", post: StubServer.post("q"), author: StubServer.author)
        post.quote = PostQuote(state: "accepted", source: quoted)
        post.marks = marks
        return post
    }

    private func page(_ posts: Post...) -> PostPage {
        PostPage(posts: posts, accounts: [StubServer.author], entryIDs: [posts[0].id], nextCursor: nil)
    }

    private func shown(_ timeline: PublicTimeline) async throws -> PostMarks? {
        try await store.snapshot(of: timeline, in: context).items.first?.post.marks
    }

    private func shown(_ feed: SocialFeed) async throws -> PostMarks? {
        try await store.writer.read { [context] db in
            guard case .post(let item) = try TimelineStore.socialPage(db, feed: feed, in: context).entries.first
            else { return nil }
            return item.post.marks
        }
    }

    private func list(_ post: Post, in feed: SocialFeed) async throws {
        try await store.writeSocial(
            SocialPage(entries: [.post(TimelineItem(id: post.id, post: post, author: StubServer.author))]),
            feed: feed, cursor: nil, asked: 0, in: context)
    }

    /// Writes the thread of `post` as the server answered it.
    private func read(_ post: Post) async throws {
        try await store.write(
            thread: ThreadContext(posts: [], accounts: [], ancestorIDs: [], descendantIDs: []), post: page(post),
            of: post.id, asked: 0, in: context)
    }

    @Test func answersFromElsewhereLeaveTheMarksOfHome() async throws {
        try await sync.apply(.update(page(post(marks))), to: .home, in: context)
        #expect(try await shown(.home) == marks)

        await sync.apply(.post(page(post())), in: context)
        try await sync.apply(.update(page(post())), to: .local, in: context)
        try await sync.apply(.edit(page(post())), to: .local, in: context)
        try await list(post(), in: .bookmarks)
        try await read(post())

        #expect(try await shown(.home) == marks)
        #expect(try await shown(.local) == PostMarks())
        #expect(try await shown(.bookmarks) == PostMarks())
        #expect(try await store.thread(of: "p", in: context).items.first?.post.marks == PostMarks())
    }

    @Test func theMarksOfAThreadAProfileOrANotificationStayThere() async throws {
        try await sync.apply(.update(page(post())), to: .home, in: context)
        try await read(post(PostMarks(filterTitles: ["thread"])))
        try await list(post(PostMarks(filterTitles: ["profile"])), in: .accountPosts("author"))
        try await store.receive(
            ServerNotification(
                id: "n", kind: "mention", createdAt: .now, isRead: false, account: StubServer.author,
                status: page(post(PostMarks(filterTitles: ["notification"])))), in: context)

        #expect(try await shown(.home) == PostMarks())
        #expect(try await store.thread(of: "p", in: context).items.first?.post.filterTitles == ["thread"])
        #expect(try await shown(.accountPosts("author"))?.filterTitles == ["profile"])
        #expect(
            try await store.notifications(in: context).items.first?.status?.post.filterTitles == ["notification"])
    }

    @Test func aBoostHasMarksOfItsOwn() async throws {
        var boost = StubServer.post("r")
        boost.boostOf = "p"
        boost.filterTitles = ["word"]
        try await sync.apply(.update(page(post())), to: .home, in: context)
        try await sync.apply(.update(page(boost, post())), to: .home, in: context)
        let items = try await store.snapshot(of: .home, in: context).items
        #expect(items.map(\.id) == ["r", "p"])
        #expect(items.map(\.post.filterTitles) == [["word"], nil])
    }

    /// An edit can bring a filtered word or take it away. The stream of Home judges for the lists too.
    @Test func theStreamJudgesAnEditedPostWhereItsFiltersApply() async throws {
        let list = SocialFeed.list("friends")
        var boost = StubServer.post("r")
        boost.boostOf = "p"
        try await sync.apply(.update(page(post(PostMarks(followedTags: ["cats"])))), to: .home, in: context)
        try await sync.apply(.update(page(boost, post())), to: .home, in: context)
        try await sync.apply(.update(page(post())), to: .local, in: context)
        try await self.list(post(), in: list)

        try await sync.apply(.edit(page(post(PostMarks(filterTitles: ["word"])))), to: .home, in: context)
        let items = try await store.snapshot(of: .home, in: context).items
        #expect(items.map(\.post.filterTitles) == [["word"], ["word"]])
        #expect(items.last?.post.followedTags == ["cats"])
        #expect(try await shown(list)?.filterTitles == ["word"])
        #expect(try await shown(.local) == PostMarks())

        try await sync.apply(.edit(page(post())), to: .home, in: context)
        #expect(
            try await store.snapshot(of: .home, in: context).items.last?.post.marks == .init(followedTags: ["cats"]))
        #expect(try await shown(list) == PostMarks())
    }

    @Test func aLateAnswerDoesNotTakeAMarkOfTheStreamAway() async throws {
        try await store.journal.asking { asked in
            try await sync.apply(.update(page(post(marks))), to: .home, in: context)
            try await store.write(
                .init(pages: [page(post())], before: [], metAt: nil), of: .home, asked: asked, in: context)
        }
        #expect(try await shown(.home) == marks)
    }

    @Test func deletingPruningAndForgettingLeaveNoMarks() async throws {
        func count() async throws -> Int? {
            try await store.writer.read { try Int.fetchOne($0, sql: "SELECT COUNT(*) FROM postMarks") }
        }
        for id in ["p1", "p2", "p3"] {
            try await sync.apply(.update(page(post(marks, id: id))), to: .home, in: context)
        }
        try await sync.apply(.delete("p3"), to: .home, in: context)
        #expect(try await count() == 2)
        try await sync.prune(maxEntries: 1)
        #expect(try await count() == 1)
        try await sync.forget(context)
        #expect(try await count() == 0)
    }

    /// The records of earlier versions had the marks in them, whichever list they were from.
    @Test func anEarlierStoreShowsNoMarkOfAnotherPlace() async throws {
        let directory = try RelaunchTests.Directory()
        do {
            let queue = try DatabaseQueue(path: directory.store.path(percentEncoded: false))
            try TimelineStore.migrator.migrate(queue, upTo: "v11: timelines cut short")
            let encoder = JSONEncoder()
            let records = [post(marks, id: "marked"), post(id: "plain")]
            try await queue.write { [context] db in
                for record in records {
                    try db.execute(
                        sql: "INSERT INTO post VALUES (?, ?, ?, NULL, ?)",
                        arguments: [context.key, record.id, record.accountID, try encoder.encode(record)])
                }
                try db.execute(
                    sql: "INSERT INTO account VALUES (?, ?, ?)",
                    arguments: [context.key, StubServer.author.id, try encoder.encode(StubServer.author)])
                for (timeline, ids) in [("home", ["marked", "plain"]), ("local", ["plain"])] {
                    try db.execute(
                        sql: "INSERT INTO timelineState (context, timeline) VALUES (?, ?)",
                        arguments: [context.key, timeline])
                    for (position, id) in ids.enumerated() {
                        try db.execute(
                            sql: "INSERT INTO timelineEntry VALUES (?, ?, ?, ?)",
                            arguments: [context.key, timeline, position, id])
                    }
                }
            }
            try queue.close()
        }
        let store = try TimelineStore.onDisk(at: directory.store)
        #expect(try await store.snapshot(of: .home, in: context).items.map(\.id) == ["plain"])
        #expect(try await store.snapshot(of: .local, in: context).items.map(\.id) == ["plain"])
        #expect(try await store.pagingState(of: .home, in: context)?.isStale == true)
        #expect(try await store.pagingState(of: .local, in: context)?.isStale == false)
    }
}
