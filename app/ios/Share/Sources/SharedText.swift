import Foundation
import UniformTypeIdentifiers

extension NSItemProvider {
    /// The plain text that the host shares.
    ///
    /// A host that shares a `String` offers it as `public.plain-text`. `loadObject(ofClass:)` says that it can read that
    /// as an `NSString` and then fails to, so the item itself is loaded, which is any of these forms.
    @MainActor func sharedText() async throws -> String {
        try await withCheckedThrowingContinuation { continuation in
            loadItem(forTypeIdentifier: UTType.plainText.identifier) { @Sendable item, _ in
                let text: String? =
                    switch item {
                    case let text as String: text
                    case let text as NSAttributedString: text.string
                    case let data as Data: String(data: data, encoding: .utf8)
                    case let file as URL where file.isFileURL: try? String(contentsOf: file, encoding: .utf8)
                    default: nil
                    }
                if let text {
                    continuation.resume(returning: text)
                } else {
                    continuation.resume(throwing: ShareInput.Failure.unsupported)
                }
            }
        }
    }
}
