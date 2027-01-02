import Domain
import PhotosUI
import SwiftUI
import UniformTypeIdentifiers

struct ComposerScreen: View {
    @Bindable var model: PostComposer
    var client: (any DraftService)?
    var emoji = EmojiCatalog()
    /// Called with the new place of the draft among those of the account, when it gets another one.
    var moved: (String) -> Void = { _ in }

    private enum Field: Hashable {
        case warning, title, summary, tags
        case description(String)
    }

    @FocusState private var field: Field?
    /// Whether the keyboard writes the body, which is not a field of SwiftUI.
    @State private var writing = false
    @Environment(\.dismiss) private var dismiss
    @Environment(\.timeZone) private var timeZone
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @State private var previewRequest = 0
    @State private var firstAppearance = true
    @State private var options = false
    @State private var showingWarning = false
    @State private var editingPoll = false
    @State private var opened = Date.now
    @State private var scheduling = false
    @State private var pickingEmoji = false
    @State private var inlineImage: PhotosPickerItem?
    @State private var uploadingImage = false
    @State private var selection: TextSelection?
    @State private var emojiSelection: TextSelection?
    @State private var choosingFile = false
    @State private var picked: [PhotosPickerItem] = []
    @State private var closing = false
    @State private var removingQuote = false
    @State private var placing: FocalPoint?
    @ScaledMetric private var visibilityHeight: CGFloat = 44
    @ScaledMetric(relativeTo: .title3) private var textHeight: CGFloat = 180

