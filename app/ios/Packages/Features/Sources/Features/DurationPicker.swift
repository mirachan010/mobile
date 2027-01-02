import Domain
import SwiftUI

/// A length of time: a menu of the usual ones, whose last item opens the days, hours and minutes under it.
struct DurationPicker: View {
    let title: LocalizedStringKey
    let choices: DurationChoices
    @Binding var minutes: Int
    /// Whether the days, hours and minutes show.
    @Binding var isCustom: Bool
    /// The lengths that cannot be chosen from the menu.
    var taken: Set<Int> = []

    private enum Choice: Hashable {
        case length(Int)
        case custom
    }

    private var choice: Binding<Choice> {
        Binding {
            .length(minutes)
        } set: { choice in
            switch choice {
            case .length(let value):
                minutes = value
                isCustom = false
            case .custom: isCustom = true
            }
        }
    }

    var body: some View {
        Picker(title, selection: choice) {
            ForEach(choices.offered(with: minutes, without: taken), id: \.self) { length in
                Text(verbatim: DurationChoices.name(of: length)).tag(Choice.length(length))
            }
            Divider()
            Text("Custom…").tag(Choice.custom)
        }
        if isCustom { DurationFields(choices: choices, minutes: $minutes) }
    }
}

/// The days, hours and minutes of a length, each in a row of its own. One that the setting does not take goes to the
/// nearest that it does.
private struct DurationFields: View {
    let choices: DurationChoices
    @Binding var minutes: Int

    var body: some View {
        part("Days", \.days, in: 0...choices.range.upperBound / 1440)
        part("Hours", \.hours, in: 0...23)
        part("Minutes", \.minutes, in: 0...59)
    }

    private func part(
        _ title: LocalizedStringKey, _ part: WritableKeyPath<DurationParts, Int>, in range: ClosedRange<Int>
    ) -> some View {
        let value = Binding {
            DurationParts(minutes: minutes)[keyPath: part]
        } set: { chosen in
            var parts = DurationParts(minutes: minutes)
            parts[keyPath: part] = chosen
            minutes = choices.nearest(to: parts.total)
        }
        return Picker(title, selection: value) {
            ForEach(range, id: \.self) { Text(verbatim: DurationParts.name(of: $0, part)).tag($0) }
        }
    }
}
