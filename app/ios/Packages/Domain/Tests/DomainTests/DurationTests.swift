import Domain
import Foundation
import Testing

/// How long a poll takes votes, and how long before an event a reminder comes (#357).
struct DurationTests {
    /// The limits of `PollInput` and `EventReminders` in the API document.
    @Test func theLimitsAreThoseOfTheAPI() {
        #expect(DurationChoices.poll.range == 5...43200)
        #expect(DurationChoices.reminder.range == 5...10080)
        for choices in [DurationChoices.poll, .reminder] {
            #expect(!choices.usual.isEmpty && choices.usual == choices.usual.sorted())
            #expect(choices.usual.allSatisfy(choices.range.contains))
            #expect(choices.nearest(to: 0) == choices.range.lowerBound)
            #expect(choices.nearest(to: 97) == 97)
            #expect(choices.nearest(to: .max) == choices.range.upperBound)
        }
    }

    @Test func aTimeThatIsNotUsualIsOfferedOnceWhileItIsChosen() {
        let poll = DurationChoices.poll
        #expect(poll.offered(with: nil) == poll.usual)
        #expect(poll.offered(with: 60) == poll.usual)
        #expect(poll.offered(with: 97) == (poll.usual + [97]).sorted())
    }

    @Test func aTimeThatAnotherReminderHasIsNotOffered() {
        let reminder = DurationChoices.reminder
        #expect(reminder.offered(with: 15, without: [60, 97]) == reminder.usual.filter { $0 != 60 })
    }

    @Test(arguments: [5, 60, 97, 1440, 1620, 10080, 43200])
    func aTimeIsSetInDaysHoursAndMinutes(_ minutes: Int) {
        let parts = DurationParts(minutes: minutes)
        #expect(parts.total == minutes)
        #expect((0..<24).contains(parts.hours) && (0..<60).contains(parts.minutes))
    }

    /// Two times with one name could not be told apart in the list.
    @Test func everyTimeHasItsOwnName() {
        let times = Set(
            DurationChoices.poll.usual + DurationChoices.reminder.usual + [6, 61, 97, 1441, 1500, 1620, 11520])
        #expect(Set(times.map(DurationChoices.name(of:))).count == times.count)
        for part in [\DurationParts.days, \.hours, \.minutes] {
            #expect(DurationParts.name(of: 1, part) != DurationParts.name(of: 2, part))
        }
    }

    @Test func aPollTakesAnyMinuteWithinTheLimits() {
        var poll = DraftPollSettings()
        poll.options = ["Tea", "Coffee"]
        for minutes in [5, 97, 43200] {
            poll.minutes = minutes
            #expect(poll.minutes == minutes && poll.expiresIn == minutes * 60 && poll.isValid)
        }
        poll.minutes = 4
        #expect(poll.minutes == 5)
        poll.minutes = 43201
        #expect(poll.minutes == 43200)
    }
}
