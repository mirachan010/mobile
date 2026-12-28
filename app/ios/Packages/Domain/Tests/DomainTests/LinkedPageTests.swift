import Domain
import Foundation
import Testing

/// The page that a post links to, and the link that its card stands for (shared/fixtures/own-pages/cases.json).
struct LinkedPageTests {
    struct Page: Decodable, Sendable {
        let kind: String
        let id: String?
        let handle: String?
    }

    struct Case: Decodable, CustomTestStringConvertible, Sendable {
        let name: String
        let page: Page
        let html: String
        let text: String

        var testDescription: String { name }
    }

    struct Fixture: Decodable {
        let origin: URL
        let cases: [Case]
    }

    static let fixture = try? SharedFixture.decode(Fixture.self, from: "own-pages/cases.json")

    private static func person(_ handle: String) -> Account {
        Account(id: "1", displayName: [], handle: handle, avatar: nil)
    }

    private static let hour = EventTime(start: Date(timeIntervalSince1970: 0))

    private static func event(_ id: String, state: EventState = .scheduled) -> LinkedEvent {
        LinkedEvent(id: id, title: "Meetup", dates: hour, zone: "Asia/Tokyo", state: state, organizer: nil)
    }

    private static func page(_ page: Page) throws -> LinkedPage {
        switch page.kind {
        case "room": .room(LinkedRoom(id: try #require(page.id), name: "Tea", isOpen: true))
        case "event": .event(event(try #require(page.id)))
        case "post": .post(LinkedPost(id: try #require(page.id), author: person("@alice"), excerpt: ""))
        default: .profile(LinkedProfile(account: person(try #require(page.handle)), note: ""))
        }
    }

    @Test func theFixtureHasCases() { #expect(Self.fixture?.cases.isEmpty == false) }

    @Test(arguments: fixture?.cases ?? [])
    func theCardStandsForTheLinkThatEndsTheText(_ testCase: Case) throws {
        let origin = try #require(Self.fixture?.origin)
        let page = try Self.page(testCase.page)
        let blocks = PostContentParser.blocks(html: testCase.html, emojis: [])
        #expect(blocks.leavingOut(page, on: origin).plainText == testCase.text)
        // The address of the page is one that names it.
        let address = try #require(page.address(on: origin))
        let link = PostContentParser.blocks(html: "<p><a href=\"\(address)\">page</a></p>", emojis: [])
        #expect(link.leavingOut(page, on: origin).isEmpty)
    }

    @Test func onlyAnEventThatTookPlaceHasEnded() {
        #expect(Self.event("1").hasEnded(at: Self.hour.end))
        #expect(!Self.event("1").hasEnded(at: Self.hour.start))
        #expect(!Self.event("1", state: .canceled).hasEnded(at: Self.hour.end))
        #expect(!Self.event("1", state: .unscheduled).hasEnded(at: Self.hour.end))
    }
}
