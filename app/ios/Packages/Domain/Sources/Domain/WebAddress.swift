// An address of the web that a person typed or pasted, to find what it is on the reader's server.
import Foundation

/// The whole of a text as an `http` or `https` address, without a name or a password in it.
public struct WebAddress: Sendable, Equatable {
    public let url: URL
    private let host: String

    public init?(_ text: String) {
        let text = text.trimmingCharacters(in: .whitespacesAndNewlines)
        // The server takes no longer one.
        guard !text.contains(where: \.isWhitespace), let url = URL(string: text), url.absoluteString.count <= 2048,
            url.user() == nil, url.password() == nil,
            let host = URLComponents(url: url, resolvingAgainstBaseURL: true)?.webHost
        else { return nil }
        self.url = url
        self.host = host
    }

    private var steps: [String] { url.path(percentEncoded: false).split(separator: "/").map(String.init) }

    /// Whether only an account can be there: at the top of a server, or under a handle alone.
    public var namesAccount: Bool { steps.isEmpty || (steps.count == 1 && steps[0].hasPrefix("@")) }

    /// The ID of the post whose page on the server at `origin` this is. That server finds its own posts by their ID
    /// alone, and not by the address of their page.
    public func postID(on origin: URL) -> String? {
        guard host == URLComponents(url: origin, resolvingAgainstBaseURL: false)?.webHost, steps.count == 3,
            steps[0].hasPrefix("@"), steps[0].count > 1, steps[1] == "status", steps[2] != ".", steps[2] != ".."
        else { return nil }
        return steps[2]
    }

    /// The address as a server looks a post up by, which is always of `https`.
    public var lookupURI: String {
        guard url.scheme?.lowercased() == "http", url.port == nil,
            var parts = URLComponents(url: url, resolvingAgainstBaseURL: true)
        else { return url.absoluteString }
        parts.scheme = "https"
        return parts.string ?? url.absoluteString
    }
}
