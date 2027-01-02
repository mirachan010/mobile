import Domain
import Foundation
import Observation

/// One editable draft, bound to the account that opened it even when another window switches accounts.
@Observable
final class PostComposer: Identifiable {
    nonisolated let id: String
    private(set) var account: SignedInAccount
    let outbox: any PostOutbox
    private let finish: () -> Void

    var draft: PostDraft {
        didSet { save() }
    }
    private(set) var isAutosaving = false
    /// Whether the server has a newer version than the one that was changed here.
    var serverConflict: Bool { newer != nil }
    /// That version, or the draft itself where only the refusal of the server tells of it.
    private var newer: PostDraft?
    /// The draft as the server has it, or nil when this device does not know that it does.
    private(set) var lastSaved: PostDraft?
    /// Whether the draft was compared with what the server has since it was opened.
    private var isCompared = false
    @ObservationIgnored private var autosaving: Task<Void, Never>?
    /// Whether the last step of the editor waits for the server.
    private(set) var isFinishing = false
    /// The time chosen for a draft that is scheduled already.
    var chosenTime: Date?
    /// Whether the server does not take the time of the schedule, so that the person has to choose another one.
    var needsTime = false
    private(set) var autosaveFailed = false
    @ObservationIgnored private var attempt: (draft: PostDraft, key: String)?
    private(set) var hasUnsavedChanges = false
    /// The files being added: how many are done, of how many.
    private(set) var importing: (done: Int, total: Int)?
    @ObservationIgnored private var importTask: Task<Void, Never>?
    var isAddingMedia: Bool { importing != nil }
    private(set) var isFinished = false
    var errorMessage: String?

    init(account: SignedInAccount, outbox: any PostOutbox, draft: PostDraft, finish: @escaping () -> Void) {
        id = draft.id
        self.account = account
        self.outbox = outbox
        let restored = Self.permitted(draft, for: account)
        self.draft = restored
        if draft.savedContent == draft.content { lastSaved = restored }
        self.finish = finish
    }

    /// The draft with an audience that the account may post to.
    private static func permitted(_ draft: PostDraft, for account: SignedInAccount) -> PostDraft {
        var restored = draft
        if !restored.isEdit, restored.eventID == nil, restored.quoteID == nil,
            let allowed = account.permittedVisibilities,
            !allowed.contains(restored.visibility)
        {
            restored.visibility =
                allowed.first {
                    PostingDefaults(visibility: restored.visibility).visibility(
                        for: $0, constrainedBy: restored.visibility) == $0
                        && restored.allowedVisibilities(singleUser: account.postingDefaults?.singleUser == true)
                            .contains($0)
                } ?? restored.visibility
        }
        return restored
    }

    // MARK: What the server has

    /// Whether the server has a version of this draft.
    private var isKnownToServer: Bool { draft.serverID != nil || draft.isEdit }

    /// Whether the server has the draft as it is.
    var isOnServer: Bool {
        isKnownToServer && draft.content == (lastSaved?.content ?? draft.savedContent)
    }

    /// Whether this device is not where the person would find the draft again.
    private var belongsOnServer: Bool { isKnownToServer || draft.originalTarget != nil }

    /// Whether closing the composer asks what to do with the draft.
    var asksBeforeClosing: Bool { draft.isServerCopy ? !isOnServer : draft.hasContent }

    /// Whether leaving without an answer would keep a change from the server that only this device has.
    var hidesChanges: Bool {
        !isFinished && belongsOnServer && !isOnServer && (isKnownToServer || draft.hasContent)
    }

    /// Compares the draft with `fetched`, which the server has now. A copy without changes follows it. Changes of an
    /// older version are a conflict, which only the person can solve.
    func reconcile(with fetched: PostDraft) {
        guard !isFinished, !isAutosaving, !serverConflict else { return }
        isCompared = true
        var next = draft
        if isOnServer || draft.content == fetched.content {
            next.adopt(fetched)
            next = Self.permitted(next, for: account)
            lastSaved = next
        } else if draft.isBased(on: fetched) {
            next.rebase(on: fetched)
            lastSaved = nil
        } else {
            newer = fetched
        }
        if next != draft { draft = next }
    }

