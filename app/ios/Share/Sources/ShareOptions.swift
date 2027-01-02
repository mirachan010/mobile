import Domain
import SwiftUI

// The options of the composer in the share sheet. The extension links none of the screens of the app (ADR-0007 §1): the
// rules come from Domain. They open as further screens, since nothing modal goes over an extension.

struct SharePoll: View {
    @Binding var poll: DraftPollSettings?
    @State private var choosingTime = false
    @FocusState private var writing: Bool

    /// The poll, which may be removed while its fields have the keyboard.
    private func settings(_ last: DraftPollSettings) -> Binding<DraftPollSettings> {
        Binding(get: { poll ?? last }, set: { if poll != nil { poll = $0 } })
    }

    var body: some View {
        Section("Poll") {
            if let poll {
                let value = settings(poll)
                ForEach(poll.options.indices, id: \.self) { index in
                    TextField("Choice \(index + 1)", text: option(index, of: value)).focused($writing)
                }
                if poll.options.count < 4 {
                    Button("Add Choice", systemImage: "plus") { value.wrappedValue.options.append("") }
                }
                if poll.options.count > 2 {
                    Button("Remove Last Choice") { value.wrappedValue.options.removeLast() }
                }
                ShareDuration(choices: .poll, minutes: value.minutes, isCustom: $choosingTime)
                    // The keyboard would cover the rows that come.
                    .onChange(of: choosingTime) { if choosingTime { writing = false } }
                Toggle("Allow Multiple Choices", isOn: value.multiple)
                Toggle("Hide Results Until Closed", isOn: value.hideTotals)
                if !poll.isValid {
                    Text("Enter two to four distinct choices up to 50 characters each.").foregroundStyle(.secondary)
                }
                Button("Remove Poll", role: .destructive) { self.poll = nil }
            } else {
                Button("Add Poll", systemImage: "chart.bar") { poll = DraftPollSettings() }
            }
        }
    }

    private func option(_ index: Int, of value: Binding<DraftPollSettings>) -> Binding<String> {
        Binding {
            let options = value.wrappedValue.options
            return options.indices.contains(index) ? options[index] : ""
        } set: { text in
            if value.wrappedValue.options.indices.contains(index) { value.wrappedValue.options[index] = text }
        }
    }
}

/// How long the poll takes votes: a menu of the usual times, whose last item opens the days, hours and minutes.
private struct ShareDuration: View {
    let choices: DurationChoices
    @Binding var minutes: Int
    @Binding var isCustom: Bool

    private var choice: Binding<Int?> {
        Binding {
            minutes
        } set: { length in
            if let length { minutes = length }
            isCustom = length == nil
        }
    }

