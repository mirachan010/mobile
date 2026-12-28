import Domain
import SwiftUI

extension EnvironmentValues {
    /// The origin of the server whose posts are shown, on which the links to its own pages lead.
    @Entry var serverOrigin: URL?
}

/// What stands for a page that a post links to: a picture above the text, or beside it where the reader chose small
/// cards.
struct PostCardFrame<Content: View>: View {
    var banner: URL?
    var thumbnail: URL?
    var alt: String?
    @ViewBuilder let content: Content
    @ScaledMetric private var thumbnailSize: CGFloat = 72

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            if let banner {
                MotionImage(url: banner, pixels: 800, mode: .fit) { Color.clear.frame(height: 1) }
                    .frame(maxWidth: .infinity, maxHeight: 260)
                    .accessibilityLabel(Text(verbatim: alt ?? ""))
            }
            HStack(alignment: .top, spacing: 10) {
                if let thumbnail {
                    MotionImage(url: thumbnail, pixels: 216) { Color.clear }
                        .frame(width: thumbnailSize, height: thumbnailSize)
                        .clipShape(RoundedRectangle(cornerRadius: 6))
                        .accessibilityLabel(Text(verbatim: alt ?? ""))
                }
                VStack(alignment: .leading, spacing: 4) { content }
                    .multilineTextAlignment(.leading)
                    .truncationMode(.tail)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .padding(10)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(.quaternary, in: RoundedRectangle(cornerRadius: 10))
        .contentShape(Rectangle())
    }
}

/// The card of a page of the reader's own server that a post links to: what the page is, what it is called or says, and
/// who made it, last, so that the card of a post does not pass for a quote.
struct LinkedPageCard: View {
    let page: LinkedPage
    /// Whether the post that links to the page hides its picture.
    let hidesImage: Bool
    let open: () -> Void
    @Environment(\.displayOptions) private var options
    @ScaledMetric(relativeTo: .body) private var profileSize: CGFloat = 44
    @ScaledMetric(relativeTo: .caption) private var speakerSize: CGFloat = 22
    @ScaledMetric(relativeTo: .caption) private var authorSize: CGFloat = 18

    var body: some View {
        if case .room(let room) = page, !room.isOpen {
            // Nothing is left to enter.
            card
        } else {
            Button(action: open) { card }.buttonStyle(.plain)
        }
    }

    private var card: some View {
        let image = hidesImage ? nil : page.image
        var alt: String?
        if case .post(let post) = page { alt = post.imageDescription }
        return PostCardFrame(
            banner: options.smallCards ? nil : image, thumbnail: options.smallCards ? image : nil, alt: alt
        ) {
            switch page {
            case .room(let room): roomText(room)
            case .event(let event): eventText(event)
            case .post(let post): postText(post)
            case .profile(let profile): profileText(profile)
            }
        }
    }

    @ViewBuilder private func roomText(_ room: LinkedRoom) -> some View {
        kind("Voice Room", state: room.isOpen ? nil : ("Ended", "clock.badge.checkmark"))
        HStack(alignment: .firstTextBaseline, spacing: 6) {
            if !room.icon.isEmpty { RunsText(runs: room.icon, textStyle: .headline).font(.headline) }
            title(room.name)
        }
        if room.isOpen {
            if let host = room.host { person(host) }
            HStack(spacing: 6) {
                if !room.speakers.isEmpty {
                    HStack(spacing: 4) {
                        ForEach(room.speakers) { speaker in
                            Avatar(url: speaker.avatar).frame(width: speakerSize, height: speakerSize)
                        }
                    }
                }
                if let count = room.count { Text("\(count) people").font(.caption).foregroundStyle(.secondary) }
            }
            Label("Open Voice Room", systemImage: "headphones")
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(Color.accentColor)
        }
    }

    @ViewBuilder private func eventText(_ event: LinkedEvent) -> some View {
        TimelineView(.everyMinute) { tick in
            let ended = event.hasEnded(at: tick.date)
            let past = ended || event.state == .canceled
            VStack(alignment: .leading, spacing: 4) {
                kind(
                    "Event",
                    state: event.state == .canceled
                        ? ("Canceled", "xmark.circle") : ended ? ("Ended", "clock.badge.checkmark") : nil)
                title(event.title)
                // The line of the kind says already that the event is canceled.
                EventDates(
                    dates: event.dates, zone: event.zone, state: event.state == .unscheduled ? .unscheduled : .scheduled
                )
                if let organizer = event.organizer { person(organizer) }
            }
            .foregroundStyle(past ? .secondary : .primary)
        }
    }

    @ViewBuilder private func postText(_ post: LinkedPost) -> some View {
        kind(post.title == nil ? "post.title" : "Article")
        if let warning = post.contentWarning {
            Label {
                EmojiText(warning)
            } icon: {
                Image(systemName: "eye.slash")
            }
            .font(.headline).lineLimit(2)
        } else {
            if let title = post.title { self.title(title) }
            if !post.excerpt.isEmpty {
                EmojiText(post.excerpt).font(.subheadline).lineLimit(post.title == nil ? 4 : 2)
            }
            if post.isSensitive {
                Label("Sensitive media", systemImage: "eye.slash").font(.caption).foregroundStyle(.secondary)
            }
        }
        person(post.author)
    }

    @ViewBuilder private func profileText(_ profile: LinkedProfile) -> some View {
        HStack(spacing: 10) {
            Avatar(url: profile.account.avatar).frame(width: profileSize, height: profileSize)
            VStack(alignment: .leading, spacing: 2) {
                kind("Profile")
                RunsText(runs: profile.account.displayName, textStyle: .headline).font(.headline).lineLimit(1)
                if let handle = profile.account.handle {
                    Text(verbatim: handle).font(.caption).foregroundStyle(.secondary).lineLimit(1)
                }
            }
        }
        if !profile.note.isEmpty { EmojiText(profile.note).font(.subheadline).lineLimit(2) }
    }

    private func kind(_ name: LocalizedStringKey, state: (LocalizedStringKey, String)? = nil) -> some View {
        HStack(spacing: 8) {
            Text(name)
            if let state { Label(state.0, systemImage: state.1).fontWeight(.semibold) }
        }
        .font(.caption)
        .foregroundStyle(.secondary)
    }

    private func title(_ text: String) -> some View { EmojiText(text).font(.headline).lineLimit(2) }

    private func person(_ account: Account) -> some View {
        HStack(spacing: 6) {
            Avatar(url: account.avatar).frame(width: authorSize, height: authorSize)
            RunsText(runs: account.displayName, textStyle: .caption).font(.caption).lineLimit(1)
        }
        .foregroundStyle(.secondary)
    }
}
