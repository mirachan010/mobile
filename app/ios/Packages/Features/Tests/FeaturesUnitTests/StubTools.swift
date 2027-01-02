import Domain
import Foundation

@testable import Features

/// The settings of an account that hold the featured hashtags. What a test does not need fails.
@MainActor
final class StubTools: AccountTools {
    /// The lists of featured hashtags that were sent.
    var sentTags: [[String]] = []
    var failure: TimelineLoadError?

    @MainActor func setFeaturedTags(_ names: [String]) async throws -> [String] {
        sentTags.append(names)
        if let failure { throw failure }
        return names
    }

    private nonisolated func unused<Value>() throws -> Value { throw TimelineLoadError.invalidAnswer }

    func serverProfile() async throws -> ServerProfile { try unused() }
    func domainRestrictions(cursor: String?) async throws -> ItemsPage<DomainRestriction> { try unused() }
    func supporters(cursor: String?) async throws -> ItemsPage<Account> { try unused() }
    func preferences() async throws -> AccountPreferences { try unused() }
    func update(_ change: PreferenceChange) async throws -> AccountPreferences { try unused() }
    func notificationDelivery() async throws -> [NotificationDelivery] { try unused() }
    func deliver(_ kind: DeliveryKind, by channel: NotificationDelivery.Channel, enabled: Bool) async throws
        -> [NotificationDelivery]
    { try unused() }
    func notificationRules() async throws -> [NotificationSender: NotificationAction] { try unused() }
    func setRule(_ action: NotificationAction, for source: NotificationSender) async throws
        -> [NotificationSender: NotificationAction]
    { try unused() }
    func featuredTags() async throws -> [String] { try unused() }
    func badges() async throws -> [ProfileBadge] { try unused() }
    func setBadge(_ id: String, displayed: Bool) async throws -> ProfileBadge { try unused() }
    func isListedAsSupporter() async throws -> Bool { try unused() }
    func setListedAsSupporter(_ listed: Bool) async throws -> Bool { try unused() }
    func subscriptions(cursor: String?) async throws -> ItemsPage<Account> { try unused() }
    func mutedDomains(cursor: String?) async throws -> ItemsPage<MutedDomain> { try unused() }
    func muteDomain(_ domain: String) async throws -> MutedDomain { try unused() }
    func unmuteDomain(_ domain: String) async throws { try unused() as Void }
    func aliases() async throws -> [AccountAlias] { try unused() }
    func retention() async throws -> RetentionPolicy { try unused() }
    func emojiDirectory() async throws -> [ComposerEmoji] { try unused() }
    func ownEmojis(cursor: String?) async throws -> (quota: EmojiQuota, page: ItemsPage<OwnEmoji>) { try unused() }
    func updateEmoji(_ id: String, _ change: OwnEmojiChange) async throws -> OwnEmoji { try unused() }
    func deleteEmoji(_ id: String) async throws { try unused() as Void }
    func emojiRequests(cursor: String?) async throws -> ItemsPage<EmojiRequest> { try unused() }
    func withdrawEmojiRequest(_ id: String) async throws -> EmojiRequest { try unused() }
    func emojiImageLimit() async throws -> Int64? { try unused() }
    func submitEmoji(_ request: EmojiSubmission, data: Data, mime: String) async throws -> EmojiRequest {
        try unused()
    }
    func supporterStatus() async throws -> SupporterStatus { try unused() }
}
