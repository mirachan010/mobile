import Domain
import Foundation
import Testing

@testable import Features

/// What a profile offers of the follow, the notifications of posts and the mute.
@MainActor
struct ProfileControlTests {
    private func relationship(
        following: Bool = false, requested: Bool = false, subscribed: Bool = false, awaits: Bool? = nil,
        muting: Bool = false
    ) -> Relationship {
        var value = Relationship(
            following: following, requested: requested, followsYou: false, muting: muting, blocking: false,
            subscribed: subscribed)
        value.awaitsSubscription = awaits
        return value
    }

    private func choices(_ relationship: Relationship, remote: Bool) -> [ProfileChoice] {
        ProfileMenu(
            relationship: relationship, server: remote ? "other.example" : nil, pending: false, isRemote: remote
        ).groups.joined().map(\.choice)
    }

    /// What the menu offers of the notifications of new posts.
    private func subscriptions(_ relationship: Relationship, remote: Bool) -> [ProfileChoice] {
        let all: [RelationshipAction] = [.subscribe, .unsubscribe, .subscribeOnceAccepted]
        return choices(relationship, remote: remote).filter { all.map(ProfileChoice.change).contains($0) }
    }

    /// The server refuses to subscribe to an account of another server without a follow.
    @Test func anAccountOfAnotherServerIsSubscribedToWithAFollow() {
        #expect(subscriptions(relationship(), remote: true) == [])
        #expect(subscriptions(relationship(following: true), remote: true) == [.change(.subscribe)])
        #expect(
            subscriptions(relationship(following: true, subscribed: true), remote: true) == [.change(.unsubscribe)])
    }

    @Test func aSubscriptionIsAskedForWithAFollowThatWaits() {
        #expect(subscriptions(relationship(requested: true), remote: true) == [.change(.subscribeOnceAccepted)])
        #expect(
            subscriptions(relationship(requested: true, awaits: true), remote: true) == [.change(.unsubscribe)])
    }

    @Test func anAccountOfThisServerIsSubscribedToWithoutAFollow() {
        for value in [relationship(), relationship(following: true), relationship(requested: true)] {
            #expect(subscriptions(value, remote: false) == [.change(.subscribe)])
        }
        #expect(subscriptions(relationship(subscribed: true), remote: false) == [.change(.unsubscribe)])
    }

    @Test(arguments: [true, false]) func whetherBoostsShowIsChosenWhileARequestWaits(remote: Bool) {
        #expect(choices(relationship(requested: true), remote: remote).contains(.boosts(false)))
        #expect(!choices(relationship(), remote: remote).contains(.boosts(false)))
    }

    @Test func anAccountThatHasMovedCanOnlyBeLeft() {
        var moved = ProfileDetails()
        moved.moved = StubSocial.person("new")
        #expect(ProfileScreen.offersFollow(following: true, restricted: false, details: moved))
        #expect(!ProfileScreen.offersFollow(following: false, restricted: false, details: moved))
        #expect(ProfileScreen.offersFollow(following: false, restricted: false, details: ProfileDetails()))
        #expect(!ProfileScreen.offersFollow(following: false, restricted: true, details: ProfileDetails()))
        #expect(ProfileScreen.offersFollow(following: true, restricted: true, details: moved))
    }

    // MARK: Posts and events

    @Test func aProfileShowsItsPostsWithOrWithoutBoosts() {
        for boosts in [true, false] {
            #expect(
                ProfileScreen.feed(of: "a", scope: .media, boosts: boosts) == .accountPosts("a", .media, boosts: boosts)
            )
        }
        // Neither list has boosts, so that both choices are one list.
        for scope in [ProfileScope.articles, .tagged("cats")] {
            #expect(!scope.hasBoosts)
            #expect(
                ProfileScreen.feed(of: "a", scope: scope, boosts: false)
                    == ProfileScreen.feed(of: "a", scope: scope, boosts: true))
        }
    }

    /// Events stay on the server of their organizer.
    @Test func onlyAnAccountOfThisServerLeadsToItsEvents() {
        func offers(_ handle: String) -> Bool {
            ProfileScreen.offersEvents(
                of: AccountProfile(
                    account: Account(id: "a", displayName: [], handle: handle, avatar: nil), bio: [], followers: nil,
                    following: nil, locked: false, sourceName: "", sourceBio: nil))
        }
        #expect(offers("@yuki"))
        #expect(!offers("@yuki@far.example"))
    }

    // MARK: Mute

    @Test func onlyAMutedAccountHasAMuteToChange() {
        #expect(choices(relationship(muting: true), remote: false).contains(.changeMute))
        #expect(!choices(relationship(), remote: false).contains(.changeMute))
    }

    @Test func aChangeOfTheNotificationsKeepsTheEndOfTheMute() {
        let now = Date(timeIntervalSince1970: 1_800_000_000)
        var change = MuteChange(MuteDetails(hideNotifications: true, expiresAt: now.addingTimeInterval(600)))
        #expect(change.hideNotifications)
        #expect(change.action(at: now) == nil)
        change.hideNotifications = false
        #expect(change.action(at: now) == .mute(seconds: 600, hideNotifications: false))
        // Zero seconds would mute for good.
        #expect(change.action(at: now.addingTimeInterval(900)) == .mute(seconds: 1, hideNotifications: false))
        change.duration = .seconds(0)
        #expect(change.action(at: now) == .mute(seconds: 0, hideNotifications: false))
    }

    @Test func aMuteForGoodStartsAsOne() {
        var change = MuteChange(MuteDetails(hideNotifications: false, expiresAt: nil))
        #expect(!change.hideNotifications)
        #expect(change.action() == nil)
        change.duration = .seconds(3600)
        #expect(change.action() == .mute(seconds: 3600, hideNotifications: false))
    }

    @Test func theDurationOfAnUnknownMuteIsChosenAndNotGuessed() {
        var change = MuteChange(nil)
        #expect(change.duration == nil)
        change.hideNotifications = false
        #expect(change.action() == nil)
        change.duration = .seconds(3600)
        #expect(change.action() == .mute(seconds: 3600, hideNotifications: false))
    }
}
