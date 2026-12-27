import Domain
import Foundation

/// What the event editor holds: a new event, or the changes to `base` as the server had it when the editor opened.
struct EventForm: Equatable {
    /// A date in the list, which keeps its identity while the ones before it are removed.
    nonisolated struct DateRow: Identifiable, Equatable {
        let id = UUID()
        var dates: EventTime
    }

    let base: EventInfo?
    var draft: EventDraft
    var dates: [DateRow]
    var polling = false
    var changingDate = false

    /// A new event is in the time zone `zone`.
    init(event: EventInfo? = nil, zone: TimeZone = .current, now: Date = .now) {
        base = event
        let proposed = EventTime(start: now.addingTimeInterval(86400))
        dates = [DateRow(dates: event?.dates ?? proposed)]
        draft = event?.settings ?? EventDraft(schedule: .fixed(proposed))
        if event == nil { draft.zone = zone.identifier }
    }

    /// The most people who can go, or nil for no limit.
    var limit: Int? {
        get { draft.capacity == 0 ? nil : draft.capacity }
        set { draft.capacity = newValue ?? 0 }
    }

    /// Puts the event in the time zone `zone`. The dates keep what their clocks show, but a start or an end that the
    /// event already has, and that was not changed, stays the moment it is.
    mutating func move(to zone: String) {
        let old = TimeZone(identifier: draft.zone) ?? .current
        draft.zone = zone
        guard let new = TimeZone(identifier: zone) else { return }
        let held = base.flatMap { $0.hasDate ? $0.dates : nil }
        for index in dates.indices {
            let row = dates[index].dates
            dates[index].dates = EventTime(
                start: row.start == held?.start ? row.start : row.start.onTheSameClock(from: old, to: new),
                end: row.end == held?.end ? row.end : row.end.onTheSameClock(from: old, to: new))
        }
    }

    var submission: EventDraft {
        var result = draft
        if base != nil && !changingDate {
            result.schedule = .unchanged
        } else if polling {
            result.schedule = .poll(dates.map(\.dates))
        } else if let first = dates.first {
            result.schedule = .fixed(first.dates)
        }
        return result
    }

    var isValid: Bool { submission.isValid(editing: base != nil) }

    var mutation: EventMutation? {
        base.map { .edit(submission, base: $0.settings, organizer: $0.organizerAccess) }
    }

    mutating func addDate() {
        dates.append(DateRow(dates: EventTime(start: (dates.last?.dates.start ?? .now).addingTimeInterval(86400))))
    }
}

extension Date {
    /// The moment when the clocks of `new` show what those of `old` show at this one.
    fileprivate func onTheSameClock(from old: TimeZone, to new: TimeZone) -> Date {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = old
        let parts = calendar.dateComponents([.year, .month, .day, .hour, .minute, .second, .nanosecond], from: self)
        calendar.timeZone = new
        return calendar.date(from: parts) ?? self
    }
}
