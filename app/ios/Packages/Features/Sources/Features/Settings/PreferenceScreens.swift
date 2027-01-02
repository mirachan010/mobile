import Domain
import SwiftUI

/// The preferences of the account on its server, one screen per purpose.
struct PreferenceScreen: View {
    enum Purpose: CaseIterable {
        case writing, reading, language

        var title: LocalizedStringKey {
            switch self {
            case .writing: "Writing"
            case .reading: "Reading"
            case .language: "Language and Region"
            }
        }

        var symbol: String {
            switch self {
            case .writing: "square.and.pencil"
            case .reading: "text.book.closed"
            case .language: "globe"
            }
        }
    }

    let purpose: Purpose
    let tools: any AccountTools
    let model: SocialModel
    @State private var value = SettingsValue<AccountPreferences>()
    @Environment(\.locale) private var locale

    var body: some View {
        SettingsForm(model: value, load: { try await tools.preferences() }) { preferences in
            switch purpose {
            case .writing: writing(preferences)
            case .reading: reading(preferences)
            case .language: language(preferences)
            }
        }
        .navigationTitle(purpose.title)
    }

    /// A control of one preference: it shows the new value at once and sends it.
    private func binding<Value>(
        _ path: WritableKeyPath<AccountPreferences, Value>, of preferences: AccountPreferences,
        _ change: @escaping (Value) -> PreferenceChange
    ) -> Binding<Value> where Value: Equatable & Sendable {
        Binding(
            get: { preferences[keyPath: path] },
            set: { value in
                guard value != preferences[keyPath: path] else { return }
                send(change(value)) { $0[keyPath: path] = value }
            })
    }

    private func send(_ change: PreferenceChange, apply: @escaping (inout AccountPreferences) -> Void) {
        value.change(apply) { [tools, model] in
            let preferences = try await tools.update(change)
            NotificationCenter.default.post(name: .displaySettingsChanged, object: nil)
            if case .timelineLanguages = change { Task { await model.changed(.languages) } }
            return preferences
        }
    }

    // MARK: Writing

    @ViewBuilder private func writing(_ preferences: AccountPreferences) -> some View {
        Section("New Posts") {
            Picker("Default visibility", selection: visibility(preferences)) {
                ForEach(Self.visibilities(holding: preferences.visibility, singleUser: singleUser), id: \.self) {
                    Text($0.title).tag($0)
                }
            }
            LanguagePicker(
                title: "Post language", language: postLanguage(preferences).orEmpty, unset: "Use Device Settings")
            Toggle(
                "Require media descriptions",
                isOn: binding(\.requiresMediaDescription, of: preferences) { .requiresMediaDescription($0) })
        }
        ForEach(InteractionKind.allCases, id: \.self) { kind in
            let rule = preferences.rules[kind] ?? PostRule(automatic: .nobody)
            Section {
                Picker("Right Away", selection: audience(kind, rule)) {
                    ForEach(PostRule.Audience.allCases, id: \.self) { Text($0.settingsTitle).tag($0) }
                }
                if !rule.wider.isEmpty {
                    Picker("With Approval", selection: approval(kind, rule)) {
                        Text("Nobody Else").tag(nil as PostRule.Audience?)
                        ForEach(rule.wider, id: \.self) { Text($0.settingsTitle).tag(Optional($0)) }
                    }
                }
            } header: {
                Text(kind.question)
            } footer: {
                if kind == InteractionKind.allCases.last {
                    Text("When approval is required, you decide whether to accept each request.")
                }
            }
        }
    }

    private var singleUser: Bool { model.account.postingDefaults?.singleUser == true }

    /// The audiences to choose the default from, while the server holds `current`. Direct is no default it takes, but is
    /// shown when it is what it holds. On a server of one person nobody else is local.
    static func visibilities(holding current: PostVisibility, singleUser: Bool) -> [PostVisibility] {
        PostVisibility.allCases.filter {
            switch $0 {
            case .direct: current == .direct
            case .local: !singleUser
            default: true
            }
        }
    }

    /// The default as new posts take it: for followers where the server of one person still holds local.
    private func visibility(_ preferences: AccountPreferences) -> Binding<PostVisibility> {
        let held = binding(\.visibility, of: preferences) { .visibility($0) }
        let shown = PostingDefaults(visibility: preferences.visibility, singleUser: singleUser).visibility
        return Binding(get: { shown }, set: { held.wrappedValue = $0 })
    }

    private func postLanguage(_ preferences: AccountPreferences) -> Binding<String?> {
        Binding(
            get: { LanguageNames.chosen(preferences.postLanguage) },
            set: { tag in
                let tag = tag ?? LanguageNames.undetermined
                guard tag != preferences.postLanguage else { return }
                send(.postLanguage(tag)) { $0.postLanguage = tag }
            })
    }

    private func audience(_ kind: InteractionKind, _ rule: PostRule) -> Binding<PostRule.Audience> {
        Binding(get: { rule.automatic }, set: { set(rule.allowing($0), for: kind, from: rule) })
    }

    private func approval(_ kind: InteractionKind, _ rule: PostRule) -> Binding<PostRule.Audience?> {
        Binding(
            get: { rule.manual },
            set: { set(PostRule(automatic: rule.automatic, manual: $0), for: kind, from: rule) })
    }

    private func set(_ rule: PostRule, for kind: InteractionKind, from old: PostRule) {
        guard rule != old else { return }
        send(.rule(kind, rule)) { $0.rules[kind] = rule }
    }

    // MARK: Reading

    @ViewBuilder private func reading(_ preferences: AccountPreferences) -> some View {
        Section("Timeline") {
            NavigationLink {
                LanguageSelection(
                    selection: binding(\.timelineLanguages, of: preferences) { .timelineLanguages($0) })
            } label: {
                LabeledContent("Timeline languages") {
                    if preferences.timelineLanguages.isEmpty {
                        Text("All Languages")
                    } else {
                        Text(
                            verbatim: preferences.timelineLanguages.map { LanguageNames.name(of: $0, in: locale) }
                                .formatted(.list(type: .and, width: .narrow).locale(locale)))
                    }
                }
            }
            Toggle("Show new posts automatically", isOn: binding(\.autoInsert, of: preferences) { .autoInsert($0) })
            Picker("Link previews", selection: binding(\.smallCards, of: preferences) { .smallCards($0) }) {
                Text("Large").tag(false)
                Text("Small").tag(true)
            }
        }
    }

    // MARK: Language and region

    @ViewBuilder private func language(_ preferences: AccountPreferences) -> some View {
        Section("Language and Time Zone") {
            NavigationLink {
                TimeZonePicker(selection: binding(\.timeZone, of: preferences) { .timeZone($0) })
            } label: {
                LabeledContent("Time zone") {
                    if let zone = preferences.timeZone {
                        Text(verbatim: ZoneChoice.city(of: zone, in: locale))
                    } else {
                        Text("Use Device Settings")
                    }
                }
            }
            LanguagePicker(
                title: "Web display language",
                language: binding(\.locale, of: preferences) { .locale($0) }.orEmpty, unset: "Use Device Settings")
        }
    }
}

extension InteractionKind {
    fileprivate var question: LocalizedStringKey {
        switch self {
        case .reply: "Who Can Reply"
        case .announce: "Who Can Boost"
        case .quote: "Who Can Quote"
        }
    }
}

extension PostRule.Audience {
    /// In the settings the rule is about every new post, not about one.
    fileprivate var settingsTitle: LocalizedStringKey { self == .everyone ? "Everyone" : title }
}