    /// Makes the changes of an edited post, which has no draft on the server, those of its newer version.
    func keepEdits() {
        guard draft.editingPostID != nil, let newer else { return }
        self.newer = nil
        lastSaved = nil
        draft.rebase(on: newer)
    }

    /// Finds out what the server has of a draft that was restored from this device.
    func compareWithServer(using client: any DraftService) async throws {
        guard !isCompared, !isFinished, !isAutosaving else { return }
        let before = draft
        let fetched: PostDraft
        if let id = draft.editingArticleID {
            guard let social = client as? any SocialService else { return }
            fetched = try await client.articleSource(try await social.preview(id).post)
        } else if let id = draft.editingPostID {
            fetched = try await client.postSource(id)
        } else if let id = draft.serverID {
            fetched = try await client.serverDraft(id).draft
        } else {
            return
        }
        // An answer from before a save here says nothing about the version that the save made.
        guard draft.serverETag == before.serverETag, draft.serverID == before.serverID,
            draft.editedID == before.editedID
        else { return }
        reconcile(with: fetched)
    }

    /// Only the source ID and audience are persisted. The preview belongs to this presentation.
    private(set) var source: TimelineItem?
    private(set) var targetUnavailable = false
    private(set) var previewFailed = false
    var targetID: String? { draft.quoteID ?? draft.replyTo }

    private var validTarget: Bool {
        !targetUnavailable && draft.hasValidQuoteVisibility
            && (draft.quoteID == nil || (draft.quoteIsRemote != nil && draft.quoteVisibility != nil))
    }

    func updateAccount(_ current: SignedInAccount) {
        guard account.id == current.id else { return }
        account = current
    }

    func prepare(_ item: TimelineItem?, as current: SignedInAccount) {
        guard current.id == account.id else { return }
        updateAccount(current)
        source = nil
        previewFailed = false
        targetUnavailable = false
        guard let item else { return }
        guard item.post.id == targetID, item.author.id == item.post.accountID, item.post.eventID == draft.eventID,
            draft.quoteID != nil ? item.post.canQuote(by: account.accountID) : item.post.actions?.allowsReply != false
        else {
            targetUnavailable = true
            return
        }
        source = item
        var updated = draft
        if draft.quoteID != nil {
            updated.quoteVisibility = item.post.visibility
            updated.quoteIsRemote = item.author.isRemote
            updated.needsApproval = item.post.actions?.requiresQuoteApproval
        } else {
            updated.replyVisibility = item.post.visibility
            updated.needsApproval = item.post.actions?.requiresReplyApproval
        }
        if updated != draft { draft = updated }
    }

    func restoreSource(using client: any SocialService) async {
        guard let id = targetID, source == nil else { return }
        previewFailed = false
        do {
            let item = try await client.preview(id)
            guard !Task.isCancelled, !isFinished, targetID == id, source == nil else { return }
            prepare(item, as: account)
        } catch {
            guard !Task.isCancelled, !isFinished, targetID == id, source == nil else { return }
            if error as? TimelineLoadError == .notFound { targetUnavailable = true }
            previewFailed = true
        }
    }

    /// Whether the post that the draft quotes or replies to is gone, so that it can only be sent without it.
    var canRemoveTarget: Bool { targetUnavailable && targetID != nil && !isFinished }

    /// Lets go of that post. A draft that quotes and replies still replies, to a post that is then read again.
    func removeTarget() {
        guard canRemoveTarget else { return }
        var updated = draft
        updated.removeTarget()
        source = nil
        targetUnavailable = false
        previewFailed = false
        draft = Self.permitted(updated, for: account)
    }

