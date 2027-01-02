// The lengths of time that a person chooses for a poll or a reminder: the usual ones, and any other that the API takes.
import Foundation

/// The lengths of time, in minutes, that a setting takes.
public struct DurationChoices: Sendable, Equatable {
    /// The ones to offer without more steps.
    public let usual: [Int]
    public let range: ClosedRange<Int>

    /// How long a poll takes votes.
    public static let poll = DurationChoices(usual: [5, 60, 1440, 10080, 43200], range: 5...43200)
    /// How long before the start of an event a reminder comes.
    public static let reminder = DurationChoices(usual: [5, 15, 30, 60, 180, 1440, 10080], range: 5...10080)

    /// The choices of a list where `current` is chosen, which is one of them even when it is not a usual one. Those in
    /// `taken` are left out.
    public func offered(with current: Int?, without taken: Set<Int> = []) -> [Int] {
        let known = current.map { [$0] } ?? []
        return Set(usual).subtracting(taken).union(known).sorted()
    }

    /// The nearest length that the setting takes.
    public func nearest(to minutes: Int) -> Int { min(range.upperBound, max(range.lowerBound, minutes)) }

    /// A length such as "1 day, 3 hours", with every unit it has. A whole number of weeks is named in weeks.
    public static func name(of minutes: Int) -> String {
        let units: Set<Duration.UnitsFormatStyle.Unit> =
            minutes > 0 && minutes.isMultiple(of: 10080) ? [.weeks] : [.days, .hours, .minutes]
        return Duration.seconds(minutes * 60).formatted(.units(allowed: units, width: .wide))
    }
}

/// A length of time as it is set: in days, hours and minutes.
public struct DurationParts: Sendable, Equatable {
    public var days: Int
    public var hours: Int
    public var minutes: Int

    public init(minutes total: Int) {
        days = total / 1440
        hours = total % 1440 / 60
        minutes = total % 60
    }

    public var total: Int { days * 1440 + hours * 60 + minutes }

    /// One part by its number and its unit, such as "0 hours".
    public static func name(of count: Int, _ part: WritableKeyPath<DurationParts, Int>) -> String {
        var length = DurationParts(minutes: 0)
        length[keyPath: part] = count
        let unit: Duration.UnitsFormatStyle.Unit =
            switch part {
            case \.days: .days
            case \.hours: .hours
            default: .minutes
            }
        return Duration.seconds(length.total * 60)
            .formatted(.units(allowed: [unit], width: .wide, zeroValueUnits: .show(length: 1)))
    }
}
