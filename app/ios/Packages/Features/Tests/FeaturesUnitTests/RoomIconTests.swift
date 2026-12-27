import Domain
import Testing

@testable import Features

@MainActor struct RoomIconTests {
    @Test func anEmojiOfTheServerIsKeptAsTheServerNamesIt() {
        var options = RoomOptions()
        options.choose(icon: ":cat_2:")
        #expect(options.icon == "cat_2")
        #expect(options.iconCode == ":cat_2:")
    }

    @Test func onlyANewRoomGoesWithoutAMaximum() {
        #expect(RoomEditor.fits(capacity: nil, creating: true))
        #expect(!RoomEditor.fits(capacity: nil, creating: false))
        #expect(RoomEditor.fits(capacity: 2, creating: false))
        #expect(!RoomEditor.fits(capacity: 1, creating: true))
    }

    @Test func aUnicodeEmojiStaysAsItIs() {
        var options = RoomOptions()
        #expect(options.iconCode.isEmpty)
        for emoji in ["🎧", "❤️", "👍🏽"] {
            options.choose(icon: emoji)
            #expect(options.icon == emoji)
            #expect(options.iconCode == emoji)
        }
    }
}