    static func newQuote(_ item: TimelineItem, as account: SignedInAccount) -> PostDraft? {
        guard item.post.accountID == item.author.id, item.post.canQuote(by: account.accountID) else { return nil }
        var draft = PostDraft()
        draft.quoteID = item.post.id
        draft.quoteVisibility = item.post.visibility
        draft.quoteIsRemote = item.author.isRemote
        draft.needsApproval = item.post.actions?.requiresQuoteApproval
        draft.apply(account.postingDefaults ?? PostingDefaults(visibility: .private))
        return draft
    }

    static func redraft(_ post: Post, source: PostSource, as account: SignedInAccount) -> PostDraft {
        var copy = PostDraft(replyTo: post.inReplyToID)
        copy.separateDraft = true
        copy.text = source.text
        copy.spoilerText = source.warning
        copy.language = LanguageNames.forNewPosts(source.language, account.postingDefaults?.language)
        copy.sensitive = post.isSensitive
        copy.visibility = post.visibility
        if post.inReplyToID != nil || post.visibility == .direct { copy.replyVisibility = post.visibility }
        copy.quoteID = post.actions?.quotedPostID
        copy.rules = post.actions?.rules ?? [:]
        copy.eventID = post.eventID
        copy.savedMedia = post.media.map(SavedMedia.init(attached:))
        if let poll = post.poll {
            var settings = DraftPollSettings()
            settings.options = poll.options.map(\.title)
            settings.multiple = poll.multiple
            settings.hideTotals = poll.options.allSatisfy { $0.votes == nil }
            if let end = poll.expiresAt {
                // The server may have written the two times a moment apart.
                settings.minutes = Int((end.timeIntervalSince(post.createdAt) / 60).rounded())
            }
            copy.poll = settings
        }
        return copy
    }

    static func newMessage(as account: SignedInAccount) -> PostDraft {
        var draft = PostDraft()
        draft.language = LanguageNames.forNewPosts(account.postingDefaults?.language)
        draft.replyVisibility = .direct
        draft.visibility = .direct
        return draft
    }

    /// `conversation` is who takes part in the one that the reply starts from.
    static func newDraft(
        replyingTo item: TimelineItem?, in conversation: [Account] = [], as account: SignedInAccount
    ) -> PostDraft {
        var draft = PostDraft(replyTo: item?.post.id)
        draft.language = LanguageNames.forNewPosts(account.postingDefaults?.language)
        if let item { draft.text = item.replyMentions(for: account.accountID, in: conversation) }
        if let event = item?.post.eventID {
            draft.eventID = event
            return draft
        }
        if let item {
            draft.needsApproval = item.post.actions?.requiresReplyApproval
            draft.replyVisibility = item.post.visibility
            draft.visibility = item.post.visibility
        }
        if let defaults = account.postingDefaults {
            draft.apply(defaults)
        } else if item == nil {
            draft.visibility = .private
        }
        return draft
    }

    /// The tag of the language that the post is sent with, or empty for an edited post or article that has none.
    var language: String {
        get { draft.shownLanguage(account.postingDefaults) ?? "" }
        set { draft.language = newValue }
    }

    /// A reply cannot make the conversation more public.
    var visibilities: [PostVisibility] {
        if draft.isEdit { return [draft.visibility] }
        if draft.eventID != nil { return [draft.visibility] }
        return draft.allowedVisibilities(singleUser: account.postingDefaults?.singleUser == true)
            .filter { account.permittedVisibilities?.contains($0) != false }
    }

    var needsDescriptions: Bool { account.postingDefaults?.requireDescription == true && draft.needsDescriptions }
    var remaining: Int? {
        guard draft.article == nil, let limit = account.postingDefaults?.limit else { return nil }
        // The server counts code points: a family emoji is several of them.
        return limit - draft.text.unicodeScalars.count - draft.spoilerText.unicodeScalars.count
    }

    func addRecipient(_ recipient: Account) {
        guard draft.visibility == .direct, let handle = recipient.handle, recipient.id != account.accountID,
            !draft.text.split(whereSeparator: \.isWhitespace).contains(where: { $0.lowercased() == handle.lowercased() }
            )
        else { return }
        draft.text = handle + " " + draft.text
    }

