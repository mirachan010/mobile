import Domain
import Foundation
import SwiftUI
import Testing

@testable import Features

/// The lists and the rules of a text as they are drawn and read (#291).
@MainActor
struct ListTextTests {
    private func blocks(_ html: String) -> [ContentBlock] { PostContentParser.blocks(html: html, emojis: []) }

    private func spoken(_ html: String) -> [String] { blocks(html).map { ListLine(block: $0).spokenMark } }

    private func drawn(_ html: String, size: DynamicTypeSize = .large) throws -> CGImage {
        let view = PostContentView(blocks: blocks(html)).frame(width: 320).dynamicTypeSize(size)
        return try #require(ImageRenderer(content: view).cgImage)
    }

    private func pixels(_ html: String) throws -> Data { try #require(drawn(html).dataProvider?.data as Data?) }

    @Test func voiceOverReadsTheNumberAndTheLevelOfAnItem() {
        #expect(spoken("<ol start=\"9\"><li>a</li><li>b</li></ol>") == ["9.", "10."])
        #expect(spoken("<ul><li>a</li></ul>") == [""])
        #expect(
            spoken("<ul><li>a<ol><li>b<ul><li>c</li></ul></li></ol></li></ul>") == ["", "Level 2, 1.", "Level 3"])
        #expect(spoken("<ol><li><p>a</p><p>b</p></li></ol>") == ["1.", ""])
    }

    @Test func anItemStoredWithoutItsLevelIsABullet() {
        let line = ListLine(block: ContentBlock(kind: .listItem, runs: [ContentRun(content: .text("a"))]))
        #expect(line.spokenMark.isEmpty)
    }

    @Test func numbersLevelsAndRulesAreDrawn() throws {
        let bullet = try pixels("<ul><li>a</li></ul>")
        #expect(try pixels("<ul><li>a</li></ul>") == bullet)
        #expect(try pixels("<ol><li>a</li></ol>") != bullet)
        #expect(try pixels("<ol><li>a</li></ol>") != pixels("<ol start=\"2\"><li>a</li></ol>"))
        #expect(try pixels("<ul><li>a<ul><li>b</li></ul></li></ul>") != pixels("<ul><li>a</li><li>b</li></ul>"))
        #expect(try drawn("<p>a</p><hr><p>b</p>").height > drawn("<p>a</p><p>b</p>").height)
    }

    /// At the largest text size a deep item is no narrower than one at the level where the indent stops.
    @Test func aDeepListKeepsRoomForLargeText() throws {
        func list(_ depth: Int) -> String {
            String(repeating: "<ul><li>", count: depth) + "a few words" + String(repeating: "</li></ul>", count: depth)
        }
        #expect(try drawn(list(9), size: .accessibility5).height == drawn(list(4), size: .accessibility5).height)
    }
}
