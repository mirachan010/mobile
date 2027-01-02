import Foundation

extension TimeZone {
    /// The name of a zone other than the device's, which is the one people expect; nil for that one.
    public func nameWhenForeign(device: TimeZone = .current) -> String? {
        // UTC has two names, and which one a system gives its own zone differs.
        let utc = ["UTC", "GMT"]
        guard identifier != device.identifier, !(utc.contains(identifier) && utc.contains(device.identifier))
        else { return nil }
        return localizedName(for: .generic, locale: .current) ?? identifier
    }
}
