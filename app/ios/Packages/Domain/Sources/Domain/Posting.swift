import Foundation

public enum PostVisibility: String, Sendable, Hashable, Codable, CaseIterable {
    case `public`, local, unlisted, `private`, direct
}

/// An attachment copied into the account's durable storage. Its ID names the local copy, never a server upload.
public struct DraftMedia: Sendable, Hashable, Codable, Identifiable {
    public let id: String
    public let name: String
    public let mimeType: String
    public var description: String
    public var focus: AttachmentFocus?

    public init(id: String, name: String, mimeType: String, description: String = "") {
        self.id = id
        self.name = name
        self.mimeType = mimeType
        self.description = description
    }

    /// Whether it is a picture, of which a point can be set that no crop leaves out.
    public var takesFocus: Bool { mimeType.hasPrefix("image/") }
}

/// What the composer saves on every change, independently of its scene (ADR-0008 §6).
public struct PostDraft: Sendable, Hashable, Codable, Identifiable {
    public let id: String
    public private(set) var replyTo: String?
    public var originalTarget: String?
    public var separateDraft: Bool?
    public var needsApproval: Bool?
    public var missingTarget: Bool?
    /// Whether the person took away the post that it quoted or replied to.
    public private(set) var removedTarget: Bool?
    public var eventID: String?
    public var poll: DraftPollSettings?
    public var quoteID: String?
    public var quoteIsRemote: Bool?
    public var quoteVisibility: PostVisibility?
    public var article: ArticleDraft?
    public var editingArticleID: String?
    /// The post, which is no article, whose new content this is.
    public var editingPostID: String?
    /// Whether the edited post quotes another one.
    public var quotesPost: Bool?
    /// Whether the edit takes the quote away. The server never gives it back.
    public var removesQuote: Bool?
    public var savedMedia: [SavedMedia]?
    /// The IDs of the attachments in the order of the post, once it is another one than ``orderedAttachments`` starts
    /// with.
    public var attachmentOrder: [String]?
    public var serverID: String?
    public var serverETag: String?
    /// What the server held when this copy was read from it, or last saved to it.
    public var savedContent: DraftContent?
    public var scheduledAt: Date?
    public var policyJSON: Data?
    public var delivery: DraftDelivery?
    public var replyVisibility: PostVisibility?
    public var isNewMessage: Bool { replyTo == nil && replyVisibility == .direct }
    public var text = ""
    public var spoilerText = ""
    public var language = ""
    public var sensitive = false
    public var visibility: PostVisibility = .public
    public var media: [DraftMedia] = []

    public init(id: String = UUID().uuidString, replyTo: String? = nil) {
        self.id = id
        self.replyTo = replyTo
    }

    /// Lets go of the post that it quotes, or else of the one that it replies to.
    public mutating func removeTarget() {
        if quoteID != nil {
            quoteID = nil
            quoteIsRemote = nil
            quoteVisibility = nil
        } else if replyTo != nil {
            replyTo = nil
            replyVisibility = visibility == .direct && eventID == nil ? .direct : nil
        } else {
            return
        }
        needsApproval = nil
        removedTarget = true
        // It no longer stands for what is written to that post.
        if serverID == nil, originalTarget == nil { separateDraft = true }
    }

    /// Takes over what `fetched` belongs to.
    mutating func adoptTarget(of fetched: PostDraft) {
        replyTo = fetched.replyTo
        removedTarget = nil
        guard quoteID != fetched.quoteID else { return }
        quoteID = fetched.quoteID
        quoteVisibility = nil
        quoteIsRemote = nil
    }
}

/// Why a post was not sent. The screens say it in the reader's language; what the server said itself is the `reason`
/// of the post.
public enum PostFailure: String, Sendable, Hashable, Codable {
    /// The server refused the post, for the reason it gave.
    case refused
    /// The post or event it belongs to is gone, or not visible to the author.
    case targetGone
    /// The server could not process an attachment.
    case media
    /// An attachment is missing from the device.
    case missingFile
    /// The account had to sign in again until the time for sending ran out.
    case signIn
    /// The author stopped it. Whether it had reached the server is unknown.
    case canceled
    /// The server did not confirm the post in time.
    case unconfirmed
}

