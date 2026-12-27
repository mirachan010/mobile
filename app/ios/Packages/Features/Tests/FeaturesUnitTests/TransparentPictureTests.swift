import Domain
import SwiftUI
import Testing
import UIKit

@testable import Features

/// What shows through the transparent parts of a picture: a plain fill, and nothing of its blurhash (#306).
@MainActor
struct TransparentPictureTests {
    private struct Post: View {
        let preview: URL
        let blurhash: String?
        let hidden: Bool
        @Namespace private var previews

        var body: some View {
            MediaGrid(
                media: [
                    MediaAttachment(
                        id: "1", kind: .image, description: nil, preview: preview, blurhash: blurhash, aspectRatio: 2)
                ],
                omittedCount: 0, isHidden: hidden, canHide: false, toggle: {}, open: { _ in }, previews: previews)
        }
    }

    /// A post 400 points wide on the screen, whose colors can be read.
    private final class Screen {
        private let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 400, height: 200))
        private let host: UIHostingController<AnyView>

        init(_ post: Post) {
            host = UIHostingController(rootView: Self.view(post))
            host.safeAreaRegions = []
            window.rootViewController = host
            window.isHidden = false
        }

        private static func view(_ post: Post) -> AnyView {
            AnyView(post.frame(width: 400, height: 200).background(.white).environment(\.colorScheme, .light))
        }

        func show(_ post: Post) { host.rootView = Self.view(post) }

        /// The red, green and blue `x` points from the left, below the button.
        func color(_ x: Int) -> [UInt8] {
            window.layoutIfNeeded()
            var pixel = [UInt8](repeating: 0, count: 4)
            let context = CGContext(
                data: &pixel, width: 1, height: 1, bitsPerComponent: 8, bytesPerRow: 4,
                space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
            context.translateBy(x: -CGFloat(x), y: -180)
            window.layer.render(in: context)
            return Array(pixel.prefix(3))
        }

        func wait(_ condition: (Screen) -> Bool) async throws -> Bool {
            for _ in 0..<200 {
                if condition(self) { return true }
                try await Task.sleep(for: .milliseconds(50))
            }
            return false
        }
    }

    private let blurhash = "LEHV6nWB2yk8pyo0adR*.7kCMdnj"

    /// A picture whose left half is red and whose right half is transparent.
    private func picture() throws -> URL {
        let data = UIGraphicsImageRenderer(size: CGSize(width: 200, height: 100)).pngData {
            UIColor.red.setFill()
            $0.fill(CGRect(x: 0, y: 0, width: 100, height: 100))
        }
        let url = FileManager.default.temporaryDirectory.appending(path: "\(UUID().uuidString).png")
        try data.write(to: url)
        return url
    }

    private func isRed(_ color: [UInt8]) -> Bool { color[0] > 200 && color[1] < 80 && color[2] < 80 }

    @Test func theBlurhashShowsOnlyWhileThePictureIsHidden() async throws {
        let url = try picture()
        defer { try? FileManager.default.removeItem(at: url) }
        let plain = Screen(Post(preview: url, blurhash: nil, hidden: false))
        #expect(try await plain.wait { isRed($0.color(100)) })
        let fill = plain.color(300)

        let screen = Screen(Post(preview: url, blurhash: blurhash, hidden: true))
        // The fill of a blurhash that is not decoded yet is a gray too: wait for a color.
        #expect(try await screen.wait { isColored($0.color(300)) })
        let blurred = screen.color(300)
        screen.show(Post(preview: url, blurhash: blurhash, hidden: false))
        #expect(try await screen.wait { isRed($0.color(100)) })
        #expect(screen.color(300) == fill)
        screen.show(Post(preview: url, blurhash: blurhash, hidden: true))
        #expect(try await screen.wait { $0.color(300) == blurred })
        #expect(!isRed(screen.color(100)))
    }

    @Test func theBlurhashStaysWhenThePictureDoesNotLoad() async throws {
        let missing = FileManager.default.temporaryDirectory.appending(path: "\(UUID().uuidString).png")
        let screen = Screen(Post(preview: missing, blurhash: blurhash, hidden: false))
        #expect(try await screen.wait { isColored($0.color(300)) })
        try await Task.sleep(for: .milliseconds(200))
        #expect(isColored(screen.color(300)))
    }

    private func isColored(_ color: [UInt8]) -> Bool { Int(color.max()!) - Int(color.min()!) > 15 }
}
