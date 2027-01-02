import Domain
import SwiftUI

struct PollEditor: View {
    @Binding var poll: DraftPollSettings?
    @State private var choosingTime = false
    @FocusState private var writing: Bool

    var body: some View {
        Section("Poll") {
            if let value = Binding(lasting: $poll) {
                ForEach(Array(value.wrappedValue.options.enumerated()), id: \.offset) { index, option in
                    TextField("Choice \(index + 1)", text: value.options.lasting(at: index, option))
                        .focused($writing)
                }
                if value.wrappedValue.options.count < 4 {
                    Button("Add Choice", systemImage: "plus") { value.wrappedValue.options.append("") }
                }
                if value.wrappedValue.options.count > 2 {
                    Button("Remove Last Choice") { value.wrappedValue.options.removeLast() }
                }
                DurationPicker(
                    title: "Duration", choices: .poll, minutes: value.minutes, isCustom: $choosingTime
                )
                // The keyboard would cover the rows that come.
                .onChange(of: choosingTime) { if choosingTime { writing = false } }
                Toggle("Allow Multiple Choices", isOn: value.multiple)
                Toggle("Hide Results Until Closed", isOn: value.hideTotals)
                if !value.wrappedValue.isValid {
                    Text("Enter two to four distinct choices up to 50 characters each.").foregroundStyle(.secondary)
                }
                Button("Remove Poll", role: .destructive) { poll = nil }
            } else {
                Button("Add Poll", systemImage: "chart.bar") { poll = DraftPollSettings() }
            }
        }
    }
}
