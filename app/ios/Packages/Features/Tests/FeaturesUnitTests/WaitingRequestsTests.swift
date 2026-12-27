import Domain
import Foundation
import Testing

@testable import Features

/// What waits for the reader above the notifications, and the answers that a notification offers.
@MainActor
struct WaitingRequestsTests {
    private let server = StubSocial()
    private let waiting = WaitingRequests()

    private var held: [Int64] { [waiting.held.accounts, waiting.held.notifications] }

    private func item(_ id: String, _ kind: String, interaction: String? = nil) -> NotificationItem {
        var item = NotificationItem(id: id, kind: kind, createdAt: .now, isRead: true, account: StubSocial.person("a"))
        item.details.interactionID = interaction
        return item
    }

    @Test func whatIsHeldBackIsCountedAndFollowsTheStream() async {
        let feeds = StubFeeds()
        server.feeds = feeds
        let model = server.model
        server.held = (2, 5)
        await waiting.load(from: model)
        #expect(held == [2, 5])

        let following = Task { await waiting.follow(model) }
        server.held = (3, 9)
        feeds.outdated.continuation.yield()
        #expect(await eventually { held == [3, 9] })

        // Without an answer the last count stays.
        server.held = nil
        feeds.outdated.continuation.yield()
        feeds.outdated.continuation.finish()
        await following.value
        #expect(held == [3, 9])
    }

    @Test func onlyWhatStillWaitsHasItsAnswers() async {
        server.people = ["a"]
        server.interactions = [AccountRequest(id: "reply", account: StubSocial.person("b"), kind: "reply", post: nil)]
        await waiting.load(from: server.model)
        #expect(waiting.isPending(item("1", "follow_request")))
        #expect(waiting.isPending(item("2", "reply_request", interaction: "reply")))
        #expect(!waiting.isPending(item("3", "quote_request", interaction: "answered")))
    }

    @Test func aRequestOnALaterPageHasItsAnswersToo() async {
        server.people = ["e", "d", "c", "b", "a"]
        await waiting.load(from: server.model)
        #expect(waiting.isPending(item("1", "follow_request")))
        #expect(waiting.follows.count == 5)
        #expect(!waiting.hasMoreFollows)
    }

    /// A request that arrived together with something newer is read too, and all are when the app is back.
    @Test func theRequestsAreReadAgainForEveryNewOne() {
        func occasion(_ items: [NotificationItem], isOnScreen: Bool = true) -> WaitingRequests.Occasion {
            WaitingRequests.Occasion(isOnScreen: isOnScreen, answers: 0, items: items)
        }
        let before = occasion([item("1", "follow_request")])
        #expect(before == occasion([item("2", "favourite"), item("1", "follow_request")]))
        #expect(before != occasion([item("3", "favourite"), item("2", "follow_request"), item("1", "follow_request")]))
        #expect(before != occasion([item("1", "follow_request")], isOnScreen: false))
    }
}
