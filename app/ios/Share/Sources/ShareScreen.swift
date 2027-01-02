import Domain
import SwiftUI
import UIKit

struct ShareScreen: View {
    @Bindable var model: ShareModel
    @State private var discarding = false
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @ScaledMetric(relativeTo: .body) private var textHeight: CGFloat = 108
    @ScaledMetric(relativeTo: .body) private var thumbnailSize: CGFloat = 56

    /// The description of `media`, which may be removed while its field has the keyboard.
    private func description(of media: DraftMedia) -> Binding<String> {
        Binding(
            get: { model.input.draft.media.first { $0.id == media.id }?.description ?? media.description },
            set: { text in
                guard let index = model.input.draft.media.firstIndex(where: { $0.id == media.id }) else { return }
                model.input.draft.media[index].description = text
            })
    }

    private func focus(of media: DraftMedia) -> Binding<AttachmentFocus?> {
        Binding(
            get: { model.input.draft.media.first { $0.id == media.id }?.focus },
            set: { point in
                guard let index = model.input.draft.media.firstIndex(where: { $0.id == media.id }) else { return }
                model.input.draft.media[index].focus = point
            })
    }

    var body: some View {
        NavigationStack {
            content
                .navigationTitle("New Post")
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    if case .unsent = model.phase {
                        ToolbarItem(placement: .confirmationAction) {
                            Button("Done", action: model.finish)
                        }
                    } else if canCancel {
                        ToolbarItem(placement: .cancellationAction) {
                            Button("Cancel", role: .cancel) {
                                if model.hasWriting { discarding = true } else { model.cancel() }
                            }
                            .confirmationDialog(
                                "Discard this post?", isPresented: $discarding, titleVisibility: .visible
                            ) {
                                Button("Discard", role: .destructive, action: model.cancel)
                                Button("Keep Editing", role: .cancel) {}
                            }
                        }
                        if case .editing = model.phase {
                            ToolbarItem(placement: .confirmationAction) {
                                Button(model.input.scheduledAt == nil ? "Post" : "Schedule") {
                                    Task { await model.post() }
                                }
                                .disabled(!model.input.canPost || model.preparingLink)
                            }
                        }
                    }
                }
                .alert("Could Not Start Posting", isPresented: $model.couldNotStart) {
                    Button("OK", role: .cancel) {}
                } message: {
                    Text("Check that you are signed in and have space on this device, then try again.")
                }
        }
        .environment(
            \.timeZone,
            model.input.account?.postingDefaults?.timeZone.flatMap { TimeZone(identifier: $0) } ?? .autoupdatingCurrent
        )
        .task { await model.prepare() }
    }

    private var canCancel: Bool {
        switch model.phase {
        case .editing, .loading, .invalid: true
        case .sending, .unsent, .closed: false
        }
    }

    @ViewBuilder private var content: some View {
        if model.input.accounts.isEmpty {
            ContentUnavailableView(
                "Sign In Required", systemImage: "person.crop.circle",
                description: Text("Open mycroblog and sign in before sharing a post."))
        } else {
            switch model.phase {
            case .loading:
                ProgressView("Preparing post…")
            case .invalid(let failure):
                ContentUnavailableView(
                    "Could Not Share", systemImage: "exclamationmark.triangle",
                    description: Text(message(for: failure)))
            case .editing:
                editor
            case .sending:
                switch model.sending {
                case .save: ProgressView("Saving Draft…")
                case .schedule: ProgressView("Scheduling…")
                case .publish, nil: ProgressView("Posting…")
                }
            case .unsent:
                ContentUnavailableView(
                    "Post Not Sent", systemImage: "exclamationmark.triangle",
                    description: Text("Your post was saved as unsent. Open mycroblog to try again."))
            case .closed:
                EmptyView()
            }
        }
    }

    private var editor: some View {
        Form {
            Group {
                Section {
                    accountRow
                    if model.input.sharedLink != nil {
                        Button("Use Share Link Details") { Task { await model.useLink() } }
                    }
                    if model.input.draft.replyTo != nil { target("Replying to") }
                    if model.input.draft.quoteID != nil { target("Quoting") }
                    if model.input.draft.missingTarget == true {
                        Text("Original post unavailable. This is a new post.")
                    }
                    if model.input.draft.needsApproval == true { Text("The author must approve this interaction.") }
                    TextEditor(text: $model.input.draft.text)
                        .frame(minHeight: textHeight)
                        .accessibilityLabel("Post text")
                        .accessibilityIdentifier("post-text")
                    ShareField(title: "Content warning", text: $model.input.draft.spoilerText)
                } footer: {
                    if let obstacle = model.input.obstacle, let reason = reason(obstacle) {
                        Text(reason)
                    } else if let remaining = model.input.remaining {
                        Text("Characters remaining: \(remaining)")
                    }
                }
                if !model.input.draft.media.isEmpty {
                    Section("Media") {
                        ForEach(model.input.draft.media) { media in
                            VStack(alignment: .leading, spacing: 6) {
                                let isLarge = dynamicTypeSize.isAccessibilitySize
                                let layout =
                                    isLarge
                                    ? AnyLayout(VStackLayout(alignment: .leading, spacing: 6))
                                    : AnyLayout(HStackLayout())
                                layout {
                                    preview(of: media)
                                    if !isLarge { Spacer() }
                                    Button("Remove", role: .destructive) { model.remove(media) }
                                        .buttonStyle(.borderless)
                                }
                                ShareField(title: "Media description", text: description(of: media))
                                if media.takesFocus {
                                    NavigationLink("Focal Point") {
                                        ShareFocalPoint(picture: model.previews[media.id], point: focus(of: media))
                                    }
                                }
                            }
                        }
                        Toggle(
                            "Sensitive media",
                            isOn: model.input.draft.hasWarning ? .constant(true) : $model.input.draft.sensitive
                        ).disabled(model.input.draft.hasWarning)
                    }
                }
                if model.input.mayHavePoll { SharePoll(poll: $model.input.draft.poll) }
                Section {
                    Picker("Visibility", selection: $model.input.draft.visibility) {
                        ForEach(model.input.visibilities, id: \.self) { value in
                            Text(visibilityTitle(value))
                                .tag(value)
                        }
                    }
                    .pickerStyle(.menu)
                    NavigationLink {
                        ShareLanguages(language: $model.input.draft.language)
                    } label: {
                        LabeledContent("Language") {
                            Text(verbatim: LanguageNames.name(of: model.input.draft.language))
                        }
                    }
                    if !model.input.draft.ruledInteractions.isEmpty {
                        NavigationLink("Interaction Settings") { ShareInteractions(draft: $model.input.draft) }
                    }
                }
                ShareSchedule(date: $model.input.scheduledAt, limits: model.input.scheduling)
                Section {
                    Button("Save Draft on Server", systemImage: "tray.and.arrow.down") {
                        Task { await model.saveDraft() }
                    }
                    .disabled(!model.input.canSaveDraft)
                }
            }
            // The lines start at the margin of the row, not behind a picture.
            .alignmentGuide(.listRowSeparatorLeading) { $0[.leading] }
        }
        .disabled(model.preparingLink)
        .scrollDismissesKeyboard(.interactively)
    }

    @ViewBuilder private var accountRow: some View {
        if model.input.accounts.count > 1 {
            Picker(selection: $model.input.accountID) {
                ForEach(model.input.accounts) { account in
                    ShareAccountLabel(account: account).tag(Optional(account.id))
                }
            } label: {
                Text("Account")
            } currentValueLabel: {
                if let account = model.input.account { address(of: account) } else { Text("Choose an account") }
            }
            .pickerStyle(.navigationLink)
            .disabled(model.input.draft.separateDraft == true)
        } else if let account = model.input.account {
            ShareAccountLabel(account: account)
        }
    }

    /// The post that the shared link answers or quotes, by its author and the beginning of its text.
    private func target(_ title: LocalizedStringKey) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(title).font(.footnote).foregroundStyle(.secondary)
            if let item = model.target {
                Text(verbatim: item.author.handle ?? item.author.displayName.plainText).font(.subheadline.bold())
                Text(verbatim: item.post.displayedWarning?.plainText ?? item.post.content.plainText)
                    .font(.subheadline).lineLimit(3)
            } else {
                Text("The post in the link").font(.subheadline)
            }
        }
        .accessibilityElement(children: .combine)
    }

    @ViewBuilder private func preview(of media: DraftMedia) -> some View {
        if let data = model.thumbnails[media.id], let image = UIImage(data: data) {
            Image(uiImage: image).resizable().scaledToFill()
                .frame(width: thumbnailSize, height: thumbnailSize)
                .clipShape(RoundedRectangle(cornerRadius: 8))
                .accessibilityLabel("Image")
        } else if media.mimeType.hasPrefix("video/") {
            Label("Video", systemImage: "film")
        } else if media.mimeType.hasPrefix("audio/") {
            Label("Audio", systemImage: "waveform")
        } else {
            Label("Image", systemImage: "photo")
        }
    }

    private func reason(_ obstacle: ShareInput.Obstacle) -> LocalizedStringKey? {
        switch obstacle {
        case .account: "Choose an account"
        case .empty: "Add text or media before posting."
        case .tooLong: "Characters over the limit: \(-(model.input.remaining ?? 0))"
        case .descriptions: "Describe each attachment before posting."
        case .recipient: "Include each recipient’s @handle in your message."
        case .poll, .schedule: nil  // The section of each says it, beside what to change.
        case .unsupported: "This account cannot send the post with these settings."
        }
    }

    /// Break a long address without inserting hyphens into a host.
    private func address(of account: SignedInAccount) -> some View {
        Text(verbatim: account.address.map(String.init).joined(separator: "\u{200B}"))
            .accessibilityLabel(Text(verbatim: account.address))
    }

    private func visibilityTitle(_ value: PostVisibility) -> LocalizedStringKey {
        switch value {
        case .public: "Public"
        case .local: "visibility.local"
        case .unlisted: "Unlisted"
        case .private: "visibility.private"
        case .direct: "Direct"
        }
    }

    private func message(for failure: ShareInput.Failure) -> LocalizedStringKey {
        switch failure {
        case .missing: "Share text, a web link or a media file."
        case .tooLarge: "Choose media files totaling at most 512 MiB."
        case .tooManyFiles: "Choose up to four media files."
        case .unsupported: "Check the link or file format and the space available on this device."
        }
    }
}