    var body: some View {
        Picker("Duration", selection: choice) {
            ForEach(choices.offered(with: minutes), id: \.self) { length in
                Text(verbatim: DurationChoices.name(of: length)).tag(Optional(length))
            }
            Divider()
            Text("Custom…").tag(nil as Int?)
        }
        if isCustom {
            part("Days", \.days, in: 0...choices.range.upperBound / 1440)
            part("Hours", \.hours, in: 0...23)
            part("Minutes", \.minutes, in: 0...59)
        }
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

struct ShareSchedule: View {
    @Binding var date: Date?
    let limits: PostingDefaults
    @Environment(\.timeZone) private var timeZone

    var body: some View {
        Section {
            Toggle(
                "Schedule Post",
                isOn: Binding(get: { date != nil }, set: { date = $0 ? limits.proposedSchedule(at: .now) : nil }))
            if let date {
                if let zone = timeZone.nameWhenForeign() { LabeledContent("Time Zone", value: zone) }
                DatePicker(
                    "Publish At", selection: Binding(get: { self.date ?? date }, set: { self.date = $0 }),
                    in: limits.scheduleRange(at: .now))
                if !limits.canSchedule(date, at: .now) {
                    Text("Choose another time within the server scheduling window.").foregroundStyle(.orange)
                }
            }
        }
    }
}

/// Who may reply to, boost and quote the post.
struct ShareInteractions: View {
    @Binding var draft: PostDraft

    var body: some View {
        Form {
            ForEach(draft.ruledInteractions, id: \.self) { setting($0) }
            Text("Mentioned accounts can always reply. Visibility still limits who can see the post.")
        }
        .navigationTitle("Interaction Settings")
        .navigationBarTitleDisplayMode(.inline)
    }

    private func setting(_ kind: InteractionKind) -> some View {
        Section(title(of: kind)) {
            if let rule = draft.rules[kind.rawValue] {
                Picker(
                    "Automatic",
                    selection: Binding(get: { rule.automatic }, set: { draft.setRule(rule.allowing($0), for: kind) })
                ) {
                    ForEach(PostRule.Audience.allCases, id: \.self) { Text(name(of: $0)).tag($0) }
                }
                if !rule.wider.isEmpty {
                    Picker(
                        "With Approval",
                        selection: Binding(
                            get: { rule.manual },
                            set: { draft.setRule(PostRule(automatic: rule.automatic, manual: $0), for: kind) })
                    ) {
                        Text("Nobody Else").tag(nil as PostRule.Audience?)
                        ForEach(rule.wider, id: \.self) { Text(name(of: $0)).tag(Optional($0)) }
                    }
                }
                Button("Use Account Default") { draft.setRule(nil, for: kind) }
            } else {
                Button("Customize Account Default") { draft.setRule(PostRule(automatic: .everyone), for: kind) }
            }
        }
    }

    private func title(of kind: InteractionKind) -> LocalizedStringKey {
        switch kind {
        case .reply: "Replies"
        case .announce: "Boosts"
        case .quote: "Quotes"
        }
    }

    private func name(of audience: PostRule.Audience) -> LocalizedStringKey {
        switch audience {
        case .nobody: "Only me"
        case .mentioned: "Mentioned accounts"
        case .followers: "Followers and mentions"
        case .everyone: "Everyone who can see this post"
        }
    }
}

/// Sets the point of a picture that stays visible where a timeline crops it: drag or tap on the picture itself.
/// VoiceOver moves the point with its actions.
struct ShareFocalPoint: View {
    let picture: Data?
    @Binding var point: AttachmentFocus?
    @State private var image: UIImage?
    @ScaledMetric private var marker: CGFloat = 44

    private var focus: AttachmentFocus { point ?? AttachmentFocus() }

    var body: some View {
        ScrollView {
            VStack(spacing: 20) {
                if let image {
                    whole(image)
                    VStack(spacing: 8) {
                        Text("In timelines").font(.footnote).foregroundStyle(.secondary)
                        crop(image)
                    }
                } else if picture == nil {
                    ContentUnavailableView("No Preview", systemImage: "photo")
                }
            }
            .padding()
            .frame(maxWidth: .infinity)
        }
        .navigationTitle("Focal Point")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar { Button("Reset") { point = nil }.disabled(point == nil) }
        .onAppear { image = picture.flatMap(UIImage.init) }
    }

    private func whole(_ image: UIImage) -> some View {
        Image(uiImage: image)
            .resizable()
            .scaledToFit()
            .overlay {
                GeometryReader { area in
                    Circle()
                        .strokeBorder(.white, lineWidth: 3)
                        .shadow(radius: 3)
                        .frame(width: marker, height: marker)
                        .position(x: (focus.x + 1) / 2 * area.size.width, y: (1 - focus.y) / 2 * area.size.height)
                    Color.clear
                        .contentShape(Rectangle())
                        .gesture(
                            DragGesture(minimumDistance: 0).onChanged {
                                point = AttachmentFocus(at: $0.location, in: area.size) ?? point
                            })
                }
                // Left and right are those of the picture, in every language.
                .environment(\.layoutDirection, .leftToRight)
            }
            .frame(maxHeight: 420)
            .accessibilityElement()
            .accessibilityLabel("Focal Point")
            .accessibilityValue(
                Text(
                    "\(Text((focus.x + 1) / 2, format: .percent.precision(.fractionLength(0)))) from the left, \(Text((1 - focus.y) / 2, format: .percent.precision(.fractionLength(0)))) from the top"
                )
            )
            .accessibilityAction(named: "Move Left") { nudge(x: -0.1, y: 0) }
            .accessibilityAction(named: "Move Right") { nudge(x: 0.1, y: 0) }
            .accessibilityAction(named: "Move Up") { nudge(x: 0, y: 0.1) }
            .accessibilityAction(named: "Move Down") { nudge(x: 0, y: -0.1) }
    }

    /// The square of a post with several pictures, cut around the point.
    private func crop(_ image: UIImage) -> some View {
        let side: CGFloat = 160
        let scale = side / max(1, min(image.size.width, image.size.height))
        let size = CGSize(width: image.size.width * scale, height: image.size.height * scale)
        return Image(uiImage: image)
            .resizable()
            .frame(width: size.width, height: size.height)
            .offset(
                x: FocalCrop.offset(length: size.width, window: side, focus: focus.x),
                y: FocalCrop.offset(length: size.height, window: side, focus: -focus.y)
            )
            .frame(width: side, height: side)
            .clipShape(RoundedRectangle(cornerRadius: 12))
            .accessibilityHidden(true)
    }

    private func nudge(x: Double, y: Double) { point = AttachmentFocus(x: focus.x + x, y: focus.y + y) }
}
