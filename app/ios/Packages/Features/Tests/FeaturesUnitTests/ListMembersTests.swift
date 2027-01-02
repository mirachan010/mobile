import Domain
import Foundation
import Testing

@testable import Features

/// Whom the reader can put into a list: themselves, and the accounts that they follow (#363).
struct ListMembersTests {
    private let own = Account(
        SignedInAccount(
            origin: URL(string: "https://example.org")!, accountID: "me", username: "yuki", displayName: "Snow"))
    private let other = Account(id: "other", displayName: [], handle: "@sora", avatar: nil)

    private func choices(_ found: [Account], _ query: String) -> [String] {
        ListMembers.choices(found, own: own, address: "@yuki@example.org", query: query).map(\.id)
    }

    @Test func theReaderIsThereWithoutASearch() {
        #expect(choices([other], "") == ["me", "other"])
        #expect(choices([], "") == ["me"])
        #expect(choices([other, own], "") == ["me", "other"])
    }

    @Test(arguments: ["yuki", "YU", "@yuki", "@yuki@example.org", "snow"])
    func aSearchForTheReaderFindsThem(_ query: String) {
        #expect(choices([other], query) == ["me", "other"])
    }

    @Test func aSearchForSomeoneElseLeavesTheReaderOut() {
        #expect(choices([other], "sora") == ["other"])
    }

    @Test func theReaderNeedsNoFollowAndTheOthersDo() {
        func allows(_ id: String, member: Bool = false, query: String = "", follows: Bool? = nil) -> Bool {
            ListMembers.allows(id, reader: "me", isMember: member, query: query, follows: follows)
        }
        for query in ["", "yuki"] {
            for member in [true, false] {
                #expect(allows("me", member: member, query: query))
                #expect(allows("me", member: member, query: query, follows: false))
            }
        }
        #expect(allows("other"))
        #expect(allows("other", query: "sora", follows: true))
        #expect(!allows("other", query: "sora", follows: false))
        #expect(allows("other", member: true, query: "sora", follows: false))
    }

    @Test func aServerThatTakesNoOwnAccountIsNotSaidToWantAFollow() {
        let refusal = NotFollowed(title: "You have to follow this account.")
        let own = ListMembers.failure(refusal, of: "me", reader: "me")
        #expect(!own.isEmpty && own != refusal.title)
        #expect(ListMembers.failure(refusal, of: "other", reader: "me") == refusal.title)
        let offline = ListMembers.failure(TimelineLoadError.unreachable, of: "me", reader: "me")
        #expect(!offline.isEmpty && offline != own)
    }
}
