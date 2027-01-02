import Foundation

/// The body of an article is rendered by the server in the post content.
public struct PostArticle: Sendable, Hashable, Codable {
    public let title: String
    public let summary: String
    public init(title: String, summary: String) {
        self.title = title
        self.summary = summary
    }
}

public struct ArticleDraft: Sendable, Hashable, Codable {
    public var title: String
    public var summary: String
    public var tags: String
    public init(title: String = "", summary: String = "", tags: String = "") {
        self.title = title
        self.summary = summary
        self.tags = tags
    }

    public var isValid: Bool {
        let name = title.trimmingCharacters(in: .whitespacesAndNewlines)
        return (1...200).contains(name.unicodeScalars.count) && summary.unicodeScalars.count <= 500
            && hashtags.count <= 10 && hashtags.allSatisfy { $0.unicodeScalars.count <= 257 }
    }

    public var hashtags: [String] {
        tags.split(whereSeparator: { $0.isWhitespace || $0 == "," }).map(String.init)
    }
}

public struct ArticlePreview: Sendable {
    public let content: [ContentBlock]
    public let summary: String
    public let bytes: Int
    public let maxBytes: Int
    public let images: Int
    public let maxImages: Int

    public init(content: [ContentBlock], summary: String, bytes: Int, maxBytes: Int, images: Int, maxImages: Int) {
        self.content = content
        self.summary = summary
        self.bytes = bytes
        self.maxBytes = maxBytes
        self.images = images
        self.maxImages = maxImages
    }
}

public struct AttachmentFocus: Codable, Hashable, Sendable {
    public var x: Double = 0
    public var y: Double = 0
    public init() {}
}

public struct SavedMedia: Sendable, Hashable, Codable, Identifiable {
    public let id: String
    public var description: String
    public var focus: AttachmentFocus?
    public var fromPost: Bool?
    /// The preview image, when it is known without asking the server.
    public var preview: URL?

    public init(id: String, description: String) {
        self.id = id
        self.description = description
    }

    /// An attachment of a published post.
    public init(attached media: MediaAttachment) {
        self.init(id: media.id, description: media.description ?? "")
        fromPost = true
        preview = media.preview
    }
}

/// An attachment of a draft, whether the server has it or only this device.
public enum DraftAttachment: Sendable, Hashable, Identifiable {
    case saved(SavedMedia)
    case staged(DraftMedia)

    public var id: String {
        switch self {
        case .saved(let media): media.id
        case .staged(let media): media.id
        }
    }
}

extension PostDraft {
    /// The attachments as the post shows them. Those that were never moved come last, the ones of the server first.
    public var orderedAttachments: [DraftAttachment] {
        let all = (savedMedia ?? []).map(DraftAttachment.saved) + media.map(DraftAttachment.staged)
        guard let attachmentOrder else { return all }
        let places = Dictionary(
            attachmentOrder.enumerated().map { ($0.element, $0.offset) }, uniquingKeysWith: { first, _ in first })
        return all.enumerated()
            .sorted { (places[$0.element.id] ?? .max, $0.offset) < (places[$1.element.id] ?? .max, $1.offset) }
            .map(\.element)
    }

    /// Moves the attachment `id` by `offset` places, where the post has such a place.
    public mutating func moveAttachment(_ id: String, by offset: Int) {
        var order = orderedAttachments.map(\.id)
        guard let index = order.firstIndex(of: id), order.indices.contains(index + offset) else { return }
        order.swapAt(index, index + offset)
        attachmentOrder = order
    }
}

/// What a person can change in a post, a draft or an article that the server has, to tell the copies of it apart.
public struct DraftContent: Sendable, Hashable, Codable {
    let text: String
    let spoilerText: String
    let language: String
    let sensitive: Bool
    let visibility: PostVisibility
    let article: ArticleDraft?
    let poll: DraftPollSettings?
    let media: [DraftMedia]
    let savedMedia: [SavedMedia]
    let policy: Data?
    /// What follows is nil in most drafts, and in all those that an earlier version of the app stored.
    let attachmentOrder: [String]?
    let removesQuote: Bool?

    init(_ draft: PostDraft) {
        text = draft.text
        spoilerText = draft.spoilerText
        language = draft.language
        sensitive = draft.sensitive
        visibility = draft.visibility
        article = draft.article
        poll = draft.poll
        media = draft.media
        savedMedia = (draft.savedMedia ?? []).map {
            var attachment = SavedMedia(id: $0.id, description: $0.description)
            attachment.focus = $0.focus
            return attachment
        }
        let order = draft.orderedAttachments.map(\.id)
        attachmentOrder = order == (draft.savedMedia ?? []).map(\.id) + draft.media.map(\.id) ? nil : order
        removesQuote = draft.removesQuote == true ? true : nil
        // The keys of the policy come in any order.
        policy = draft.policyJSON.map { json in
            (try? JSONSerialization.jsonObject(with: json)).flatMap {
                try? JSONSerialization.data(withJSONObject: $0, options: .sortedKeys)
            } ?? json
        }
    }
}

public enum DraftDelivery: Sendable, Hashable, Codable {
    case save
    case schedule(Date)
    case publish
}