    /// The attachment whose focal point is being set.
    private struct FocalPoint: Identifiable {
        let source: DraftThumbnail.Source
        /// The attachment, which an autosave may give another ID meanwhile.
        let attachment: String
        var id: String { source.id }
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    author
                    context
                    if let article = Binding(lasting: $model.draft.article) {
                        TextField("Article Title", text: article.title, axis: .vertical)
                            .font(.title2.bold()).focused($field, equals: .title)
                    } else if showingWarning || !model.draft.spoilerText.isEmpty {
                        warning
                    }
                    editor
                    if model.draft.article != nil { articleTools }
                    if model.draft.poll != nil { pollSummary }
                    if model.draft.attachmentCount > 0 || model.isAddingMedia || model.draft.article != nil {
                        media
                    }
                    saveStatus
                }
                .padding(.horizontal, 18)
                .padding(.vertical, 12)
                .frame(maxWidth: 740, alignment: .leading)
                .frame(maxWidth: .infinity)
            }
            .scrollDismissesKeyboard(.interactively)
            .safeAreaInset(edge: .bottom, spacing: 0) { actionBar }
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Close", action: close)
                        .confirmationDialog(
                            closingTitle, isPresented: $closing, titleVisibility: .visible
                        ) { closingActions(keepRole: nil) }
                        .disabled(model.isFinishing)
                }
            }
            .sheet(isPresented: $pickingEmoji, onDismiss: { writing = true }) {
                if let client {
                    EmojiPicker(client: client, catalog: emoji) { value in
                        insertEmoji(value)
                    }
                }
            }
            .sheet(
                isPresented: $options,
                onDismiss: {
                    model.needsTime = false
                    if !model.isFinished { writing = true }
                }
            ) {
                settings
            }
            .sheet(isPresented: $editingPoll, onDismiss: { writing = true }) {
                NavigationStack {
                    AlignedForm { PollEditor(poll: $model.draft.poll) }
                        .navigationTitle("Poll")
                        .navigationBarTitleDisplayMode(.inline)
                        .toolbar {
                            ToolbarItem(placement: .confirmationAction) {
                                Button("Done") { editingPoll = false }
                            }
                        }
                        .onChange(of: model.draft.poll == nil) { if model.draft.poll == nil { editingPoll = false } }
                }
            }
            .task {
                guard firstAppearance else { return }
                firstAppearance = false
                showingWarning = !model.draft.spoilerText.isEmpty
                await Task.yield()
                guard field == nil, !writing, !Task.isCancelled else { return }
                selection = TextSelection(insertionPoint: model.draft.text.endIndex)
                writing = true
            }
            .onChange(of: model.needsTime) {
                guard model.needsTime else { return }
                scheduling = true
                options = true
            }
            .onChange(of: model.isFinished) {
                if model.isFinished {
                    options = false
                    dismiss()
                }
            }
            .alert("Could Not Complete Action", isPresented: showingError) {
                Button("OK", role: .cancel) {}
            } message: {
                Text(model.errorMessage ?? "")
            }
        }
        .sheet(item: $placing) { focal in
            FocalPointEditor(
                source: focal.source, outbox: model.outbox, client: client,
                point: Binding(
                    get: { model.focus(of: focal.attachment) },
                    set: { model.setFocus($0, of: focal.attachment) }))
        }
        .modifier(
            SwipeToClose(
                blocked: model.hasUnsavedChanges || model.isAddingMedia || uploadingImage || model.isFinishing,
                asks: model.hidesChanges, canKeep: model.keepsAtOnce, title: closingTitle,
                actions: closingActions(keepRole: .close))
        )
        .task {
            // Without an answer the changes can still be edited. Saving compares the versions again.
            if let client { try? await model.compareWithServer(using: client) }
        }
        .task(id: previewRequest) {
            if let client = client as? any SocialService { await model.restoreSource(using: client) }
        }
        .task(id: model.draft) {
            guard let client, model.autosaves else { return }
            do { try await Task.sleep(for: .milliseconds(1400)) } catch { return }
            // A new keystroke cancels the debounce, never a write whose returned ETag we need.
            await model.autosave(using: client)
        }
        .onChange(of: model.draft.storageTarget) { moved(model.draft.storageTarget) }
        .onChange(of: model.draft.media) { before, after in
            // An article autosave replaces the staged cover with the server attachment.
            if model.draft.article != nil, let previous = before.first, after.isEmpty,
                let saved = model.draft.savedMedia?.first
            {
                DraftThumbnails.shared.rename(previous.id, to: saved.id)
            }
        }
        .onChange(of: inlineImage) { _, selected in
            guard let selected else { return }
            inlineImage = nil
            uploadInlineImages([
                {
                    guard let image = try await selected.loadTransferable(type: PickedMedia.self) else {
                        throw CocoaError(.fileReadUnknown)
                    }
                    return image.url
                }
            ])
        }
    }

    private var sendTitle: LocalizedStringKey {
        if model.draft.isEdit { return "Save Changes" }
        return model.draft.scheduledAt == nil ? "Post" : "Schedule"
    }

    private var closingTitle: LocalizedStringKey {
        !model.draft.isEdit ? "Keep this draft?" : "Discard Your Changes?"
    }

    /// What can become of the draft when the composer closes. The one that keeps it has the role `keepRole`.
    @ViewBuilder private func closingActions(keepRole: ButtonRole?) -> some View {
        if let keeping = model.keeping {
            Button(keeping.title, role: keepRole) {
                Task { if await model.keep(using: client) { dismiss() } }
            }
        }
        Button(
            model.draft.isServerCopy ? LocalizedStringKey("Discard Changes") : "Delete Draft", role: .destructive
        ) {
            Task { await model.discard(using: client) }
        }
        Button("Keep Editing", role: .cancel) {}
    }

    /// The time in the picker: the one chosen here, that of the schedule, or the one that is proposed.
    private var publishAt: Date {
        model.chosenTime ?? model.draft.scheduledAt.flatMap { $0 > .now ? $0 : nil }
            ?? model.scheduling.proposedSchedule(at: opened)
    }

    private func hideKeyboard() {
        field = nil
        writing = false
    }

    private func close() {
        hideKeyboard()
        model.cancelImport()
        if model.asksBeforeClosing {
            closing = true
        } else {
            Task { await model.discard(using: client) }
        }
    }

    private var title: LocalizedStringKey {
        if model.draft.editingPostID != nil { return "Edit Post" }
        if model.draft.eventID != nil { return "Event Board" }
        if model.draft.quoteID != nil { return "Quote Post" }
        if model.draft.isNewMessage { return "New Message" }
        if model.draft.article != nil { return "Article" }
        return model.draft.replyTo == nil ? "New Post" : "Reply"
    }

    private var author: some View {
        HStack(spacing: 10) {
            HandleText(address: model.account.address)
                .lineLimit(1).truncationMode(.middle)
                .foregroundStyle(.secondary)
            Spacer(minLength: 0)
            if model.draft.eventID != nil {
                Label(PostAudience.board.title, systemImage: PostAudience.board.symbol)
            } else if model.visibilities.isEmpty || model.visibilities == [model.draft.visibility] {
                Label(model.draft.visibility.title, systemImage: model.draft.visibility.symbol)
            } else {
                Menu {
                    ForEach(model.visibilities, id: \.self) { visibility in
                        Button {
                            model.draft.visibility = visibility
                        } label: {
                            Label(
                                visibility.title,
                                systemImage: visibility == model.draft.visibility ? "checkmark" : visibility.symbol)
                        }
                    }
                } label: {
                    HStack(spacing: 5) {
                        Label(model.draft.visibility.title, systemImage: model.draft.visibility.symbol)
                        Image(systemName: "chevron.down").font(.caption2.bold())
                    }
                    .padding(.horizontal, 12).padding(.vertical, 7)
                    .background(Color.accentColor.opacity(0.1), in: Capsule())
                    .frame(minHeight: visibilityHeight)
                }
                .accessibilityLabel("Visibility")
                .accessibilityValue(Text(model.draft.visibility.title))
                .accessibilityIdentifier("post-visibility")
                .layoutPriority(1)
            }
        }
        .font(.subheadline.weight(.medium))
    }

    @ViewBuilder private var context: some View {
        if model.draft.missingTarget == true {
            Text("The original post is unavailable. This will be a separate post.").foregroundStyle(.orange)
        }
        if model.draft.quotesPost == true { quote }
        if model.targetID != nil {
            VStack(alignment: .leading, spacing: 6) {
                if model.draft.quoteID != nil {
                    Label("Quoting", systemImage: "quote.bubble")
                } else {
                    Label("Replying to", systemImage: "arrowshape.turn.up.left")
                }
                if let source = model.source {
                    PostContextCard(item: source)
                        .accessibilityIdentifier("composer-source")
                } else if model.previewFailed || model.targetUnavailable {
                    Text("The original post is unavailable.").foregroundStyle(.secondary)
                    HStack {
                        Button("Try Again") { previewRequest += 1 }
                        if model.canRemoveTarget {
                            Button(model.draft.quoteID != nil ? "Remove Quote" : "Make It a Separate Post") {
                                model.removeTarget()
                                previewRequest += 1
                            }
                        }
                    }
                    .buttonStyle(.bordered)
                } else {
                    ProgressView("Loading original post…")
                }
                if model.visibilities.isEmpty {
                    Text("No permitted audience is available for this post.").foregroundStyle(.orange)
                } else if !model.visibilities.contains(model.draft.visibility) {
                    if model.draft.quoteIsRemote == true {
                        Text(
                            "Quotes of posts from another server must be Public or Unlisted. Choose an audience in Visibility to continue."
                        ).foregroundStyle(.orange)
                    } else {
                        Text("Choose an available audience in Visibility to continue.").foregroundStyle(.orange)
                    }
                } else if model.draft.eventID == nil {
                    Text(model.draft.visibility.audience).foregroundStyle(.secondary)
                }
            }
            .font(.footnote)
        }
        if model.draft.needsApproval == true {
            Label("The author must approve this interaction.", systemImage: "clock")
        }
        if model.draft.visibility == .direct && model.draft.eventID == nil && !model.draft.isEdit {
            if let service = client as? any SocialService {
                NavigationLink("Add Recipient") { RecipientPicker(client: service, model: model) }
            }
            Text("Include each recipient’s @handle in your message.").font(.footnote).foregroundStyle(.secondary)
        }
    }

    /// The quote of an edited post, which can only be taken away.
    private var quote: some View {
        HStack {
            if model.draft.removesQuote == true {
                Text("The quote is removed for good when you save.").foregroundStyle(.secondary)
                Spacer()
                Button("Keep Quote") { model.draft.removesQuote = nil }
            } else {
                Label("Quoting", systemImage: "quote.bubble")
                Spacer()
                Button("Remove Quote", role: .destructive) { removingQuote = true }
                    .confirmationDialog(
                        "Remove the quote?", isPresented: $removingQuote, titleVisibility: .visible
                    ) {
                        Button("Remove Quote", role: .destructive) { model.draft.removesQuote = true }
                    } message: {
                        Text("You cannot add it to this post again after you save.")
                    }
            }
        }
        .font(.footnote)
        .buttonStyle(.bordered)
    }

    private var prompt: LocalizedStringKey {
        if model.draft.article != nil { return "Write the article body in Markdown." }
        if model.draft.visibility == .direct && model.draft.eventID == nil { return "Write a message…" }
        return model.draft.replyTo == nil ? "What’s happening?" : "Write a reply…"
    }

    private var editor: some View {
        PostTextView(
            text: $model.draft.text, selection: $selection, isFocused: $writing, minHeight: textHeight,
            canPasteImages: model.draft.article == nil ? model.canAttach : client != nil && !uploadingImage,
            pasteImages: paste
        )
        .overlay(alignment: .topLeading) {
            if model.draft.text.isEmpty {
                Text(prompt)
                    .font(.title3).foregroundStyle(.secondary)
                    .padding(.horizontal, 5).padding(.vertical, 8)
                    .allowsHitTesting(false).accessibilityHidden(true)
            }
        }
        .padding(.horizontal, -5)
    }

    private var warning: some View {
        HStack {
            TextField("Content warning", text: $model.draft.spoilerText, axis: .vertical)
                .focused($field, equals: .warning)
            if model.draft.spoilerText.isEmpty {
                Button("Close", systemImage: "xmark.circle.fill") {
                    showingWarning = false
                    writing = true
                }.labelStyle(.iconOnly)
            }
        }
        .padding(12).background(.quaternary, in: RoundedRectangle(cornerRadius: 14))
    }

    private var actionBar: some View {
        VStack(spacing: 0) {
            Divider()
            // The largest text leaves no room for the tools beside the button.
            let layout =
                dynamicTypeSize.isAccessibilitySize
                ? AnyLayout(VStackLayout(alignment: .trailing, spacing: 4)) : AnyLayout(HStackLayout(spacing: 4))
            layout {
                tools
                HStack(spacing: 4) {
                    remainingCount
                    sendButton
                }
            }
            .padding(.horizontal, 8).padding(.vertical, 4)
            .frame(maxWidth: 740)
        }
        .background(.regularMaterial)
    }

    private var tools: some View {
        HStack(spacing: 0) {
            ScrollView(.horizontal) {
                HStack(spacing: 0) {
                    mediaButtons
                    if client != nil {
                        Button("Add Emoji", systemImage: "face.smiling") {
                            emojiSelection = selection
                            hideKeyboard()
                            pickingEmoji = true
                        }
                    }
                    if model.draft.article == nil {
                        Button("Content warning", systemImage: "exclamationmark.shield") {
                            showingWarning = true
                            field = .warning
                        }
                    }
                }
            }
            .scrollIndicators(.hidden)
            .fixedSize(horizontal: false, vertical: true)
            .labelStyle(.iconOnly)
            .buttonStyle(ComposerIconStyle())
            Divider().frame(height: 24)
            Button("Post Options", systemImage: "slider.horizontal.3") {
                hideKeyboard()
                options = true
            }
            .labelStyle(.iconOnly)
            .buttonStyle(ComposerIconStyle())
            .accessibilityIdentifier("post-options")
            if field != nil || writing {
                Button("Hide Keyboard", systemImage: "keyboard.chevron.compact.down", action: hideKeyboard)
                    .labelStyle(.iconOnly).buttonStyle(ComposerIconStyle())
            }
        }
    }

    @ViewBuilder private var remainingCount: some View {
        if let remaining = model.remaining {
            Text(remaining, format: .number)
                .font(.subheadline.weight(.semibold)).monospacedDigit()
                .foregroundStyle(remaining < 0 ? Color.red : Color.secondary)
                .fixedSize()
                .accessibilityLabel("Characters remaining: \(remaining)")
                .accessibilityIdentifier("post-remaining")
                .padding(.horizontal, 6)
        }
    }

    /// Above the keyboard and not in the navigation bar, within reach of the thumb that types.
    private var sendButton: some View {
        Button {
            hideKeyboard()
            Task { await model.confirm(using: client) }
        } label: {
            Text(sendTitle).fontWeight(.semibold).lineLimit(1).minimumScaleFactor(0.5).frame(minHeight: 30)
        }
        .buttonStyle(.borderedProminent)
        .buttonBorderShape(.capsule)
        .layoutPriority(1)
        .disabled(!model.canSend || uploadingImage || model.isFinishing)
        .accessibilityIdentifier("post-send")
    }

    @ViewBuilder private var mediaButtons: some View {
        HStack(spacing: 0) {
            PhotosPicker(
                selection: $picked, maxSelectionCount: max(1, model.attachmentRoom),
                selectionBehavior: .ordered,
                matching: model.draft.article == nil ? .any(of: [.images, .videos]) : .images,
                preferredItemEncoding: .compatible
            ) {
                Label(
                    model.draft.article == nil ? LocalizedStringKey("Photos and Videos") : "Cover Image",
                    systemImage: "photo.on.rectangle")
            }
            .accessibilityIdentifier("post-photos")
            TakePhotoButton { jpeg in
                model.importMedia([
                    {
                        let url = try await CameraPhoto.write(jpeg)
                        return try ImportedMedia(url: url, temporary: true)
                    }
                ])
            }
            .accessibilityIdentifier("take-photo")
            Button("Add media", systemImage: "paperclip") { choosingFile = true }
        }
        .disabled(!model.canAttach)
        .onChange(of: picked) { _, items in
            guard !items.isEmpty else { return }
            picked = []
            model.importMedia(
                items.map { item in
                    {
                        guard let file = try await item.loadTransferable(type: PickedMedia.self) else {
                            throw CocoaError(.fileReadUnknown)
                        }
                        return try await ImportedMedia.convert(file.url, temporary: true)
                    }
                })
        }
        .fileImporter(
            isPresented: $choosingFile,
            allowedContentTypes: model.draft.article == nil ? ImportedMedia.everything : ImportedMedia.images,
            allowsMultipleSelection: model.attachmentRoom > 1
        ) { result in
            guard case .success(let urls) = result else { return }
            model.importMedia(urls.map { url in { try await ImportedMedia.convert(url, temporary: false) } })
        }
    }

    private var settings: some View {
        NavigationStack {
            AlignedForm {
                if canUseServer {
                    Section {
                        Button("Save Draft on Server", systemImage: "tray.and.arrow.down", action: model.saveOnServer)
                            .disabled(!model.canSaveOnServer || uploadingImage)
                        DisclosureGroup("Schedule Post", isExpanded: $scheduling) {
                            if let time = model.draft.scheduledAt, time <= .now {
                                Text("The scheduled time has passed. Choose a new one.").foregroundStyle(.orange)
                            }
                            if let zone = timeZone.nameWhenForeign() {
                                LabeledContent("Time Zone", value: zone)
                            }
                            DatePicker(
                                "Publish At",
                                selection: Binding(get: { publishAt }, set: { model.chosenTime = $0 }),
                                in: model.scheduling.scheduleRange(at: .now))
                            if !model.canSchedule(publishAt) {
                                Text("Choose another time within the server scheduling window.")
                                    .foregroundStyle(.orange)
                            }
                            Button("Schedule Post") { model.schedule(at: publishAt) }
                                .disabled(
                                    !model.canSaveOnServer || uploadingImage || !model.canSend
                                        || !model.canSchedule(publishAt))
                        }
                        if model.draft.scheduledAt != nil {
                            Button("Publish Now", systemImage: "paperplane", action: model.send)
                                .disabled(!model.canSend || uploadingImage)
                        }
                    }
                }
                if !model.draft.isEdit && (model.mayWriteArticle || model.draft.article != nil)
                    && (model.draft.canBeArticle || model.draft.article != nil)
                {
                    Toggle(
                        "Write an Article",
                        isOn: Binding(
                            get: { model.draft.article != nil },
                            set: { model.draft.article = $0 ? ArticleDraft() : nil })
                    )
                    .disabled(model.isAddingMedia || model.isAutosaving || uploadingImage)
                }
                if model.draft.article == nil && model.draft.attachmentCount == 0 && !model.isAddingMedia
                    && !model.draft.isEdit
                {
                    PollEditor(poll: $model.draft.poll)
                }
                Section {
                    if model.draft.eventID == nil && !model.draft.isEdit
                        && model.draft.visibility != .direct
                    {
                        NavigationLink("Interaction Settings") { InteractionEditor(draft: $model.draft) }
                    }
                    LanguagePicker(
                        title: "Language", language: $model.language,
                        unset: !model.draft.isEdit ? nil : "Not set")
                } footer: {
                    if model.draft.eventID != nil {
                        Text("Only readers of this event’s board can see your post.")
                    } else {
                        Text(model.draft.visibility.audience)
                    }
                    if let ceiling = model.account.permittedVisibilities?.first, ceiling != .public {
                        Text("Your account can post up to \(Text(ceiling.title)).")
                    }
                }
            }
            .navigationTitle("Post Options")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { options = false }
                }
            }
            .alert("Could Not Complete Action", isPresented: showingError) {
                Button("OK", role: .cancel) {}
            } message: {
                Text(model.errorMessage ?? "")
            }
        }
    }

    private var canUseServer: Bool {
        client != nil && model.draft.eventID == nil && !model.draft.isEdit
    }

    @ViewBuilder private var saveStatus: some View {
        if model.hasUnsavedChanges {
            Text("Draft not saved. Check the space available on this device.").foregroundStyle(.red)
            Button("Retry Save", action: model.save)
        }
        if model.serverConflict {
            if model.draft.editingPostID != nil {
                Text("This post has changed on the server. Your edits are still on this device.")
            } else if model.draft.editingArticleID == nil {
                Text("A newer draft exists on the server. Your edits are still on this device.")
            } else {
                Text("This article has changed on the server. Your edits are still on this device.")
            }
            if model.draft.editingPostID != nil {
                Button("Keep My Edits") { model.keepEdits() }
            } else {
                Button("Save as a New Draft") { model.saveAsCopy() }
            }
        } else if canUseServer {
            if model.isAutosaving {
                ProgressView("Saving article…")
            } else if model.autosaveFailed, let client {
                Text("Article saved on this device only.")
                Button("Retry Autosave") { Task { await model.autosave(using: client) } }
            } else if model.isOnServer, model.draft.article != nil {
                Label("Article saved on server", systemImage: "checkmark")
            }
            if let date = model.draft.scheduledAt {
                Text("Currently scheduled for \(date, format: .dateTime.year().month().day().hour().minute())")
            }
        }
    }

    @ViewBuilder private var articleTools: some View {
        if let article = Binding(lasting: $model.draft.article) {
            HStack {
                Button("Bold", systemImage: "bold") { insert(prefix: "**", suffix: "**") }
                    .keyboardShortcut("b", modifiers: .command)
                Button("Link", systemImage: "link") { insert(prefix: "[", suffix: "](https://)") }
                    .keyboardShortcut("k", modifiers: .command)
                PhotosPicker(selection: $inlineImage, matching: .images, preferredItemEncoding: .compatible) {
                    Label("Insert Image", systemImage: "photo")
                }.disabled(uploadingImage)
                TakePhotoButton { jpeg in
                    uploadInlineImages([{ try await CameraPhoto.write(jpeg) }])
                }.disabled(uploadingImage)
                Spacer()
                if let client {
                    NavigationLink {
                        ArticlePreviewScreen(client: client, draft: model.draft)
                    } label: {
                        Label("Preview Article", systemImage: "eye")
                    }
                }
            }
            .buttonStyle(ComposerIconStyle()).labelStyle(.iconOnly)
            if uploadingImage { ProgressView("Uploading image…") }
            TextField("Summary", text: article.summary, axis: .vertical).focused($field, equals: .summary)
            TextField("Hashtags", text: article.tags).focused($field, equals: .tags)
            if !article.wrappedValue.isValid {
                Text("Use a title of 1–200 characters, a summary up to 500 characters and up to 10 hashtags.")
                    .font(.caption)
            }
        }
    }

    @ViewBuilder private var pollSummary: some View {
        if let poll = model.draft.poll {
            Button {
                hideKeyboard()
                editingPoll = true
            } label: {
                Label("Poll", systemImage: "chart.bar")
                Spacer()
                Text(poll.options.joined(separator: " · ")).lineLimit(1)
                Image(systemName: "chevron.right")
            }
            .buttonStyle(.bordered)
            if !poll.isValid {
                Text("Enter two to four distinct choices up to 50 characters each.").font(.footnote)
            }
        }
    }

    @ViewBuilder private var media: some View {
        if model.draft.article != nil { Text("Cover Image").font(.headline) }
        let attachments = model.draft.orderedAttachments
        ForEach(Array(attachments.enumerated()), id: \.element.id) { index, attachment in
            AttachmentRow(
                source: DraftThumbnail.Source(attachment), name: name(of: attachment, at: index + 1),
                outbox: model.outbox, client: client, description: description(of: attachment), field: $field,
                focusValue: .description(attachment.id),
                move: movement(of: attachment.id, at: index, count: attachments.count),
                placeFocus: placement(of: attachment)
            ) {
                let id = attachment.id
                model.draft.savedMedia?.removeAll { $0.id == id }
                model.draft.media.removeAll { $0.id == id }
            }
        }
        if let importing = model.importing {
            HStack {
                ProgressView(value: Double(importing.done), total: Double(importing.total)) {
                    Text("Adding media… \(importing.done) of \(importing.total)")
                }
                Button("Cancel", action: model.cancelImport).buttonStyle(.bordered)
            }
        }
        if model.needsDescriptions { Text("Describe each attachment before posting.").foregroundStyle(.orange) }
        if model.draft.attachmentCount > 0 || model.draft.article != nil {
            // A content warning covers the media too.
            Toggle(
                "Sensitive media",
                isOn: model.draft.hasWarning ? .constant(true) : $model.draft.sensitive
            ).disabled(model.draft.hasWarning)
        }
    }

    private func name(of attachment: DraftAttachment, at number: Int) -> LocalizedStringKey {
        guard case .staged(let media) = attachment else { return "Attachment \(number)" }
        if media.mimeType.hasPrefix("image/") { return "Photo \(number)" }
        return media.mimeType.hasPrefix("video/") ? "Video \(number)" : "Audio \(number)"
    }

    private func description(of attachment: DraftAttachment) -> Binding<String> {
        switch attachment {
        case .saved(let media):
            Binding(lasting: $model.draft.savedMedia)?.lasting(media).description ?? .constant(media.description)
        case .staged(let media): $model.draft.media.lasting(media).description
        }
    }

    /// Opens the editor of the focal point. The server takes none for an attachment that a post has already.
    private func placement(of attachment: DraftAttachment) -> (() -> Void)? {
        switch attachment {
        case .saved(let media): guard media.fromPost != true, !model.draft.isEdit else { return nil }
        case .staged(let media): guard media.mimeType.hasPrefix("image/") else { return nil }
        }
        return { placing = FocalPoint(source: DraftThumbnail.Source(attachment), attachment: attachment.id) }
    }

    /// Moves the attachment at `index` by one place, where there is one to go to.
    private func movement(of id: String, at index: Int, count: Int) -> AttachmentMove {
        AttachmentMove(
            earlier: index > 0 ? { model.draft.moveAttachment(id, by: -1) } : nil,
            later: index + 1 < count ? { model.draft.moveAttachment(id, by: 1) } : nil)
    }

    /// Attaches the images to a post, and puts them into the text of an article.
    private func paste(_ images: [NSItemProvider]) {
        if model.draft.article != nil { return uploadInlineImages(images.map(PastedImage.load)) }
        // Only the images that have room are read.
        let loads = images.prefix(model.attachmentRoom).map(PastedImage.load)
        model.importMedia(loads.map { load in { try await ImportedMedia.convert(load(), temporary: true) } })
    }

    private func uploadInlineImages(_ loads: [@MainActor () async throws -> URL]) {
        guard let client, !uploadingImage else { return }
        uploadingImage = true
        Task {
            defer { uploadingImage = false }
            var uploaded: [String] = []
            do {
                for load in loads {
                    let file = try await ImportedMedia.convert(load(), temporary: true)
                    defer { file.release() }
                    uploaded.append(try await client.articleImage(file.url, mime: file.mimeType))
                }
            } catch { model.errorMessage = socialError(error) }
            guard !uploaded.isEmpty, model.draft.article != nil, !model.isFinished else { return }
            insert(prefix: "![", suffix: "](media:" + uploaded.joined(separator: ")\n\n![](media:") + ")")
        }
    }

    private func insertEmoji(_ value: String) {
        var place = model.draft.text.endIndex..<model.draft.text.endIndex
        if case .selection(let range)? = emojiSelection?.indices, range.upperBound <= place.upperBound { place = range }
        let text = model.draft.text
        insert(
            prefix: EmojiInsertion.spaced(value, after: text[..<place.lowerBound], before: text[place.upperBound...]),
            at: emojiSelection)
    }

    private func insert(prefix: String, suffix: String = "", at saved: TextSelection? = nil) {
        var text = model.draft.text
        var offset = text.count + prefix.count
        if let selection = saved ?? selection, case .selection(let range) = selection.indices,
            range.upperBound <= text.endIndex,
            text.indices.contains(range.lowerBound) || range.lowerBound == text.endIndex,
            text.indices.contains(range.upperBound) || range.upperBound == text.endIndex
        {
            let selected = suffix.isEmpty ? "" : String(text[range])
            offset = text.distance(from: text.startIndex, to: range.lowerBound) + prefix.count + selected.count
            text.replaceSubrange(range, with: prefix + selected + suffix)
        } else {
            text.append(prefix + suffix)
        }
        model.draft.text = text
        let cursor = text.index(text.startIndex, offsetBy: min(offset, text.count))
        selection = TextSelection(insertionPoint: cursor)
    }

    private var showingError: Binding<Bool> {
        Binding(get: { model.errorMessage != nil }, set: { if !$0 { model.errorMessage = nil } })
    }

}