    var canSaveOnServer: Bool {
        fitsServerDraft && !isAutosaving && !serverConflict && !draft.isEdit
    }

    /// Whether the server would take the draft as a draft, apart from the version that it replaces.
    private var fitsServerDraft: Bool {
        validTarget && !isFinished && !isAddingMedia && !hasUnsavedChanges && draft.eventID == nil
            && (draft.article == nil || draft.canBeArticle) && visibilities.contains(draft.visibility)
    }

    var canSend: Bool {
        validTarget && !isFinished && !isAddingMedia && !isAutosaving && !serverConflict && !hasUnsavedChanges
            && visibilities.contains(draft.visibility)
            && !needsDescriptions && (remaining ?? 0) >= 0
            && (!draft.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                || (draft.article == nil && draft.attachmentCount > 0))
            // The server keeps an edited post for those it was for.
            && (draft.visibility != .direct || draft.editingPostID != nil
                || draft.text.split(whereSeparator: { $0.isWhitespace }).contains {
                    $0.hasPrefix("@") && $0.count > 1
                })
            && (draft.poll == nil || (draft.attachmentCount == 0 && draft.poll?.isValid == true))
            && (draft.article == nil || (draft.canBeArticle && draft.article?.isValid == true))
            && draft.language.count <= 35 && (draft.editingPostID == nil || !isOnServer)
    }

    var mayWriteArticle: Bool {
        account.postingDefaults?.restrictedArticles != true || account.articlePermission == true
    }

    /// The cover that an autosave uploaded last, and the ID that it has on the server.
    @ObservationIgnored private var savedCover: (staged: String, saved: String)?

    /// The focal point of the attachment that was added as `id`.
    func focus(of id: String) -> AttachmentFocus? {
        if let staged = draft.media.first(where: { $0.id == id }) { return staged.focus }
        let id = savedCover?.staged == id ? savedCover?.saved : id
        return draft.savedMedia?.first { $0.id == id }?.focus
    }

    func setFocus(_ focus: AttachmentFocus?, of id: String) {
        if let index = draft.media.firstIndex(where: { $0.id == id }) {
            draft.media[index].focus = focus
            return
        }
        let id = savedCover?.staged == id ? savedCover?.saved : id
        guard let index = draft.savedMedia?.firstIndex(where: { $0.id == id }) else { return }
        draft.savedMedia?[index].focus = focus
    }

    /// Whether a pause in the typing saves the draft. A draft opened from the server changes only when the person says
    /// so.
    var autosaves: Bool {
        draft.article != nil && draft.scheduledAt == nil && !draft.isServerCopy && !isOnServer
    }

    func autosave(using client: any ArticleSaving) async {
        guard autosaving == nil else { return }
        let writing = Task { await saveArticle(using: client) }
        autosaving = writing
        await writing.value
        autosaving = nil
    }

    private func saveArticle(using client: any ArticleSaving) async {
        guard autosaves, !isFinishing, canSaveOnServer,
            !draft.text.isEmpty || draft.article?.title.isEmpty == false
        else { return }
        isAutosaving = true
        autosaveFailed = false
        defer { isAutosaving = false }
        do {
            if let cover = draft.media.first {
                let uploaded = try await outbox.uploadCover(cover, draftID: id, in: account.context)
                guard let current = draft.media.first, cover.id == current.id, draft.article != nil else { return }
                var updated = draft
                updated.media.removeAll()
                var saved = SavedMedia(id: uploaded, description: current.description)
                saved.focus = current.focus
                updated.savedMedia = [saved]
                savedCover = (cover.id, uploaded)
                draft = updated
                guard !hasUnsavedChanges else { return }
            }
            let snapshot = draft
            let key = attempt?.draft == snapshot ? attempt?.key ?? UUID().uuidString : UUID().uuidString
            attempt = (snapshot, key)
            let version = try await client.saveDraftVersion(snapshot, mediaIDs: [], key: key)
            guard let tag = version.tag, !tag.isEmpty else { throw TimelineLoadError.invalidAnswer }
            var saved = snapshot
            saved.originalTarget = snapshot.storageTarget
            saved.serverID = version.id
            saved.serverETag = tag
            saved.savedContent = snapshot.content
            var edited = draft
            edited.originalTarget = snapshot.storageTarget
            edited.serverID = version.id
            edited.serverETag = tag
            edited.savedContent = snapshot.content
            isCompared = true
            lastSaved = saved
            attempt = nil
            draft = edited
        } catch TimelineLoadError.problem(_, 412) {
            newer = draft
        } catch {
            autosaveFailed = true
        }
    }

