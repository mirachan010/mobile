import Domain
import SwiftUI

struct EventRemindersScreen: View {
    let client: any EventService
    @Environment(\.dismiss) private var dismiss
    @State private var original: EventReminders?
    @State private var settings = EventReminders()
    @State private var loading = false
    @State private var asking = false
    @State private var failure: String?
    /// The row whose time is set in days, hours and minutes.
    @State private var choosingTime: Int?

    private var loaded: Bool { original != nil }
    private var changed: Bool { original.map { $0 != settings } ?? false }

    var body: some View {
        NavigationStack {
            AlignedForm {
                if loaded { fields.disabled(loading) }
                if loading { ProgressView() }
                if let failure { SocialFailure(message: failure) { Task { await update(save: loaded) } } }
            }
            .navigationTitle("Event Reminders")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { if changed { asking = true } else { dismiss() } }.disabled(changed && loading)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") { Task { await update(save: true) } }
                        .disabled(!changed || loading || !settings.isValid)
                }
            }
            .discardGuard(changed: changed, sending: changed && loading, asking: $asking) { dismiss() }
            .task { await update(save: false) }
        }
    }

    private var fields: some View {
        Section {
            Toggle("Use Defaults", isOn: $settings.defaults)
            if settings.defaults {
                Text("One day and one hour before each event.")
            } else {
                // A row is known by its place: its time changes while the person chooses it.
                ForEach(Array(settings.minutes.enumerated()), id: \.offset) { index, minutes in
                    DurationPicker(
                        title: "Before the Start", choices: .reminder,
                        minutes: $settings.minutes.lasting(at: index, minutes),
                        isCustom: Binding(
                            get: { choosingTime == index }, set: { choosingTime = $0 ? index : nil }),
                        taken: Set(settings.minutes).subtracting([minutes]))
                }
                .onDelete {
                    choosingTime = nil
                    settings.minutes.remove(atOffsets: $0)
                }
                if Set(settings.minutes).count < settings.minutes.count {
                    Text("Choose a different time for each reminder.").foregroundStyle(.secondary)
                }
                if let next = settings.next {
                    Button("Add Reminder", systemImage: "plus") { settings.minutes.append(next) }
                }
                if !settings.minutes.isEmpty {
                    Button("Turn Off Reminders", role: .destructive) { settings.minutes = [] }
                }
            }
        } footer: {
            Text("For events you answer Going or Maybe. Choose up to three times, or none to turn reminders off.")
        }
    }

    private func update(save: Bool) async {
        guard !loading else { return }
        loading = true
        failure = nil
        defer { loading = false }
        do {
            let value = try await client.reminders(save ? settings : nil)
            original = value
            settings = value
            if save { dismiss() }
        } catch { if !Task.isCancelled { failure = socialError(error) } }
    }
}

extension EventReminders {
    /// The time of one more reminder, or nil when there can be none.
    var next: Int? {
        guard !defaults, minutes.count < 3 else { return nil }
        return DurationChoices.reminder.offered(with: nil, without: Set(minutes)).first
    }
}
