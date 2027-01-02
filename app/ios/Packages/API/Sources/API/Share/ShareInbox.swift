import Domain
import Foundation

/// One confirmed share. Its key goes unchanged to createStatus and prefixes each upload's idempotency key.
public struct SharedPost: Codable, Sendable {
    public let key: String
    public let context: ReaderContext
    public let draft: PostDraft
    public let createdAt: Date

    public init(context: ReaderContext, draft: PostDraft, now: Date = .now) {
        key = UUID().uuidString
        self.context = context
        self.draft = draft
        createdAt = now
    }

    public var deadline: Date { createdAt.addingTimeInterval(24 * 3600) }
    public var sessionIdentifier: String { ShareInbox.prefix + key }
    public func uploadKey(_ index: Int) -> String { "\(key).\(index)" }
}

/// Shared across the app and the extension, one immutable file per submission and per upload result.
/// No token, SQLite connection or lock across an HTTP request crosses this boundary.
public struct ShareInbox: Sendable {
    static let prefix = "dev.mycroblog.app.share."
    let directory: URL
    let appGroup: String?

    public init(
        directory: URL = SharedContainer.directory().appending(path: "Shares"),
        appGroup: String? = CredentialStore.appGroup
    ) {
        self.directory = directory
        self.appGroup = appGroup
    }

    public static func key(for identifier: String) -> String? {
        guard identifier.hasPrefix(prefix) else { return nil }
        let key = String(identifier.dropFirst(prefix.count))
        return UUID(uuidString: key) == nil ? nil : key
    }

    func prepare() throws {
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
    }

    public func file(_ media: DraftMedia) -> URL {
        directory.appending(component: media.id)
    }

    private func record(_ key: String) -> URL { directory.appending(component: key + ".json") }
    private func result(_ uploadKey: String) -> URL { directory.appending(component: uploadKey + ".upload") }
    private func failure(_ key: String) -> URL { directory.appending(component: key + ".failed") }
    private func draft(_ key: String) -> URL { directory.appending(component: key + ".draft") }

    public func submit(_ post: SharedPost) throws {
        try prepare()
        guard post.context.isSignedIn,
            !post.draft.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || !post.draft.media.isEmpty
                || (post.draft.delivery == .save && post.draft.poll != nil),
            post.draft.media.allSatisfy({ UUID(uuidString: $0.id) != nil && exists(file($0)) })
        else { throw CocoaError(.fileReadCorruptFile) }
        try JSONEncoder().encode(post).write(
            to: record(post.key), options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
    }

    public func pending() -> [SharedPost] {
        let urls = (try? FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: nil)) ?? []
        return urls.compactMap { url in
            guard url.pathExtension == "json", let data = try? Data(contentsOf: url),
                let post = try? JSONDecoder().decode(SharedPost.self, from: data),
                UUID(uuidString: post.key) != nil, url.lastPathComponent == post.key + ".json",
                post.context.isSignedIn, post.draft.media.allSatisfy({ UUID(uuidString: $0.id) != nil })
            else { return nil }
            return post
        }
    }

    private func exists(_ url: URL) -> Bool {
        FileManager.default.fileExists(atPath: url.path(percentEncoded: false))
    }

    func completed(_ uploadKey: String, mediaID: String) throws {
        try Data(mediaID.utf8).write(
            to: result(uploadKey), options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
    }

    /// Marks the share as not sent, because of `problem` where it is known. What stopped it first stays: the other
    /// uploads of the same share fail after it for reasons of their own.
    public func fail(_ post: SharedPost, _ problem: SendProblem? = nil) {
        guard exists(record(post.key)), self.problem(of: post)?.failure == nil else { return }
        let data = problem.flatMap { try? JSONEncoder().encode($0) } ?? Data()
        try? data.write(
            to: failure(post.key), options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
    }

    /// Why a failed share was not sent. Its file is empty when that is not known.
    public func problem(of post: SharedPost) -> SendProblem? {
        (try? Data(contentsOf: failure(post.key))).flatMap { try? JSONDecoder().decode(SendProblem.self, from: $0) }
    }

    /// Keeps the ID of the draft that the server made of the share, before it is scheduled.
    func saved(_ post: SharedPost, as id: String) {
        guard exists(record(post.key)) else { return }
        try? Data(id.utf8).write(
            to: draft(post.key), options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
    }

    /// The draft that the server already made of the share, by its ID.
    public func savedDraft(of post: SharedPost) -> String? {
        guard let data = try? Data(contentsOf: draft(post.key)), !data.isEmpty else { return nil }
        return String(data: data, encoding: .utf8)
    }

    public func failed(_ post: SharedPost) -> Bool { exists(failure(post.key)) }

    /// Results can arrive in any order. An interrupted upload resumes with the same keys after the last
    /// contiguous result. A repeat of a later file returns the original result at the server.
    public func uploaded(_ post: SharedPost) -> [String] {
        var ids: [String] = []
        for index in post.draft.media.indices {
            guard let data = try? Data(contentsOf: result(post.uploadKey(index))),
                let id = String(data: data, encoding: .utf8), !id.isEmpty
            else { break }
            ids.append(id)
        }
        return ids
    }

    /// Deletes the files that no submitted share names and that nobody wrote to for a day: those of a sheet that the
    /// system ended before the person posted or canceled.
    public func removeAbandoned(now: Date = .now) {
        let manager = FileManager.default
        var kept = Set<String>()
        for post in pending() {
            kept.formUnion([post.key + ".json", post.key + ".failed", post.key + ".draft"])
            for (index, media) in post.draft.media.enumerated() {
                kept.formUnion([media.id, post.uploadKey(index) + ".upload"])
            }
        }
        let keys: Set<URLResourceKey> = [.contentModificationDateKey]
        let files = (try? manager.contentsOfDirectory(at: directory, includingPropertiesForKeys: Array(keys))) ?? []
        for file in files where !kept.contains(file.lastPathComponent) {
            guard let written = try? file.resourceValues(forKeys: keys).contentModificationDate,
                now.timeIntervalSince(written) > 24 * 3600
            else { continue }
            try? manager.removeItem(at: file)
        }
    }

    public func remove(_ post: SharedPost, keepingMedia: Bool = false) {
        let manager = FileManager.default
        try? manager.removeItem(at: record(post.key))
        try? manager.removeItem(at: failure(post.key))
        try? manager.removeItem(at: draft(post.key))
        for (index, media) in post.draft.media.enumerated() {
            try? manager.removeItem(at: result(post.uploadKey(index)))
            if !keepingMedia { try? manager.removeItem(at: file(media)) }
        }
    }
}
