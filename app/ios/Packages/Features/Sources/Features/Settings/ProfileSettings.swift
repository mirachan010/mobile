import Domain
import SwiftUI

/// The hashtags on the profile, one row each.
struct FeaturedTagsScreen: View {
    /// How many the server takes.
    static let limit = 10
    let tools: any AccountTools
    @State private var model = SettingsValue<[String]>()
    @State private var adding = false

    var body: some View {
        SettingsForm(model: model, load: { try await tools.featuredTags() }) { tags in
            Section {
                ForEach(Array(tags.enumerated()), id: \.element) { index, tag in
                    EmojiText("#" + tag)
                        .menuRowSeparator()
                        .contextMenu {
                            if index > 0 {
                                Button("Move Up", systemImage: "arrow.up") { move([index], to: index - 1) }
                            }
                            if index + 1 < tags.count {
                                Button("Move Down", systemImage: "arrow.down") { move([index], to: index + 2) }
                            }
                            Button("Remove", systemImage: "trash", role: .destructive) { remove([tag]) }
                        }
                }
                .onDelete { remove($0.map { tags[$0] }) }
                .onMove(perform: move)
                if tags.isEmpty { Text("No featured hashtags.").foregroundStyle(.secondary) }
            } footer: {
                Text("Your profile shows up to \(Self.limit) hashtags.")
            }
        }
        .navigationTitle("Featured hashtags")
        .toolbar {
            if let tags = model.value, !tags.isEmpty { EditButton() }
            Button("Add Hashtag", systemImage: "plus") { adding = true }
                .disabled(model.value.map { $0.count >= Self.limit } ?? true)
        }
        .sheet(isPresented: $adding) {
            HashtagForm(title: "Add Hashtag", confirm: "Add", known: model.value ?? [], limit: Self.limit) { name in
                try await model.save { try await tools.setFeaturedTags((model.value ?? []) + [name]) }
            }
        }
    }

    private func move(_ source: IndexSet, to destination: Int) {
        Self.move(source, to: destination, in: model, using: tools)
    }

    /// Puts the hashtags at `source` before the one at `destination`, as a list tells of a row that was dragged.
    static func move(
        _ source: IndexSet, to destination: Int, in model: SettingsValue<[String]>, using tools: any AccountTools
    ) {
        guard let tags = model.value else { return }
        var moved = tags
        moved.move(fromOffsets: source, toOffset: destination)
        let order = moved
        guard order != tags else { return }
        model.change {
            $0 = order
        } send: {
            try await tools.setFeaturedTags(order)
        }
    }

    private func remove(_ names: [String]) {
        guard let tags = model.value else { return }
        let left = tags.filter { !names.contains($0) }
        model.change {
            $0 = $0.filter { !names.contains($0) }
        } send: { [tools] in
            try await tools.setFeaturedTags(left)
        }
    }

    /// The name of a hashtag typed with or without its sign, or nil when it is none or one of `tags`.
    static func name(_ text: String, addingTo tags: [String]) -> String? {
        guard let name = HashtagName.typed(text),
            !tags.contains(where: { HashtagName.folded($0) == HashtagName.folded(name) })
        else { return nil }
        return name
    }
}

/// Asks for the name of one hashtag that is not among those `known`.
struct HashtagForm: View {
    let title: LocalizedStringKey
    let confirm: LocalizedStringKey
    let known: [String]
    /// How many the server takes.
    let limit: Int
    var footer: LocalizedStringKey?
    let add: (String) async throws -> Void
    @State private var text = ""
    @FocusState private var writing: Bool

    private var name: String? { FeaturedTagsScreen.name(text, addingTo: known) }

    var body: some View {
        SettingsSheet(
            title: title, confirm: confirm, changed: !text.isEmpty, valid: name != nil && known.count < limit
        ) {
            if let name { try await add(name) }
        } fields: {
            Section {
                TextField("Hashtag", text: $text)
                    .focused($writing)
                    .onAppear { writing = true }
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
            } footer: {
                if let footer { Text(footer) }
            }
        }
    }
}

struct BadgesScreen: View {
    let tools: any AccountTools
    @State private var model = SettingsValue<[ProfileBadge]>()

    var body: some View {
        SettingsForm(model: model, load: { try await tools.badges() }) { badges in
            Section {
                ForEach(badges) { badge in
                    Toggle(isOn: binding(badge)) { Text(verbatim: badge.label) }.menuRowSeparator()
                }
                if badges.isEmpty { Text("You have no badges.").foregroundStyle(.secondary) }
            } footer: {
                if !badges.isEmpty { Text("Your profile shows the badges that are turned on.") }
            }
        }
        .navigationTitle("Profile badges")
    }

    private func binding(_ badge: ProfileBadge) -> Binding<Bool> {
        Binding(
            get: { badge.displayed },
            set: { displayed in
                guard displayed != badge.displayed, let badges = model.value else { return }
                let apply: (inout [ProfileBadge]) -> Void = { badges in
                    if let index = badges.firstIndex(where: { $0.id == badge.id }) {
                        badges[index].displayed = displayed
                    }
                }
                model.change(apply) { [tools] in
                    let saved = try await tools.setBadge(badge.id, displayed: displayed)
                    return (model.value ?? badges).map { $0.id == saved.id ? saved : $0 }
                }
            })
    }
}

