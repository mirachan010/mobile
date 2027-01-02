import Domain
import Foundation
import Testing

@testable import Features

/// What the search asks for once it is given an address (#358).
struct SearchInputTests {
    private let address = "https://far.example/@yuki/1"

    /// A server without a search of posts opens a post by its address all the same.
    @Test(arguments: [SearchInput.Scope.accounts, .tags, .posts])
    func anAddressIsLookedUpInEveryScope(_ scope: SearchInput.Scope) {
        for searches in [true, false] {
            let input = SearchInput(text: address, query: " \(address)\n", scope: scope)
            #expect(input.feed(searchesPosts: searches) == .address(address))
        }
    }

    @Test func otherTextIsSearchedForInItsScope() {
        func feed(_ query: String, _ scope: SearchInput.Scope, posts: Bool = true) -> SocialFeed? {
            SearchInput(text: query, query: query, scope: scope).feed(searchesPosts: posts)
        }
        #expect(feed("yuki", .accounts) == .accounts("yuki"))
        #expect(feed("cats", .tags) == .tags("cats"))
        #expect(feed("tea", .posts) == .posts("tea"))
        #expect(feed("tea", .posts, posts: false) == nil)
        #expect(feed(" ", .accounts) == nil)
    }

    @Test func aTypedAddressIsOfferedUntilItIsAskedFor() {
        var input = SearchInput(text: address)
        #expect(input.offersAddress)
        input.query = address
        #expect(!input.offersAddress)
        input.text = "yuki"
        #expect(!input.offersAddress)
    }

    @Test func aPastedAddressIsAskedForAtOnceAndATypedOneIsNot() {
        #expect(SearchInput.isPasted(address, over: ""))
        #expect(SearchInput.isPasted(address, over: "yuki"))
        #expect(!SearchInput.isPasted(address, over: String(address.dropLast())))
        #expect(!SearchInput.isPasted(address, over: address + "2"))
        #expect(!SearchInput.isPasted("yuki and sora", over: ""))
    }
}