/// A field whose title wraps while it is empty. The prompt of a `TextField` is one line, which large text cuts off.
private struct ShareField: View {
    let title: LocalizedStringKey
    @Binding var text: String

    var body: some View {
        ZStack(alignment: .topLeading) {
            if text.isEmpty {
                Text(title).foregroundStyle(.tertiary).allowsHitTesting(false).accessibilityHidden(true)
            }
            TextField(title, text: $text, prompt: Text(verbatim: " "), axis: .vertical)
                .accessibilityLabel(title)
        }
    }
}

private struct ShareAccountLabel: View {
    let account: SignedInAccount
    @ScaledMetric(relativeTo: .body) private var size: CGFloat = 36

    var body: some View {
        HStack {
            AsyncImage(url: account.avatar) { image in
                image.resizable().scaledToFill()
            } placeholder: {
                // As in the app, the letter stands in for the picture.
                Color(.systemGray5).overlay {
                    Text(verbatim: initial(of: account.displayName))
                        .font(.system(size: size * 0.45, weight: .medium))
                        .lineLimit(1)
                        .fixedSize()
                }
            }
            .frame(width: size, height: size)
            .clipShape(Circle())
            .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 2) {
                Text(verbatim: account.displayName).font(.headline)
                Text(verbatim: account.address).font(.subheadline).foregroundStyle(.secondary)
            }
        }
        .accessibilityElement(children: .combine)
    }
}

