import Domain
import Foundation
import SwiftUI
import Testing

@testable import Features

/// A post says who sees it by an icon beside its time, wherever it is shown (#288).
@MainActor
struct PostAudienceTests {
    private func post(_ visibility: PostVisibility?, event: String? = nil) -> Post {
        var post = Post(
            id: "1", accountID: "author", visibility: visibility, createdAt: Date(timeIntervalSince1970: 0),
            content: [])
        post.eventID = event
        return post
    }

    @Test(arguments: PostVisibility.allCases)
    func everyVisibilityHasItsOwnIconAndName(_ visibility: PostVisibility) throws {
        let audience = try #require(PostAudience(post(visibility)))
        #expect(audience == .visibility(visibility))
        #expect(UIImage(systemName: audience.symbol) != nil)
        for other in PostVisibility.allCases where other != visibility {
            #expect(other.symbol != visibility.symbol)
            #expect(other.title != visibility.title)
        }
    }

    @Test func aDirectPostBearsTheIconOfTheDirectMessages() {
        #expect(PostVisibility.direct.symbol == TopLevelDestination.directMessages.systemImage)
    }

    @Test func theBoardOfAnEventStandsForItsVisibility() {
        #expect(PostAudience(post(.direct, event: "event")) == .board)
    }

    @Test func aPostWithoutItsAudienceHasNoIcon() throws {
        #expect(PostAudience(post(nil)) == nil)
        // As the store of an older version of the app kept it.
        var json = try #require(
            JSONSerialization.jsonObject(with: JSONEncoder().encode(post(.public))) as? [String: Any])
        #expect(json.removeValue(forKey: "storedVisibility") != nil)
        let old = try JSONDecoder().decode(Post.self, from: JSONSerialization.data(withJSONObject: json))
        #expect(PostAudience(old) == nil)
        #expect(old.visibility == .direct)
    }

    /// The row of `post` as it is drawn.
    private func drawn(_ post: Post, compact: Bool, focused: Bool) throws -> Data {
        let item = TimelineItem(id: "1", post: post, author: StubSocial.person("author"))
        var view = PostView(
            item: item, isContentOpen: false, isMediaShown: false, toggleContent: {}, toggleMedia: {})
        view.isCompact = compact
        view.isFocused = focused
        let image = try #require(ImageRenderer(content: view.frame(width: 390)).cgImage)
        return try #require(image.dataProvider?.data as Data?)
    }

    @Test(arguments: [(false, false), (true, false), (false, true)])
    func everyLayoutOfAPostDrawsIt(compact: Bool, focused: Bool) throws {
        let rows = try ([nil] + PostVisibility.allCases.map(Optional.some)).map {
            try drawn(post($0), compact: compact, focused: focused)
        }
        #expect(Set(rows).count == rows.count)
        #expect(try drawn(post(.public), compact: compact, focused: focused) == rows[1])
    }

    @Test func aQuotedPostDrawsItsOwn() throws {
        func card(_ visibility: PostVisibility) throws -> Data {
            let item = TimelineItem(id: "1", post: post(visibility), author: StubSocial.person("author"))
            let card = PostContextCard(quote: PostQuote(state: "accepted", source: item))
            let image = try #require(ImageRenderer(content: card.frame(width: 390)).cgImage)
            return try #require(image.dataProvider?.data as Data?)
        }
        #expect(try card(.public) != card(.private))
    }
}