/// Asks before a swipe closes the composer with a change that only this device has. The dialog of the system needs iOS
/// 27: before that, and where nothing can keep the change, such a swipe does not close it and the Close button asks.
private struct SwipeToClose<Actions: View>: ViewModifier {
    let blocked: Bool
    let asks: Bool
    let canKeep: Bool
    let title: LocalizedStringKey
    let actions: Actions

    func body(content: Content) -> some View {
        if #available(iOS 27.0, *) {
            content
                .interactiveDismissDisabled(blocked || (asks && !canKeep))
                .dismissalConfirmationDialog(title, shouldPresent: asks && canKeep && !blocked) { actions }
        } else {
            content.interactiveDismissDisabled(blocked || asks)
        }
    }
}

extension PostComposer.Keeping {
    fileprivate var title: LocalizedStringKey {
        switch self {
        case .draft: "Save Draft"
        case .copy: "Save as a New Draft"
        case .changes: "Save Changes"
        }
    }
}

private struct ComposerIconStyle: ButtonStyle {
    @ScaledMetric private var size: CGFloat = 44

    @Environment(\.isEnabled) private var enabled

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.title3)
            .foregroundStyle(Color.accentColor)
            .frame(minWidth: size, minHeight: size)
            .contentShape(Rectangle())
            .opacity(enabled ? (configuration.isPressed ? 0.5 : 1) : 0.35)
    }
}

