/// What stands in for the avatar of an account with this display name: its first letter or digit with the marks on it, in
/// upper case, or nothing when it has neither.
public func initial(of name: String) -> String {
    let first = name.first { character in
        character.unicodeScalars.contains { scalar in
            switch scalar.properties.generalCategory {
            case .uppercaseLetter, .lowercaseLetter, .titlecaseLetter, .modifierLetter, .otherLetter,
                .decimalNumber, .letterNumber, .otherNumber:
                true
            default: false
            }
        }
    }
    return first?.uppercased() ?? ""
}
