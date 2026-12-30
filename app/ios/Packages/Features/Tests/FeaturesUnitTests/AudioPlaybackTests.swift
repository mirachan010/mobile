import Domain
import Foundation
import SwiftUI
import Testing
import UIKit

@testable import Features

/// An audio file plays in its post (#319), one at a time, for as long as its post is on the screen.
@MainActor
struct AudioPlaybackTests {
    private let audio = AudioPlayback { true }
    private let post = UUID()

    /// Writes ten silent seconds.
    private func file() throws -> URL {
        let rate: UInt32 = 8000
        let size = rate * 10
        func bytes<T: FixedWidthInteger>(_ value: T) -> Data { withUnsafeBytes(of: value.littleEndian) { Data($0) } }
        var data = Data("RIFF".utf8) + bytes(36 + size) + Data("WAVEfmt ".utf8) + bytes(UInt32(16))
        data += bytes(UInt16(1)) + bytes(UInt16(1)) + bytes(rate) + bytes(rate) + bytes(UInt16(1)) + bytes(UInt16(8))
        data += Data("data".utf8) + bytes(size) + Data(repeating: 128, count: Int(size))
        let url = URL.temporaryDirectory.appending(path: "\(UUID()).wav")
        try data.write(to: url)
        return url
    }

    /// Gives the player, which answers in its own time, five seconds.
    private func soon(_ condition: () -> Bool) async throws -> Bool {
        for _ in 0..<500 where !condition() { try await Task.sleep(for: .milliseconds(10)) }
        return condition()
    }

    @Test func aTapPlaysAndTheNextPauses() throws {
        let url = try file()
        audio.toggle(url, for: post)
        #expect(audio.isPlaying && audio.url == url)
        audio.toggle(url, for: post)
        #expect(!audio.isPlaying && audio.url == url)
    }

    @Test func anotherOneTakesThePlaceOfTheFirst() throws {
        let (first, second) = (try file(), try file())
        audio.toggle(first, for: post)
        audio.toggle(second, for: UUID())
        #expect(audio.isPlaying && audio.url == second)
        audio.leave(first, of: post)
        #expect(audio.isPlaying)
    }

    @Test func onlyThePostItWasStartedFromStopsItAndItsPlaceIsKept() async throws {
        let url = try file()
        audio.toggle(url, for: post)
        try #require(try await soon { audio.duration != nil && !audio.isWaiting })
        #expect(abs((audio.duration ?? 0) - 10) < 0.1)
        audio.seek(to: 4)
        audio.leave(url, of: UUID())
        #expect(audio.isPlaying)
        audio.leave(url, of: post)
        #expect(!audio.isPlaying)
        #expect(audio.position(of: url) >= 4)
        #expect(audio.position(of: try file()) == 0)
    }

    @Test func aFileThatDoesNotPlaySaysSoAndIsTriedAgain() async throws {
        let url = URL.temporaryDirectory.appending(path: "\(UUID()).wav")
        audio.toggle(url, for: post)
        try #require(try await soon { audio.didFail })
        #expect(!audio.isPlaying)
        try FileManager.default.moveItem(at: try file(), to: url)
        audio.toggle(url, for: post)
        #expect(!audio.didFail && audio.isPlaying)
    }

    private struct Media: View {
        let hidden: Bool
        @Namespace private var previews

        var body: some View {
            MediaGrid(
                media: [
                    MediaAttachment(
                        id: "1", kind: .audio, description: nil, preview: nil, blurhash: nil,
                        url: URL(string: "https://my.example/1.mp3"))
                ],
                omittedCount: 0, isHidden: hidden, canHide: false, toggle: {}, open: { _ in }, previews: previews)
        }
    }

    @Test func audioIsAPlayerInThePostUnlessItIsHidden() {
        func height(hidden: Bool) -> CGFloat {
            UIHostingController(rootView: Media(hidden: hidden).environment(\.audioPlayback, audio))
                .sizeThatFits(in: CGSize(width: 400, height: CGFloat.greatestFiniteMagnitude)).height
        }
        #expect(height(hidden: false) < 120)
        #expect(abs(height(hidden: true) - 225) < 1)
    }

    @Test func aTimeReadsInMinutesAndHours() {
        #expect(AudioCard.time(65.9) == Duration.seconds(65).formatted(.time(pattern: .minuteSecond)))
        #expect(AudioCard.time(3700) == Duration.seconds(3700).formatted(.time(pattern: .hourMinuteSecond)))
    }
}