/// The server's automated review refused a post. The author can appeal the decision `decisionID`.
public struct PostRejection: Error, Sendable, Hashable {
    public let text: String
    public let decisionID: String?

    public init(text: String, decisionID: String?) {
        self.text = text
        self.decisionID = decisionID
    }
}

/// What is wrong with an attachment of a post that is being sent.
public enum AttachmentProblem: Error { case missing, failed }

/// What an error says of a post that was being sent. The app and the share extension keep it with the post.
public struct SendProblem: Sendable, Hashable, Codable {
    /// Why the post cannot go on, or nil when sending it again may succeed.
    public var failure: PostFailure?
    /// What the server said.
    public var reason: String?
    public var decisionID: String?

    public init(_ error: any Error, sending draft: PostDraft) {
        switch error {
        case TimelineLoadError.problem(let title, let status):
            reason = title
            if status < 500 && status != 408 { failure = .refused }
        case let rejection as PostRejection:
            reason = rejection.text
            decisionID = rejection.decisionID
            failure = .refused
        case TimelineLoadError.notFound:
            let belongs = draft.replyTo ?? draft.quoteID ?? draft.eventID ?? draft.editedID
            failure = belongs == nil ? .unconfirmed : .targetGone
        case let problem as AttachmentProblem:
            failure = problem == .missing ? .missingFile : .media
        case TimelineLoadError.invalidAnswer, is DecodingError:
            failure = .unconfirmed
        default: break
        }
    }
}

public struct QueuedPost: Sendable, Hashable, Identifiable {
    public var id: String { draft.id }
    public let draft: PostDraft
    public let isUnsent: Bool
    public let reason: String?
    public var editable = false
    public var failure: PostFailure?
    /// The refusal the author can appeal.
    public var decisionID: String?
    /// The part of its media that reached the server, from 0 to 1, or nil when none is being transferred.
    public var progress: Double?

    public init(draft: PostDraft, isUnsent: Bool, reason: String? = nil) {
        self.draft = draft
        self.isUnsent = isUnsent
        self.reason = reason
    }

    /// The decision that its author can appeal now, or nil when there is none.
    public var appealableDecision: String? {
        guard isUnsent, !editable, let decisionID, !decisionID.isEmpty else { return nil }
        return decisionID
    }
}

extension PostDraft {
    /// What its author wrote, as plain text: the content warning and the text, or the title, the summary and the text of
    /// an article. Empty when it holds only media.
    public var plainText: String {
        let parts = article.map { [$0.title, $0.summary, text] } ?? [spoilerText, text]
        return parts.filter { !$0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }.joined(separator: "\n\n")
    }
}

public protocol PostOutbox: Sendable {
    func draft(target: String, in context: ReaderContext) throws -> PostDraft?
    func draft(replyTo: String?, in context: ReaderContext) throws -> PostDraft?
    func save(_ draft: PostDraft, in context: ReaderContext) throws
    func send(_ draft: PostDraft, in context: ReaderContext) throws
    func uploadCover(_ media: DraftMedia, draftID: String, in context: ReaderContext) async throws -> String
    func recover(_ id: String, in context: ReaderContext) throws -> PostDraft
    func retry(_ id: String, in context: ReaderContext) throws
    /// Stops sending a post and keeps it as an unsent one.
    func cancel(_ id: String, in context: ReaderContext) throws
    func discard(_ id: String, in context: ReaderContext) throws
    func hasWork(in context: ReaderContext) throws -> Bool
    @concurrent func stage(_ url: URL, mimeType: String, in context: ReaderContext) async throws -> DraftMedia
    /// A copy of the file of an attachment, which the caller deletes.
    @concurrent func copy(of media: DraftMedia) async throws -> URL
    func observe(in context: ReaderContext) -> AsyncThrowingStream<[QueuedPost], any Error>
}

extension PostOutbox {
    public func draft(target: String, in context: ReaderContext) throws -> PostDraft? {
        try draft(replyTo: target.isEmpty ? nil : target, in: context)
    }
}