    func saveAsCopy() {
        guard serverConflict, draft.editingPostID == nil else { return }
        var copy = draft
        copy.originalTarget = draft.storageTarget
        copy.serverID = nil
        copy.serverETag = nil
        copy.savedContent = nil
        copy.editingArticleID = nil
        copy.scheduledAt = nil
        chosenTime = nil
        attempt = nil
        lastSaved = nil
        newer = nil
        draft = copy
    }

    func save() {
        guard !isFinished else { return }
        do {
            try outbox.save(draft, in: account.context)
            hasUnsavedChanges = false
        } catch {
            hasUnsavedChanges = true
        }
    }

    // MARK: Sending

    /// Does what the main button says: posts the draft, saves the changes of a post or an article, or schedules a scheduled draft
    /// again.
    func confirm(using client: (any DraftService)?) async {
        if let scheduled = draft.scheduledAt {
            let time = chosenTime ?? scheduled
            if canSchedule(time) { schedule(at: time) } else { needsTime = true }
            return
        }
        // The server takes the new content of a post or an article whatever it replaces.
        if draft.isEdit, !isCompared, let client {
            isFinishing = true
            defer { isFinishing = false }
            do {
                try await compareWithServer(using: client)
            } catch {
                errorMessage = socialError(error)
                return
            }
        }
        send()
    }

    /// Publishes the draft now, also when it is scheduled.
    func send() {
        guard canSend else { return }
        enqueue(draft.serverID == nil ? nil : .publish)
    }

    func saveOnServer() {
        guard canSaveOnServer else { return }
        enqueue(.save)
    }

    /// Where the limits of a schedule are, as far as they are known.
    var scheduling: PostingDefaults { account.postingDefaults ?? PostingDefaults(visibility: .private) }

    func canSchedule(_ date: Date) -> Bool { scheduling.canSchedule(date, at: .now) }

    func schedule(at date: Date) {
        guard canSaveOnServer, canSend else { return }
        guard canSchedule(date) else {
            needsTime = true
            return
        }
        enqueue(.schedule(date))
    }

    private func enqueue(_ delivery: DraftDelivery?) {
        do {
            var queued = draft
            queued.delivery = delivery
            if delivery != .save { queued.settleLanguage(account.postingDefaults) }
            try outbox.send(queued, in: account.context)
            isFinished = true
            finish()
        } catch {
            errorMessage = String(localized: "Could not queue this post. Your draft is still here.")
        }
    }

    /// How many more attachments the post takes.
    var attachmentRoom: Int {
        guard !isAddingMedia, !isFinished, draft.poll == nil else { return 0 }
        return max(0, (draft.article == nil ? 4 : 1) - draft.attachmentCount)
    }
    var canAttach: Bool { attachmentRoom > 0 }

    /// Adds the files that `loads` give, one after the other, until ``cancelImport()``.
    func importMedia(_ loads: [@MainActor () async throws -> ImportedMedia]) {
        guard importTask == nil else { return }
        importTask = Task {
            await addMedia(loads)
            if !Task.isCancelled { importTask = nil }
        }
    }

    /// Stops adding files at once, even where the system goes on with its own download. The ones already added stay.
    func cancelImport() {
        importTask?.cancel()
        importTask = nil
        importing = nil
    }