/// The languages by name, those of the device first.
private struct ShareLanguages: View {
    @Binding var language: String
    @Environment(\.dismiss) private var dismiss
    @State private var query = ""
    @State private var all: [String] = []

    private var shown: [String] {
        let term = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !term.isEmpty else {
            return LanguageNames.unique([language] + LanguageNames.preferred + all)
        }
        return all.filter { LanguageNames.name(of: $0).localizedStandardContains(term) }
    }

    var body: some View {
        List {
            ForEach(shown, id: \.self) { row($0) }
        }
        .overlay { if !query.isEmpty, shown.isEmpty { ContentUnavailableView.search(text: query) } }
        .searchable(text: $query, prompt: "Search languages")
        .navigationTitle("Language")
        .navigationBarTitleDisplayMode(.inline)
        .onAppear { if all.isEmpty { all = LanguageNames.all } }
    }

    private func row(_ tag: String) -> some View {
        Button {
            language = tag
            dismiss()
        } label: {
            HStack {
                Text(verbatim: LanguageNames.name(of: tag)).foregroundStyle(Color.primary)
                Spacer(minLength: 0)
                if tag == language { Image(systemName: "checkmark").accessibilityHidden(true) }
            }
        }
        .accessibilityAddTraits(tag == language ? .isSelected : [])
    }
}
