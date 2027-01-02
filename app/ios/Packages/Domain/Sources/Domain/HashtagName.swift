import Foundation

/// The name of a hashtag as the server takes one.
public enum HashtagName {
    private static let maxLength = 256

    /// The name in `text`, typed with or without its sign, or nil when it is none: letters, marks, digits and
    /// underscores, with at least one letter or mark.
    public static func typed(_ text: String) -> String? {
        let name = text.trimmingCharacters(in: .whitespacesAndNewlines).trimmingPrefix { $0 == "#" || $0 == "＃" }
        let scalars = folded(String(name)).unicodeScalars
        guard name.unicodeScalars.count <= maxLength, scalars.contains(where: isLetter),
            scalars.allSatisfy({ isLetter($0) || $0.properties.generalCategory == .decimalNumber || $0 == "_" })
        else { return nil }
        return String(name)
    }

    /// What the server compares names by.
    public static func folded(_ name: String) -> String {
        name.precomposedStringWithCompatibilityMapping.lowercased()
    }

    private static func isLetter(_ scalar: Unicode.Scalar) -> Bool {
        switch scalar.properties.generalCategory {
        case .uppercaseLetter, .lowercaseLetter, .titlecaseLetter, .modifierLetter, .otherLetter, .nonspacingMark,
            .spacingMark, .enclosingMark:
            true
        default: false
        }
    }
}