struct SupporterListingScreen: View {
    let tools: any AccountTools
    @State private var model = SettingsValue<Bool>()

    var body: some View {
        SettingsForm(model: model, load: { try await tools.isListedAsSupporter() }) { listed in
            Toggle(
                "Show me in the supporter list",
                isOn: Binding(
                    get: { listed },
                    set: { value in
                        guard value != listed else { return }
                        model.change {
                            $0 = value
                        } send: { [tools] in
                            try await tools.setListedAsSupporter(value)
                        }
                    }))
        }
        .navigationTitle("Supporter visibility")
    }
}

struct MutedDomainsScreen: View {
    let tools: any AccountTools
    let model: SocialModel
    @State private var rows = PagedRows<MutedDomain>()
    @State private var adding = false

    var body: some View {
        SettingsRows(
            rows: rows, empty: "No Muted Servers", symbol: "speaker.slash",
            action: RowAction(
                title: "Unmute", symbol: "speaker.wave.2",
                question: { Text("Unmute \(HandleText.breakable($0.domain))?") },
                send: { mute in
                    try await model.unmuteServer(mute.domain, with: tools)
                    return nil
                }),
            load: { try await tools.mutedDomains(cursor: $0) }
        ) { mute in
            VStack(alignment: .leading) {
                Text(verbatim: mute.domain)
                Text("Muted \(mute.mutedAt, format: .dateTime.year().month().day())")
                    .font(.subheadline).foregroundStyle(.secondary)
            }
        }
        .navigationTitle("Muted Servers")
        .toolbar { Button("Mute Server", systemImage: "plus") { adding = true } }
        .sheet(isPresented: $adding) {
            MuteServerForm { domain in
                rows.add(try await model.muteServer(domain, with: tools))
            }
        }
    }

    /// The host of a server typed as an address, or nil when it cannot be one.
    static func host(_ text: String) -> String? {
        let text = text.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let host = text.contains("://") ? URL(string: text)?.host() : String(text.trimmingPrefix("@"))
        guard let host, host.contains("."), !host.hasPrefix("."), !host.hasSuffix("."),
            !host.contains(where: { $0.isWhitespace || "/@?#".contains($0) })
        else { return nil }
        return host
    }
}

private struct MuteServerForm: View {
    let mute: (String) async throws -> Void
    @State private var text = ""
    @FocusState private var writing: Bool

    var body: some View {
        let host = MutedDomainsScreen.host(text)
        SettingsSheet(title: "Mute Server", confirm: "Mute", changed: !text.isEmpty, valid: host != nil) {
            if let host { try await mute(host) }
        } fields: {
            Section {
                TextField("Server address", text: $text, prompt: Text(verbatim: "example.com"))
                    .focused($writing)
                    .onAppear { writing = true }
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .keyboardType(.URL)
            } footer: {
                Text("You will not see posts or notifications from this server and its subdomains.")
            }
        }
    }
}

struct AliasesScreen: View {
    let tools: any AccountTools
    let browser: URL
    @State private var model = SettingsValue<[AccountAlias]>()

    var body: some View {
        SettingsForm(model: model, browser: browser, load: { try await tools.aliases() }) { aliases in
            Section {
                ForEach(aliases) { alias in
                    Group {
                        if let handle = alias.handle { HandleText(address: handle) } else { Text(verbatim: alias.uri) }
                    }
                    .textSelection(.enabled)
                    .menuRowSeparator()
                }
                if aliases.isEmpty { Text("No aliases.").foregroundStyle(.secondary) }
            } footer: {
                Text("Accounts listed here can move their followers to this account.")
            }
        }
        .navigationTitle("Account aliases")
    }
}

struct RetentionScreen: View {
    let tools: any AccountTools
    let browser: URL
    @State private var model = SettingsValue<RetentionPolicy>()

    var body: some View {
        SettingsForm(model: model, browser: browser, load: { try await tools.retention() }) { policy in
            Section {
                LabeledContent("Delete old posts") {
                    if let days = policy.days { Text("After ^[\(days) day](inflect: true)") } else { Text("Off") }
                }
                if let days = policy.serverDays {
                    LabeledContent("Server maximum") { Text("^[\(days) day](inflect: true)") }
                    if let start = policy.serverStart {
                        LabeledContent("In effect from") { Text(start, format: .dateTime.year().month().day()) }
                    }
                }
            }
            if policy.days != nil {
                Section("Posts That Stay") {
                    ForEach(policy.keeps, id: \.self) { Text($0.title).menuRowSeparator() }
                    if policy.keepsBoosts > 0 { Text("With at least ^[\(policy.keepsBoosts) boost](inflect: true)") }
                    if policy.keepsFavourites > 0 {
                        Text("With at least ^[\(policy.keepsFavourites) favourite](inflect: true)")
                    }
                    if policy.keeps.isEmpty, policy.keepsBoosts == 0, policy.keepsFavourites == 0 {
                        Text("None").foregroundStyle(.secondary)
                    }
                }
            }
        }
        .navigationTitle("Automatic deletion")
    }
}

extension RetentionPolicy.Exception {
    fileprivate var title: LocalizedStringKey {
        switch self {
        case .pinned: "Pinned"
        case .bookmarked: "Bookmarked"
        case .favourites: "Favourites"
        case .media: "Media"
        case .polls: "Polls"
        case .articles: "Articles"
        case .visibility(let visibility): visibility.title
        }
    }
}
