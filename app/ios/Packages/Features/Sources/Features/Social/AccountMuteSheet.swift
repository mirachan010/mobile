import Domain
import SwiftUI

/// The new settings of a mute that there is already, which start from those that are known.
struct MuteChange: Equatable {
    enum Duration: Hashable {
        case seconds(Int)
        /// The end that the mute has.
        case until(Date)
    }

    /// What is known of the mute, or nil when that is nothing.
    let current: MuteDetails?
    var hideNotifications: Bool
    /// Nil until the person chooses one, while the end of the mute is not known.
    var duration: Duration?

    init(_ current: MuteDetails?) {
        self.current = current
        hideNotifications = current?.hideNotifications ?? true
        duration = current.map { $0.expiresAt.map(Duration.until) ?? .seconds(0) }
    }

    /// What to ask the server for, or nil while nothing would change. It takes how long a mute lasts and not its end.
    func action(at now: Date = .now) -> RelationshipAction? {
        guard self != MuteChange(current), let duration else { return nil }
        let seconds =
            switch duration {
            case .seconds(let seconds): seconds
            // Zero would mute for good.
            case .until(let end): max(1, Int(end.timeIntervalSince(now).rounded(.up)))
            }
        return .mute(seconds: seconds, hideNotifications: hideNotifications)
    }
}

struct AccountMuteSheet: View {
    let handle: String
    let apply: (RelationshipAction) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var change: MuteChange
    private let isMuted: Bool

    private static let durations: [(title: LocalizedStringKey, seconds: Int)] = [
        ("Until I unmute", 0), ("1 hour", 3600), ("1 day", 86400), ("7 days", 604_800), ("30 days", 2_592_000),
    ]

    /// With `change`, the account is muted already.
    init(handle: String, change: MuteChange? = nil, apply: @escaping (RelationshipAction) -> Void) {
        self.handle = handle
        self.apply = apply
        isMuted = change != nil
        _change = State(initialValue: change ?? MuteChange(nil))
    }

    var body: some View {
        NavigationStack {
            AlignedList {
                Section {
                    Toggle("Also mute notifications", isOn: $change.hideNotifications)
                } header: {
                    Text(verbatim: handle).textCase(nil)
                }
                Section("Duration") {
                    if isMuted {
                        durations
                    } else {
                        ForEach(Self.durations, id: \.seconds) { option in
                            Button(option.title) {
                                finish(.mute(seconds: option.seconds, hideNotifications: change.hideNotifications))
                            }
                        }
                    }
                }
            }
            .navigationTitle(isMuted ? "Change Mute" : "Mute")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
                if isMuted {
                    ToolbarItem(placement: .confirmationAction) {
                        Button("Save") { if let action = change.action() { finish(action) } }
                            .disabled(change.action() == nil)
                    }
                }
            }
        }
    }

    private var durations: some View {
        Picker("Duration", selection: $change.duration) {
            if let end = change.current?.expiresAt {
                Text("Until \(end.formatted())").tag(Optional(MuteChange.Duration.until(end)))
            }
            ForEach(Self.durations, id: \.seconds) { option in
                Text(option.title).tag(Optional(MuteChange.Duration.seconds(option.seconds)))
            }
        }
        .pickerStyle(.inline)
        .labelsHidden()
    }

    private func finish(_ action: RelationshipAction) {
        dismiss()
        apply(action)
    }
}