extension PostVisibility {
    fileprivate var audience: LocalizedStringKey {
        switch self {
        case .public: "Anyone can see this post on public timelines."
        case .local: "Visible to people signed in on this server and your followers."
        case .unlisted: "Anyone can see this post. It stays off public timelines."
        case .private: "Visible to followers and people you mention."
        case .direct: "Visible to people you mention."
        }
    }
}

private struct AttachmentMove {
    let earlier: (() -> Void)?
    let later: (() -> Void)?
}

/// An attachment with its picture, its description and a menu of what can be done with it.
private struct AttachmentRow<Field: Hashable>: View {
    let source: DraftThumbnail.Source
    let name: LocalizedStringKey
    let outbox: any PostOutbox
    let client: (any DraftService)?
    @Binding var description: String
    let field: FocusState<Field?>.Binding
    let focusValue: Field
    let move: AttachmentMove
    /// Opens the editor of the focal point, where the attachment has one.
    let placeFocus: (() -> Void)?
    let remove: () -> Void
    @ScaledMetric private var size: CGFloat = 80
    @ScaledMetric private var target: CGFloat = 44

    var body: some View {
        HStack(alignment: .top, spacing: 12) {
            DraftThumbnail(source: source, outbox: outbox, client: client)
                .frame(width: size, height: size)
                .clipShape(RoundedRectangle(cornerRadius: 12))
            VStack(alignment: .leading, spacing: 4) {
                Text(name).font(.caption).foregroundStyle(.secondary)
                TextField("Media description", text: $description, axis: .vertical)
                    .lineLimit(2...5)
                    .focused(field, equals: focusValue)
            }
            Menu {
                if let placeFocus {
                    Button("Focal Point", systemImage: "viewfinder", action: placeFocus)
                }
                if let earlier = move.earlier { Button("Move Up", systemImage: "arrow.up", action: earlier) }
                if let later = move.later { Button("Move Down", systemImage: "arrow.down", action: later) }
                Button("Remove", systemImage: "trash", role: .destructive, action: remove)
            } label: {
                Label("Attachment Options", systemImage: "ellipsis.circle")
                    .labelStyle(.iconOnly)
                    .font(.title3)
                    .frame(minWidth: max(44, target), minHeight: max(44, target))
                    .contentShape(Rectangle())
            }
        }
        .padding(12)
        .background(Color.secondary.opacity(0.08), in: RoundedRectangle(cornerRadius: 18))
    }
}
