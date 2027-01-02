import Domain
import Foundation
import Testing

/// The address of a page of the web, as it is typed or pasted into the search (#358).
struct WebAddressTests {
    private let origin = URL(string: "https://my.example")!

    @Test(arguments: [
        "", "yuki", "@yuki@my.example", "my.example/@yuki/status/1", "see https://my.example/@yuki/status/1",
        "ftp://my.example/file", "https://", "https://yuki@my.example/1", "https://yuki:secret@my.example/1",
    ])
    func whatIsNoAddressIsSearchedFor(_ text: String) {
        #expect(WebAddress(text) == nil)
    }

    @Test func thePageOfAPostOfThisServerNamesIt() throws {
        func post(_ text: String) throws -> String? { try #require(WebAddress(text)).postID(on: origin) }
        #expect(try post("https://my.example/@yuki/status/01a2") == "01a2")
        #expect(try post("  https://MY.example/@sora@far.example/status/01a2\n") == "01a2")
        #expect(try post("https://my.example/@yuki/status/01a2?from=share#top") == "01a2")
        #expect(try post("https://far.example/@yuki/status/01a2") == nil)
        #expect(try post("https://my.example:8443/@yuki/status/01a2") == nil)
        #expect(try post("https://my.example/@yuki") == nil)
        #expect(try post("https://my.example/@yuki/status/..") == nil)
        #expect(try post("https://my.example/ap/objects/01a2") == nil)
    }

    @Test(arguments: [
        ("https://far.example", true), ("https://far.example/", true), ("https://far.example/@yuki", true),
        ("https://far.example/@yuki/1", false), ("https://far.example/notes/1", false),
        ("https://far.example/users/yuki", false),
    ])
    func onlyAHandleAloneIsSurelyAnAccount(_ text: String, _ account: Bool) throws {
        #expect(try #require(WebAddress(text)).namesAccount == account)
    }

    /// `uri` of `lookupStatus` is an `https` URL.
    @Test func aPostIsLookedUpByItsSecureAddress() throws {
        #expect(
            try #require(WebAddress("http://far.example/@yuki/1?a=b")).lookupURI == "https://far.example/@yuki/1?a=b")
        #expect(try #require(WebAddress("https://far.example/notes/1")).lookupURI == "https://far.example/notes/1")
    }
}
