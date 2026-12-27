import Domain
import Observation

/// What waits for a decision of the reader, as the list of notifications tells it.
@Observable
final class WaitingRequests {
    private(set) var follows = Set<String>()
    private(set) var interactions = Set<String>()
    private(set) var hasMoreFollows = false
    private(set) var hasMoreInteractions = false
    /// What was held back, and of how many accounts. No notification tells of it.
    private(set) var held: (accounts: Int64, notifications: Int64) = (0, 0)
    @ObservationIgnored private var revision = 0
    @ObservationIgnored private var heldRevision = 0

    /// Reads everything again. What cannot be read stays as it was.
    func load(from social: SocialModel) async {
        revision += 1
        let started = revision
        async let held: Void = loadHeld(from: social)
        if let page = try? await social.client.page(.followRequests, cursor: nil), !Task.isCancelled,
            started == revision
        {
            follows = Set(page.entries.map(\.id))
            hasMoreFollows = page.nextCursor != nil
        }
        if !Task.isCancelled, started == revision,
            let page = try? await social.client.requests(.interaction(nil), cursor: nil), !Task.isCancelled,
            started == revision
        {
            interactions = Set(page.items.map(\.id))
            hasMoreInteractions = page.cursor != nil
        }
        await held
    }

    /// Counts again what is held back whenever the stream says that it changed, or may have missed that.
    func follow(_ social: SocialModel) async {
        guard let feeds = social.feeds else { return }
        for await _ in await feeds.refreshes(for: .notificationRequests) { await loadHeld(from: social) }
    }

    private func loadHeld(from social: SocialModel) async {
        heldRevision += 1
        let started = heldRevision
        guard let summary = try? await social.client.notificationRequestSummary(), !Task.isCancelled,
            started == heldRevision
        else { return }
        held = summary
    }

    /// Whether `item` asks for something that the reader has not decided on yet.
    func isPending(_ item: NotificationItem) -> Bool {
        item.type == .followRequest
            ? follows.contains(item.account?.id ?? "") : interactions.contains(item.details.interactionID ?? "")
    }

    /// When the requests are read: as the reader comes to them, answers one, or a newer one is in the list. The newest
    /// notification of all may be about something else.
    struct Occasion: Equatable {
        let isOnScreen: Bool
        let answers: Int?
        let newest: String?

        init(isOnScreen: Bool, answers: Int?, items: [NotificationItem]) {
            self.isOnScreen = isOnScreen
            self.answers = answers
            newest = items.first { $0.requestAction != nil }?.id
        }
    }
}
