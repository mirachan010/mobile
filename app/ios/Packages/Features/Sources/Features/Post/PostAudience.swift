import Domain
import SwiftUI

/// Who sees a post, as the icon beside its time says it. The board of an event decides who sees the posts on it.
enum PostAudience: Hashable {
    case board
    case visibility(PostVisibility)

    /// The audience of `post`, or nil when the app cannot tell who sees it.
    init?(_ post: Post) {
        if post.eventID != nil {
            self = .board
        } else if let visibility = post.knownVisibility {
            self = .visibility(visibility)
        } else {
            return nil
        }
    }

    var symbol: String {
        switch self {
        case .board: "calendar"
        case .visibility(let visibility): visibility.symbol
        }
    }

    var title: LocalizedStringKey {
        switch self {
        case .board: "Event Board"
        case .visibility(let visibility): visibility.title
        }
    }
}

extension PostVisibility {
    var symbol: String {
        switch self {
        case .public: "globe"
        case .local: "building.2"
        case .unlisted: "moon"
        case .private: "lock"
        // The letter of the direct messages in the navigation.
        case .direct: "envelope"
        }
    }

    var title: LocalizedStringKey {
        switch self {
        case .public: "Public"
        case .local: "visibility.local"
        case .unlisted: "Unlisted"
        case .private: "visibility.private"
        case .direct: "Direct"
        }
    }
}

/// The icon of an audience, which VoiceOver reads as its name.
struct PostAudienceIcon: View {
    let audience: PostAudience

    var body: some View {
        Image(systemName: audience.symbol)
            .font(.caption)
            .foregroundStyle(.secondary)
            .accessibilityLabel(Text(audience.title))
    }
}
