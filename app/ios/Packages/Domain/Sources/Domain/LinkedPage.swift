// The page of the reader's own server that a post links to. The server decides which link counts and what the reader may
// see, and gives it with the post; the card of the page stands for the link. The rule for the link that a text leaves
// out is pinned by shared/fixtures/own-pages.
import Foundation

public enum LinkedPage: Sendable, Hashable, Codable {
    case room(LinkedRoom)
    case event(LinkedEvent)
    case post(LinkedPost)
    case profile(LinkedProfile)
}

/// A voice room as it was when the post was read.
public struct LinkedRoom: Sendable, Hashable, Codable {
    public var id: String
    public var name: String
    /// The emoji before the name, empty when the room has none.
    public var icon: [ContentRun]
    public var isOpen: Bool
    /// Who hosts the room, while it is open.
    public var host: Account?
    /// A few of those who speak beside the host, while it is open.
    public var speakers: [Account]
    /// How many are in the room, while it is open.
    public var count: Int?

    public init(
        id: String, name: String, icon: [ContentRun] = [], isOpen: Bool, host: Account? = nil,
        speakers: [Account] = [], count: Int? = nil
    ) {
        self.id = id
        self.name = name
        self.icon = icon
        self.isOpen = isOpen
        self.host = host
        self.speakers = speakers
        self.count = count
    }
}

public struct LinkedEvent: Sendable, Hashable, Codable {
    public var id: String
    public var title: String
    public var dates: EventTime
    /// The name of the time zone of the event.
    public var zone: String
    public var state: EventState
    /// Who organizes the event, or nil when the reader may not see them.
    public var organizer: Account?

    public init(id: String, title: String, dates: EventTime, zone: String, state: EventState, organizer: Account?) {
        self.id = id
        self.title = title
        self.dates = dates
        self.zone = zone
        self.state = state
        self.organizer = organizer
    }

    /// Whether the event took place and is over. One whose date is still voted on has none to be past.
    public func hasEnded(at now: Date = .now) -> Bool { state == .scheduled && dates.end <= now }
}

/// The start of a post or an article: a preview and not a quote, so it opens neither a warning nor sensitive media.
public struct LinkedPost: Sendable, Hashable, Codable {
    public var id: String
    public var author: Account
    /// The title of an article, or nil for any other post.
    public var title: String?
    /// The content warning, which stands for the title and the text.
    public var contentWarning: String?
    public var excerpt: String
    /// Whether a picture is kept back because the media are sensitive.
    public var isSensitive: Bool
    public var image: URL?
    public var imageDescription: String?

    public init(
        id: String, author: Account, title: String? = nil, contentWarning: String? = nil, excerpt: String,
        isSensitive: Bool = false, image: URL? = nil, imageDescription: String? = nil
    ) {
        self.id = id
        self.author = author
        self.title = title
        self.contentWarning = contentWarning
        self.excerpt = excerpt
        self.isSensitive = isSensitive
        self.image = image
        self.imageDescription = imageDescription
    }
}

public struct LinkedProfile: Sendable, Hashable, Codable {
    public var account: Account
    /// The start of what the person says of themselves, as plain text.
    public var note: String

    public init(account: Account, note: String) {
        self.account = account
        self.note = String(note.prefix(200))
    }
}

extension LinkedPage {
    /// The picture of the page, which a sensitive post that links to it hides.
    public var image: URL? {
        if case .post(let post) = self { post.image } else { nil }
    }

    /// The path of the page, or nil for an account without a handle.
    private var path: String? {
        switch self {
        case .room(let room): "/voice/" + room.id
        case .event(let event): "/events/" + event.id
        case .post(let post): post.author.handle.map { "/" + $0 + "/status/" + post.id }
        case .profile(let profile): profile.account.handle.map { "/" + $0 }
        }
    }

    /// The page on the web, on the server at `origin`.
    public func address(on origin: URL) -> URL? {
        guard let path, var parts = URLComponents(url: origin, resolvingAgainstBaseURL: false) else { return nil }
        parts.path = path
        return parts.url
    }

    /// Whether `href` is an address of the page on the server at `origin`, with any query or fragment. A post is found by
    /// its ID alone, since the handle in its address may have changed.
    func isNamed(by href: String, on origin: URL) -> Bool {
        guard let parts = URLComponents(string: href.trimmingCharacters(in: .whitespacesAndNewlines)),
            let host = parts.webHost,
            host == URLComponents(url: origin, resolvingAgainstBaseURL: false)?.webHost,
            let path = parts.percentEncodedPath.removingPercentEncoding
        else { return false }
        let steps = path.split(separator: "/", omittingEmptySubsequences: false).dropFirst().map { $0.lowercased() }
        switch self {
        case .room(let room): return steps == ["voice", room.id.lowercased()]
        case .event(let event): return steps == ["events", event.id.lowercased()]
        case .post(let post):
            return steps.count == 3 && steps[0].hasPrefix("@") && steps[0].count > 1 && steps[1] == "status"
                && steps[2] == post.id.lowercased()
        case .profile(let profile):
            guard let handle = profile.account.handle?.lowercased(), steps.count == 1 else { return false }
            return steps[0] == handle || (!profile.account.isRemote && steps[0] == handle + "@" + host)
        }
    }
}

extension URLComponents {
    /// The host of an address of the web in small letters, with its port unless that is the one of the scheme.
    fileprivate var webHost: String? {
        guard let scheme = scheme?.lowercased(), let usual = ["http": 80, "https": 443][scheme],
            let host = host?.lowercased(), !host.isEmpty
        else { return nil }
        guard let port, port != usual else { return host }
        return host + ":" + String(port)
    }
}

extension Array where Element == ContentBlock {
    /// The text without the link to `page` that ends it, with the white space around that link and the paragraph that it
    /// leaves empty; the text as it is when it does not end so.
    public func leavingOut(_ page: LinkedPage, on origin: URL) -> [ContentBlock] {
        guard var last, last.kind == .paragraph, last.level == nil else { return self }
        last.runs.trimEnd()
        guard let link = last.runs.last?.link, link.kind == .url, page.isNamed(by: link.href, on: origin) else {
            return self
        }
        while last.runs.last?.link == link { last.runs.removeLast() }
        last.runs.trimEnd()
        return dropLast() + (last.runs.isEmpty ? [] : [last])
    }
}

extension Array where Element == ContentRun {
    /// Drops the white space at the end.
    fileprivate mutating func trimEnd() {
        while let text = last?.text {
            guard let end = text.lastIndex(where: { !$0.isWhitespace }) else {
                removeLast()
                continue
            }
            self[count - 1].content = .text(String(text[...end]))
            return
        }
    }
}