extension PostDraft {
    /// Unique among the account's editable documents; never send this local key to the server.
    public var storageTarget: String {
        if let originalTarget { return originalTarget }
        if separateDraft == true { return "separate:" + id }
        if let editingPostID { return "post:" + editingPostID }
        if let eventID { return "board:\(eventID.utf8.count):\(eventID):" + (replyTo ?? "") }
        if let serverID { return "saved:" + serverID }
        if let editingArticleID { return "article:" + editingArticleID }
        if let quoteID { return "quote:" + quoteID }
        return isNewMessage ? "new-message" : replyTo ?? ""
    }

    public var content: DraftContent { DraftContent(self) }

    /// The post or the article whose new content this is.
    public var editedID: String? { editingPostID ?? editingArticleID }

    /// Whether this changes a post or an article that is published.
    public var isEdit: Bool { editedID != nil }

    /// Whether this is a copy of what was opened from the server, and not a draft begun here.
    public var isServerCopy: Bool {
        isEdit || serverID.map { storageTarget == "saved:" + $0 } == true
    }

    /// Whether it holds something the person wrote or added. The names a reply starts with do not count.
    public var hasContent: Bool {
        text.split(whereSeparator: \.isWhitespace).contains { !$0.hasPrefix("@") }
            || !spoilerText.isEmpty || attachmentCount > 0 || poll != nil || article != nil
    }

    /// Whether this copy was made from what the server has now, which is `fetched`.
    public func isBased(on fetched: PostDraft) -> Bool {
        guard serverID == fetched.serverID, editedID == fetched.editedID else { return false }
        if let serverETag, serverETag == fetched.serverETag { return true }
        return savedContent == fetched.content
    }

    /// Takes over what the server has, and stays the same document on this device.
    public mutating func adopt(_ fetched: PostDraft) {
        text = fetched.text
        spoilerText = fetched.spoilerText
        language = fetched.language
        sensitive = fetched.sensitive
        visibility = fetched.visibility
        replyVisibility = fetched.replyVisibility
        article = fetched.article
        poll = fetched.poll
        media = []
        savedMedia = fetched.savedMedia
        attachmentOrder = fetched.attachmentOrder
        policyJSON = fetched.policyJSON
        eventID = fetched.eventID
        quotesPost = fetched.quotesPost
        removesQuote = nil
        if quoteID != fetched.quoteID {
            quoteID = fetched.quoteID
            quoteVisibility = nil
            quoteIsRemote = nil
        }
        editingArticleID = fetched.editingArticleID
        editingPostID = fetched.editingPostID
        serverID = fetched.serverID
        rebase(on: fetched)
    }

    /// Keeps what was written here as a change of what the server has now.
    public mutating func rebase(on fetched: PostDraft) {
        serverETag = fetched.serverETag
        scheduledAt = fetched.scheduledAt
        savedContent = fetched.content
    }

    public var attachmentCount: Int { media.count + (savedMedia?.count ?? 0) }
    public var canBeArticle: Bool {
        eventID == nil && replyTo == nil && quoteID == nil && poll == nil && visibility != .direct
            && spoilerText.isEmpty && attachmentCount <= 1 && media.allSatisfy { $0.mimeType.hasPrefix("image/") }
    }
}

/// Why the server did not publish a scheduled post.
public enum ScheduleFailure: Sendable, Hashable {
    case restricted, replyUnavailable, quoteUnavailable, mediaUnavailable, invalid, rejected, unknown
}

public struct SavedDraft: Sendable, Identifiable {
    public let id: String
    public let draft: PostDraft
    public let updated: Date
    public let failure: ScheduleFailure?

    public init(id: String, draft: PostDraft, updated: Date, failure: ScheduleFailure?) {
        self.id = id
        self.draft = draft
        self.updated = updated
        self.failure = failure
    }
}

public struct DraftVersion: Sendable {
    public let id: String
    public let tag: String?
    public init(id: String, tag: String?) {
        self.id = id
        self.tag = tag
    }
}

public protocol ArticleSaving: Sendable {
    func saveDraftVersion(_ draft: PostDraft, mediaIDs: [String], key: String) async throws -> DraftVersion
}

public protocol ServerEmojiSource: Sendable {
    func composerEmojis() async throws -> [ComposerEmoji]
}

public protocol DraftService: ArticleSaving, ServerEmojiSource {
    func articleImage(_ file: URL, mime: String) async throws -> String
    /// The preview image of an uploaded attachment, or nil when it has none.
    func mediaPreview(_ id: String) async throws -> URL?
    func postingDefaults() async throws -> PostingDefaults
    func sharedDraft(_ link: SharedLink, as account: SignedInAccount, defaults: PostingDefaults) async throws
        -> PostDraft
    func drafts(scheduled: Bool?, cursor: String?) async throws -> ItemsPage<SavedDraft>
    func serverDraft(_ id: String) async throws -> SavedDraft
    func deleteDraft(_ id: String) async throws
    func unscheduleDraft(_ id: String) async throws
    func articleSource(_ post: Post) async throws -> PostDraft
    /// The post `id`, which is no article, as its author edits it.
    func postSource(_ id: String) async throws -> PostDraft
    func preview(_ draft: PostDraft) async throws -> ArticlePreview
}
