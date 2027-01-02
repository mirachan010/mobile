import Foundation
import Testing
import UniformTypeIdentifiers

/// The text of a host reaches the post, however the host offers it.
@MainActor
struct SharedTextTests {
    private let text = "Words with a link https://example.org/ 花"
    private let plain = UTType.plainText.identifier

    @Test func readsAStringThatIsOfferedAsPlainText() async throws {
        let provider = NSItemProvider(item: text as NSString, typeIdentifier: plain)
        // What an extension gets from a host that shares a `String`. Reading it as an object fails.
        let object = await withCheckedContinuation { continuation in
            _ = provider.loadObject(ofClass: NSString.self) { @Sendable object, _ in
                continuation.resume(returning: object as? String)
            }
        }
        #expect(object == nil)
        #expect(try await provider.sharedText() == text)
    }

    @Test func readsTheObjectOfAHost() async throws {
        #expect(try await NSItemProvider(object: text as NSString).sharedText() == text)
    }

    @Test func readsDataAndStyledText() async throws {
        let data = NSItemProvider(item: Data(text.utf8) as NSData, typeIdentifier: UTType.utf8PlainText.identifier)
        #expect(try await data.sharedText() == text)
        let styled = NSItemProvider(item: NSAttributedString(string: text), typeIdentifier: plain)
        #expect(try await styled.sharedText() == text)
    }

    @Test func refusesWhatIsNoText() async {
        let provider = NSItemProvider(item: Data([0xFF, 0xFE, 0xFD]) as NSData, typeIdentifier: plain)
        await #expect(throws: ShareInput.Failure.unsupported) { try await provider.sharedText() }
    }
}
