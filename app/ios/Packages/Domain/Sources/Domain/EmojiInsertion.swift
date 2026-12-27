import Foundation

/// How a picked emoji goes into a text. The server reads a shortcode only where no letter, digit or colon touches it;
/// shortcodes may touch each other.
public enum EmojiInsertion {
    /// `value` with the spaces it needs between `before` and `after`. An emoji of Unicode needs none.
    public static func spaced(_ value: String, after before: Substring, before after: Substring) -> String {
        guard value.wholeMatch(of: /:[A-Za-z0-9_]{2,}:/) != nil else { return value }
        let leading = before.last.map(blocks) == true && !endsWithShortcode(before)
        let trailing = after.first.map(blocks) == true && !startsWithShortcode(after)
        return (leading ? " " : "") + value + (trailing ? " " : "")
    }

    private static func blocks(_ character: Character) -> Bool {
        character == ":" || character.isLetter || character.isNumber
    }

    private static func endsWithShortcode(_ text: Substring) -> Bool {
        guard let run = text.firstMatch(of: /(?::[A-Za-z0-9_]{2,}:)+$/) else { return false }
        return text[..<run.range.lowerBound].last.map(blocks) != true
    }

    private static func startsWithShortcode(_ text: Substring) -> Bool {
        guard let run = text.prefixMatch(of: /(?::[A-Za-z0-9_]{2,}:)+/) else { return false }
        return text[run.range.upperBound...].first.map(blocks) != true
    }
}
