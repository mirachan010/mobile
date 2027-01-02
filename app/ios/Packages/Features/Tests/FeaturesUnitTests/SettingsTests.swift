import Domain
import Foundation
import Testing

@testable import Features

/// The settings of an account: a change shows at once, and a refused one is taken back alone.
@MainActor
struct SettingsTests {
    private static let refusal = TimelineLoadError.problem(title: "Not allowed", status: 422)

    @Test func aRefusedChangeIsTakenBackWithItsReasonAndTheOthersStay() async {
        let model = SettingsValue<[String: Bool]>()
        await model.load { ["a": false, "b": false] }

        model.change({ $0["a"] = true }, send: { throw Self.refusal })
        model.change({ $0["b"] = true }, send: { ["a": false, "b": true] })
        #expect(model.value == ["a": true, "b": true])
        await model.settled()

        #expect(model.value == ["a": false, "b": true])
        #expect(model.failure == "Not allowed")
        #expect(model.loadFailure == nil)
    }

    /// The page of the web client, on the server that refused the post (#362).
    @Test func aRefusalIsAppealedOnThePageOfItsServer() {
        for origin in ["https://example.org", "http://localhost:8790"] {
            let account = SignedInAccount(
                origin: URL(string: origin)!, accountID: "me", username: "me", displayName: "Me")
            #expect(
                account.refusedPostPage(of: "01a2-b3").absoluteString
                    == origin + "/settings/account/status/refused-posts/01a2-b3")
        }
    }

    /// The server words the pushes of an account in the language that its clients last told.
    @Test func theServerHearsOfTheDeviceOnceForEachChange() async {
        let preferences = DisplayPreferences()
        let context = StubSocial.account.context
        let known = DeviceSettings(locale: "ja", timeZone: "Asia/Tokyo")
        var sent: [PreferenceChange] = []
        var refuses = true
        func tell(_ locale: String, _ zone: String, knows known: DeviceSettings) async {
            await preferences.tell(DeviceSettings(locale: locale, timeZone: zone), to: context, knows: known) {
                sent.append($0)
                if refuses { throw TimelineLoadError.unreachable }
            }
        }
        await tell("ja", "Asia/Tokyo", knows: known)
        await tell("de", "Europe/Berlin", knows: DeviceSettings())
        #expect(sent.isEmpty)

        await tell("de", "Asia/Tokyo", knows: known)
        refuses = false
        // The server may write the language in another way: it is not told again for that.
        for _ in 1...3 { await tell("de", "Asia/Tokyo", knows: known) }
        #expect(sent == Array(repeating: .device(DeviceSettings(locale: "de")), count: 2))

        await tell("ja", "Europe/Berlin", knows: known)
        #expect(sent.last == .device(DeviceSettings(timeZone: "Europe/Berlin")))
        await tell("de", "Europe/Berlin", knows: DeviceSettings(timeZone: "Asia/Tokyo"))
        #expect(sent.count == 3)
    }

    @Test func changesReachTheServerInOrder() async {
        let model = SettingsValue<Int>()
        await model.load { 0 }
        var sent: [Int] = []
        for value in 1...3 {
            model.change(
                { $0 = value },
                send: {
                    await Task.yield()
                    sent.append(value)
                    return value
                })
        }
        await model.settled()

        #expect(sent == [1, 2, 3])
        #expect(model.value == 3)
    }

    @Test func aReloadThatOverlapsAChangeDoesNotUndoIt() async {
        let model = SettingsValue<Int>()
        await model.load { 1 }

        await model.load {
            model.change({ $0 = 2 }, send: { 2 })
            await model.settled()
            return 1
        }

        #expect(model.value == 2)
    }

    @Test func aRefusedFormKeepsTheValueAndThrowsTheReason() async {
        let model = SettingsValue<[String]>()
        await model.load { ["one"] }

        await #expect(throws: Self.refusal) { try await model.save { throw Self.refusal } }

        #expect(model.value == ["one"])
        #expect(model.failure == nil)
    }

    @Test func aSectionThatTheServerRefusesOffersNoRetry() async {
        let model = SettingsValue<Int>()
        await model.load { throw TimelineLoadError.problem(title: "Forbidden", status: 403) }
        #expect(model.loadFailure == .unavailable)

        await model.load { throw TimelineLoadError.problem(title: "Down", status: 503) }
        #expect(model.loadFailure == .failed("Down"))
    }

    @Test func anActionOnARowKeepsTheLoadedPages() async {
        let rows = PagedRows<Account>()
        await rows.load { _ in ItemsPage([StubSocial.person("1"), StubSocial.person("2")], cursor: "next") }
        await rows.load(more: true) { _ in ItemsPage([StubSocial.person("3")], cursor: "last") }

        rows.remove("2")
        #expect(rows.items.map(\.id) == ["1", "3"])
        #expect(rows.cursor == "last")

        rows.add(StubSocial.person("3"))
        #expect(rows.items.map(\.id) == ["3", "1"])
    }

    @Test(arguments: [
        ("swift", "swift"), (" #swift ", "swift"), ("#日本語", "日本語"), ("", nil), ("#", nil), ("two words", nil),
        ("Cats", nil),
    ])
    func aHashtagIsOneNewWord(_ text: String, _ name: String?) {
        #expect(FeaturedTagsScreen.name(text, addingTo: ["cats"]) == name)
    }

    @Test func theFeaturedHashtagsAreMovedAndSentInTheNewOrder() async {
        let tools = StubTools()
        let model = SettingsValue<[String]>()
        await model.load { ["tea", "cats", "sky"] }
        FeaturedTagsScreen.move([0], to: 3, in: model, using: tools)
        #expect(model.value == ["cats", "sky", "tea"])
        await model.settled()
        #expect(tools.sentTags == [["cats", "sky", "tea"]])

        // A row that is dropped where it was moves nothing.
        FeaturedTagsScreen.move([1], to: 2, in: model, using: tools)
        await model.settled()
        #expect(tools.sentTags.count == 1)

        tools.failure = Self.refusal
        FeaturedTagsScreen.move([2], to: 0, in: model, using: tools)
        await model.settled()
        #expect(tools.sentTags.last == ["tea", "cats", "sky"])
        #expect(model.value == ["cats", "sky", "tea"])
        #expect(model.failure == "Not allowed")
    }

    /// The server takes no more followed and featured hashtags than these.
    @Test func theListsOfHashtagsHaveTheLimitsOfTheServer() {
        #expect(FollowedTagsScreen.limit == 100)
        #expect(FeaturedTagsScreen.limit == 10)
    }

    @Test func nobodyElseIsLocalOnAServerOfOnePerson() {
        for current in PostVisibility.allCases {
            let alone = PreferenceScreen.visibilities(holding: current, singleUser: true)
            let several = PreferenceScreen.visibilities(holding: current, singleUser: false)
            #expect(!alone.contains(.local))
            #expect(several.contains(.local))
            #expect(alone == several.filter { $0 != .local })
            #expect(several.contains(.direct) == (current == .direct))
            #expect(Set(alone).isSuperset(of: [.public, .unlisted, .private]))
        }
    }

    @Test func theDecisionsAreReadOnThePageOfTheServer() {
        #expect(StubSocial.account.statusPage().absoluteString == "https://example.org/settings/account/status")
        #expect(
            StubSocial.account.statusPage(of: "decision").absoluteString
                == "https://example.org/settings/account/status/decision")
    }

    @Test(arguments: [
        ("example.com", "example.com"), (" @Example.com ", "example.com"), ("https://example.com/about", "example.com"),
        ("example", nil), ("a b.com", nil), ("me@example.com", nil), ("", nil),
    ])
    func aServerIsTypedAsItsHostOrItsAddress(_ text: String, _ host: String?) {
        #expect(MutedDomainsScreen.host(text) == host)
    }

    @Test func theEmojiDirectoryFindsAliasesAndPutsTheUncategorizedLast() {
        let emojis = [
            ComposerEmoji(shortcode: "plain", aliases: ["simple"], category: nil, image: nil),
            ComposerEmoji(shortcode: "cat", aliases: ["neko"], category: "Animals", image: nil),
            ComposerEmoji(shortcode: "tea", aliases: [], category: "Food", image: nil),
        ]
        #expect(EmojiDirectoryScreen.groups(emojis, matching: "").map(\.category) == ["Animals", "Food", ""])
        #expect(EmojiDirectoryScreen.groups(emojis, matching: ":neko:").flatMap(\.emojis).map(\.shortcode) == ["cat"])
        #expect(EmojiDirectoryScreen.groups(emojis, matching: "dog").isEmpty)
    }

    @Test func theLanguagesKeepOneTheSystemDoesNotList() async {
        let languages = await LanguageName.all(in: Locale(identifier: "en"), chosen: ["zh-TW"])
        #expect(languages.contains { $0.tag == "zh-TW" })
        #expect(languages.contains { $0.tag == "ja" && $0.matches("japan") })
        #expect(Set(languages.map(\.tag)).count == languages.count)
        #expect(!languages.contains { $0.tag == "und" })
    }

    @Test func aTimeZoneIsFoundByItsCityAndItsName() async throws {
        let zones = await ZoneChoice.all(in: Locale(identifier: "en"))
        let newYork = try #require(zones.first { $0.id == "America/New_York" })
        #expect(newYork.matches("new york"))
        #expect(!newYork.matches("tokyo"))
    }
}
