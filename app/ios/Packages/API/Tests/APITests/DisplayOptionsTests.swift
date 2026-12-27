import API
import Domain
import Foundation
import HTTPTypes
import OpenAPIRuntime
import Synchronization
import Testing

struct DisplayOptionsTests {
    let origin = URL(string: "https://example.org")!

    private final class Recorder: ClientTransport {
        let bodies = Mutex<[Data]>([])
        let answer: Data

        init(answer: Data) { self.answer = answer }

        func send(_ request: HTTPRequest, body: HTTPBody?, baseURL: URL, operationID: String) async throws
            -> (HTTPResponse, HTTPBody?)
        {
            if let body {
                let data = try await Data(collecting: body, upTo: 100_000)
                bodies.withLock { $0.append(data) }
            }
            return (
                HTTPResponse(status: .ok, headerFields: [.contentType: "application/json"]), HTTPBody(answer)
            )
        }
    }

    @Test func whatFollowsTheDeviceIsKnownAndGoesOnFollowingIt() async throws {
        let transport = Recorder(
            answer: Data(
                """
                {"locale":"ja","locale_follows_browser":true,"time_zone":"Asia/Tokyo","time_zone_chosen":true,
                "time_zone_follows_browser":false,"default_visibility":"public","default_post_language":"und",
                "default_interaction_policy":{"reply":{"automatic":"everyone"},"announce":{"automatic":"everyone"},
                "quote":{"automatic":"everyone"}},"require_media_description":false,"timeline_auto_insert":true,
                "link_card_size":"large","timeline_languages":[]}
                """.utf8))
        let client = APIClient(origin: origin, transport: transport)
        let preferences = try await client.preferences()
        #expect(preferences.device == DeviceSettings(locale: "ja"))
        #expect(preferences.locale == nil && preferences.timeZone == "Asia/Tokyo")
        _ = try await client.update(.device(DeviceSettings(locale: "zh-TW")))
        _ = try await client.update(.device(DeviceSettings(timeZone: "Europe/Paris")))
        let patches = try transport.bodies.withLock { $0 }.map {
            try JSONSerialization.jsonObject(with: $0) as? [String: AnyHashable]
        }
        #expect(
            patches == [
                ["locale": "zh-TW", "locale_follows_browser": true],
                ["time_zone": "Europe/Paris", "time_zone_follows_browser": true],
            ])
    }

    @Test func interactionRulesRoundTripAndFiltersKeepUndeterminedLanguages() async throws {
        let body = Data(
            """
            {"locale":"ja","locale_follows_browser":false,"time_zone":"Asia/Tokyo","time_zone_chosen":true,
            "time_zone_follows_browser":false,"default_visibility":"private","default_post_language":"und",
            "default_interaction_policy":{"reply":{"automatic":"mentioned","manual":"followers"},
            "announce":{"automatic":"nobody"},"quote":{"automatic":"everyone"}},
            "require_media_description":true,"timeline_auto_insert":false,"link_card_size":"small",
            "timeline_languages":["ja"]}
            """.utf8)
        let transport = StubTransport(status: .ok, contentType: "application/json", body: body)
        let client = APIClient(origin: origin, transport: transport)
        let preferences = try await client.preferences()
        let display = preferences.display
        #expect(display.language == "ja")
        #expect(display.zone == "Asia/Tokyo")
        #expect(display.smallCards && !display.autoInsert)
        #expect(display.accepts("und"))
        #expect(display.accepts(""))
        #expect(display.accepts("JA"))
        #expect(!display.accepts("en"))
        #expect(preferences.rules[.reply] == PostRule(automatic: .mentioned, manual: .followers))
        #expect(preferences.rules[.announce] == PostRule(automatic: .nobody))
        let updated = try await client.update(.rule(.reply, PostRule(automatic: .mentioned, manual: .followers)))
        #expect(updated == preferences)
        #expect(transport.sent.last?.operationID == "updatePreferences")
    }

    @Test func emojiQuotaAndNamesAreEnforcedBeforeUpload() async throws {
        #expect(EmojiSubmission(shortcode: "a") == nil)
        #expect(EmojiSubmission(shortcode: "a-3") == nil)
        #expect(EmojiSubmission(shortcode: "A_3") != nil)
        #expect(EmojiSubmission(shortcode: "", replacing: "one") != nil)
        let body = Data(
            """
            {"items":[],"used":2,"pending":1,"limit":2,"resets_at":"2027-01-01T00:00:00Z"}
            """.utf8)
        let transport = StubTransport(status: .ok, contentType: "application/json", body: body)
        let client = APIClient(origin: origin, transport: transport)
        let answer = try await client.ownEmojis(cursor: nil)
        #expect(answer.page.items.isEmpty)
        #expect(answer.quota.used == 2 && answer.quota.pending == 1)
        #expect(!answer.quota.allowsRequest)
    }
}
