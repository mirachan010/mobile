import API
import Domain
import Foundation
import Testing

/// The page of the server that a status links to is kept with the post, as the server gives it (#308).
struct LinkedPageTests {
    private func status() throws -> [String: Any] {
        let bytes = try SharedFixture.data("thread/status.json")
        return try #require(JSONSerialization.jsonObject(with: bytes) as? [String: Any])
    }

    /// The page as the store gives it back.
    private func page(_ key: String, _ value: [String: Any]) throws -> LinkedPage? {
        var status = try status()
        status[key] = value
        let data = try JSONSerialization.data(withJSONObject: status)
        let post = try #require(try PostPage(decodingStatusJSON: data).items.first?.post)
        return try JSONDecoder().decode(Post.self, from: JSONEncoder().encode(post)).page
    }

    private func author() throws -> [String: Any] { try #require(try status()["account"] as? [String: Any]) }

    @Test func aRoomThatIsOpenSaysWhoIsInIt() throws {
        let author = try author()
        let open = try page(
            "voice_room",
            [
                "id": "room", "state": "open", "name": "Tea", "icon": ["name": "🍵"], "host": author,
                "speakers": [author], "participants_count": 4,
            ])
        guard case .room(let room) = open else { return #expect(Bool(false), "\(String(describing: open))") }
        #expect(room.id == "room" && room.name == "Tea" && room.isOpen && room.count == 4)
        #expect(room.icon.plainText == "🍵")
        #expect(room.host?.handle == "@carol" && room.speakers.map(\.handle) == ["@carol"])
        let ended = try page("voice_room", ["id": "room", "state": "ended", "name": "Tea"])
        #expect(ended == .room(LinkedRoom(id: "room", name: "Tea", isOpen: false)))
    }

    @Test func anEventKeepsItsTimeAndNamesNoOrganizerWhoIsUnavailable() throws {
        var author = try author()
        var event: [String: Any] = [
            "id": "event", "title": "Meetup", "starts_at": "1970-01-01T00:00:01Z", "ends_at": "1970-01-01T00:00:02Z",
            "time_zone": "Asia/Tokyo", "state": "canceled", "organizer": author,
        ]
        let shown = try page("event", event)
        guard case .event(var known) = shown else { return #expect(Bool(false), "\(String(describing: shown))") }
        #expect(known.title == "Meetup" && known.zone == "Asia/Tokyo" && known.state == .canceled)
        #expect(known.dates.start.timeIntervalSince1970 == 1 && known.dates.end.timeIntervalSince1970 == 2)
        #expect(known.organizer?.handle == "@carol")
        author["unavailable"] = true
        event["organizer"] = author
        known.organizer = nil
        #expect(try page("event", event) == .event(known))
    }

    @Test func aPostKeepsWhatItsPreviewShows() throws {
        var linked: [String: Any] = [
            "id": "post", "account": try author(), "created_at": "2026-12-01T00:00:00Z", "title": "On tea",
            "excerpt": "It is warm.", "sensitive": false,
            "image": ["url": "https://my.example/tea.webp", "width": 3, "height": 2, "description": "A cup"],
        ]
        let shown = try page("linked_status", linked)
        guard case .post(let post) = shown else { return #expect(Bool(false), "\(String(describing: shown))") }
        #expect(post.title == "On tea" && post.excerpt == "It is warm." && !post.isSensitive)
        #expect(post.image?.absoluteString == "https://my.example/tea.webp" && post.imageDescription == "A cup")
        #expect(post.author.handle == "@carol" && post.contentWarning == nil)
        linked["content_warning"] = "Caffeine"
        linked["excerpt"] = ""
        linked["sensitive"] = true
        linked["image"] = nil
        let warned = LinkedPost(
            id: "post", author: post.author, title: "On tea", contentWarning: "Caffeine", excerpt: "", isSensitive: true
        )
        #expect(try page("linked_status", linked) == .post(warned))
    }

    @Test func aProfileKeepsTheStartOfItsTextWithoutMarkup() throws {
        var account = try author()
        account["note"] = "<p>Tea <b>first</b>.</p><p>\(String(repeating: "a", count: 300))</p>"
        let shown = try page("linked_account", account)
        guard case .profile(let profile) = shown else { return #expect(Bool(false), "\(String(describing: shown))") }
        #expect(profile.note.hasPrefix("Tea first.\n") && profile.note.count == 200)
        #expect(profile.account.handle == "@carol")
    }
}