    func addMedia(_ loads: [@MainActor () async throws -> ImportedMedia]) async {
        let accepted = loads.prefix(attachmentRoom)
        guard !accepted.isEmpty else { return }
        importing = (0, accepted.count)
        for (index, load) in accepted.enumerated() {
            do {
                try await add(load)
            } catch {
                // Letting go of a file the person stopped waiting for is not a failure.
                if Task.isCancelled || isFinished { return }
                errorMessage = String(
                    localized: "Could not add this media. Check the file format and available storage.")
            }
            guard !Task.isCancelled else { return }
            importing = (index + 1, accepted.count)
        }
        importing = nil
    }

    private func add(_ load: @MainActor () async throws -> ImportedMedia) async throws {
        let file = try await load()
        defer { file.release() }
        try Task.checkCancellation()
        guard draft.article == nil || file.mimeType.hasPrefix("image/") else { throw CocoaError(.fileReadUnknown) }
        let picture = await DraftThumbnails.make(file.url, mimeType: file.mimeType)
        let attachment = try await outbox.stage(file.url, mimeType: file.mimeType, in: account.context)
        guard !isFinished, !Task.isCancelled else { return }
        if let picture { DraftThumbnails.shared.store(picture, for: attachment.id) }
        draft.media.append(attachment)
    }

    // MARK: Leaving

    /// Whether closing the composer would leave something the person wrote or added.
    var hasContent: Bool { draft.hasContent }

    /// How the draft can be kept when the composer closes.
    enum Keeping { case draft, copy, changes }

    var keeping: Keeping? {
        guard !hasUnsavedChanges else { return nil }
        if serverConflict { return fitsServerDraft && draft.editingPostID == nil ? .copy : nil }
        if draft.isEdit { return canSend ? .changes : nil }
        return !belongsOnServer || isOnServer || fitsServerDraft ? .draft : nil
    }

    /// Whether nothing that keeping needs from the server is missing, so that the composer may close before it is done.
    var keepsAtOnce: Bool {
        keeping != nil && !isAutosaving && !isFinishing && (!draft.isEdit || isCompared)
    }

    /// Keeps the draft where the person finds it again: on the server when it is from there, or else on this device.
    /// Returns whether the composer can close.
    func keep(using client: (any DraftService)?) async -> Bool {
        guard !isFinished, !isFinishing else { return false }
        isFinishing = true
        await autosaving?.value
        isFinishing = false
        switch keeping {
        case .changes: await confirm(using: client)
        case .copy:
            saveAsCopy()
            saveOnServer()
        case .draft where isOnServer: discardCopy()
        case .draft where belongsOnServer: saveOnServer()
        case .draft: return true
        case nil: break
        }
        return isFinished
    }

    /// Drops the draft and what was changed in it. The server keeps what it had when the draft was opened.
    func discard(using client: (any DraftService)?) async {
        guard !isFinished, !isFinishing else { return }
        isFinishing = true
        defer { isFinishing = false }
        await autosaving?.value
        if let id = draft.serverID, !draft.isServerCopy {
            do {
                guard let client else { throw TimelineLoadError.unreachable }
                try await client.deleteDraft(id)
            } catch TimelineLoadError.notFound {
                // It is gone already.
            } catch {
                errorMessage = String(localized: "Could not delete the draft. Try again.")
                return
            }
        }
        deleteDraft()
    }

    /// Ends the editor once its screen has gone. What nobody wrote in, or the server has, leaves nothing here.
    func leave() {
        guard !isFinished, !isFinishing, isKnownToServer ? isOnServer : !draft.hasContent else { return }
        discardCopy()
    }

    /// Removes the copy on this device, which holds nothing of its own.
    private func discardCopy() {
        cancelImport()
        try? outbox.discard(draft.id, in: account.context)
        isFinished = true
        finish()
    }

    /// Deletes the draft from this device.
    func deleteDraft() {
        cancelImport()
        do {
            try outbox.discard(draft.id, in: account.context)
            isFinished = true
            finish()
        } catch {
            errorMessage = String(localized: "Could not delete the draft. Try again.")
        }
    }
}
