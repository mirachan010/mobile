import Domain
import Testing

/// What stands in for a missing avatar (#344).
struct InitialTests {
    @Test(arguments: [
        ("taro", "T"),
        ("  (élan)", "É"),
        ("🍣 sushi", "S"),
        ("山田", "山"),
        ("か\u{3099}く", "か\u{3099}"),
        ("7th", "7"),
        (":blobcat:", "B"),
        ("🍣", ""),
        ("", ""),
    ])
    func theInitialIsTheFirstLetterOrDigitOfTheName(name: String, expected: String) {
        #expect(initial(of: name) == expected)
    }
}
