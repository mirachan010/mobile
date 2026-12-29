import Domain
import SwiftUI

struct NotificationsScreen: View {
    @Environment(\.openNotificationRequests) private var requests
    @Environment(\.socialModel) private var socialModel
    @State private var reporting: NotificationItem?
    @State private var failure: String?
    @State private var updating = false
    @State private var mentions = false
    @State private var expanded: Set<String> = []
    @State private var waiting = WaitingRequests()
    @State private var answers = NotificationAnswers()
    @State private var visit = NotificationVisit()
    @State private var hasAppeared = false
    @Environment(\.scenePhase) private var scenePhase
    let model: NotificationsModel
    /// Whether a screen opened from the list is over it.
    let isCovered: Bool
    let requestPush: (() -> Void)?
    let open: (String) -> Void
    /// Opens the profile of the account of an ID.
    let openProfile: (String) -> Void

    var body: some View {
        let groups = NotificationGroup.rows(visit.shown(model.snapshot.items), mentions: mentions)
        AlignedList {
            Picker("Notification Filter", selection: $mentions) {
                Text("All").tag(false)
                Text("Mentions").tag(true)
            }
            .pickerStyle(.segmented)
            .feedRowSeparator()
            .id(TabListAnchor.start)
            if !mentions, let requests {
                if !waiting.follows.isEmpty {
                    Button("Follow Requests (\(waiting.follows.count)\(waiting.hasMoreFollows ? "+" : ""))") {
                        requests.open(.community(.follows))
                    }
                    .feedRowSeparator()
                }
                if !waiting.interactions.isEmpty {
                    Button(
                        "Interaction Requests (\(waiting.interactions.count)\(waiting.hasMoreInteractions ? "+" : ""))"
                    ) {
                        requests.open(.community(.interactions))
                    }.feedRowSeparator()
                }
                if waiting.held.notifications > 0 {
                    Button {
                        requests.open(.community(.notifications))
                    } label: {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Notification Requests")
                            Text(
                                "\(waiting.held.notifications) notifications from \(waiting.held.accounts) accounts"
                            )
                            .font(.subheadline).foregroundStyle(.secondary)
                        }
                    }
                    .accessibilityIdentifier("held-notifications")
                    .feedRowSeparator()
                }
            }
            if case .failed(let error, let retryAt) = model.status, !model.failedToLoadOlder {
                VStack(alignment: .leading, spacing: 8) {
                    Text("Could Not Load Notifications")
                        .font(.headline)
                    if case .problem(let title, _) = error { Text(verbatim: title) }
                    RetryButton(retryAt: retryAt) { Task { await model.retry() } }
                        .buttonStyle(.bordered)
                }.feedRowSeparator()
            }
            if groups.isEmpty, model.status == .idle, model.snapshot.wasLoaded, !model.snapshot.hasOlder {
                EmptyList(title: mentions ? "No Mentions" : "No Notifications", symbol: "bell", place: .below)
            } else if groups.isEmpty, model.status == .refreshing {
                ProgressView("Loading notifications…").listState(.below)
            }
            ForEach(groups) { group in
                if expanded.contains(group.id) {
                    entry(group.first, members: [group.first], group: group).keepsRow(group.id)
                    ForEach(group.others) { item in entry(item, members: [item]) }
                } else {
                    entry(group.summary, members: group.items, group: group).keepsRow(group.id)
                }
            }
            if model.snapshot.hasOlder || model.failedToLoadOlder {
                OlderPages(
                    hasOlder: model.snapshot.hasOlder, loading: !model.canLoadOlder,
                    failure: model.failedToLoadOlder ? String(localized: "Could Not Load Notifications") : nil,
                    page: model.snapshot.items.last?.id
                ) {
                    await model.loadOlder()
                }
            }
        }
        .scrollOnTabReselection(to: TabListAnchor.start)
        .keepsPlace(
            in: mentions ? "mentions" : "all", rows: groups.map(\.id),
            loaded: model.snapshot.wasLoaded && !model.snapshot.items.isEmpty
        )
        .listStyle(.plain)
        .navigationTitle(TopLevelDestination.notifications.title)
        .loadsRelationships(of: followers, in: socialModel?.account.context == model.context ? socialModel : nil)
        .asksToDecline(answers, social: socialModel)
        .sheet(item: $reporting) { item in
            if let socialModel, socialModel.account.context == model.context, let account = item.account {
                let evidence = item.status?.post
                ReportScreen(
                    model: socialModel, target: .person(account),
                    post: evidence?.accountID == account.id ? evidence : nil)
            }
        }
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItemGroup(placement: .primaryAction) {
                if let requestPush {
                    Button("Turn On Notifications", systemImage: "bell.badge", action: requestPush)
                }
                if let requests {
                    Button("Notification Requests", systemImage: "tray") { requests.open(.community(.notifications)) }
                }
            }
        }
        .onAppear { hasAppeared = true }
        .onDisappear {
            hasAppeared = false
            visit.leave()
        }
        .onChange(of: look, initial: true) { _, look in
            let (reads, anew) = visit.see(look)
            if reads { model.readListed(mentions: look.mentions, anew: anew) }
        }
        .alert(
            "Could Not Update Notifications",
            isPresented: Binding(get: { failure != nil }, set: { if !$0 { failure = nil } })
        ) {
            Button("OK", role: .cancel) {}
        } message: {
            Text(failure ?? "")
        }
        .refreshable {
            await model.refresh()
            await loadRequests()
        }
        .task { await model.refresh() }
        .task(
            id: WaitingRequests.Occasion(
                isOnScreen: scenePhase.isOnScreen, answers: socialModel?.answers, items: model.snapshot.items)
        ) {
            if scenePhase.isOnScreen { await loadRequests() }
        }
        .task(id: social.map(ObjectIdentifier.init)) {
            if let social { await waiting.follow(social) }
        }
    }

    private var social: SocialModel? { socialModel?.account.context == model.context ? socialModel : nil }

    private var look: NotificationVisit.Look {
        NotificationVisit.Look(
            isShown: hasAppeared && !isCovered && model.openingAlert == nil, isOnScreen: scenePhase.isOnScreen,
            mentions: mentions, unread: model.snapshot.items.filter { !$0.isRead }.map(\.id),
            newest: model.snapshot.items.first?.id, unreadCount: model.snapshot.unreadCount, refused: model.refused)
    }

    /// Who the follow notifications are about: each may be followed back, unless the reader already does.
    private var followers: [String] {
        var seen = Set<String>()
        return model.snapshot.items.filter { $0.type == .follow }.compactMap(\.account?.id)
            .filter { seen.insert($0).inserted }
    }

    private func perform(_ action: @escaping () async throws -> Void) {
        guard !updating else { return }
        updating = true
        Task {
            defer { updating = false }
            do { try await action() } catch { failure = socialError(error) }
        }
    }

    private func loadRequests() async {
        if let social { await waiting.load(from: social) }
    }

    private func entry(_ item: NotificationItem, members: [NotificationItem], group: NotificationGroup? = nil)
        -> some View
    {
        VStack(alignment: .leading) {
            row(item, members: members)
            if let group, group.items.count > 1 {
                Button {
                    if expanded.contains(group.id) { expanded.remove(group.id) } else { expanded.insert(group.id) }
                } label: {
                    if expanded.contains(group.id) {
                        Label("Collapse Group", systemImage: "chevron.up")
                    } else {
                        Label("Show All (\(group.items.count))", systemImage: "chevron.down")
                    }
                }
                .buttonStyle(.borderless)
                .font(.footnote)
            }
            if let socialModel, socialModel.account.context == model.context, item.status?.post.filterLabel == nil {
                NotificationActions(
                    item: item, social: socialModel, answers: answers,
                    pending: waiting.isPending(item))
            }
        }
        .feedRowSeparator()
        .swipeActions(allowsFullSwipe: false) {
            Button(
                members.count > 1 ? LocalizedStringKey("Dismiss All") : "Dismiss", systemImage: "xmark",
                role: .destructive
            ) {
                perform { try await model.dismiss(members.map(\.id)) }
            }
            .disabled(updating)
            if members.count == 1 {
                if let actor = item.account, item.status?.post.filterLabel == nil,
                    actor.id != model.context.accountID, socialModel?.account.context == model.context
                {
                    Button("Report", systemImage: "flag") { reporting = item }
                }
            }
        }
    }

    private func row(_ item: NotificationItem, members: [NotificationItem]) -> some View {
        let additional = members.count - 1
        // A filtered notification does not say who it is of.
        let actor = item.status?.post.filterLabel == nil ? item.account?.id : nil
        let profile = actor.map { id in { openProfile(id) } }
        // No button: the picture and the name in it lead elsewhere.
        return NotificationSummary(item: item, additional: additional, openProfile: profile).equatable()
            .padding(.vertical, 4)
            .frame(maxWidth: .infinity, alignment: .leading)
            .contentShape(Rectangle())
            .onTapGesture { open(item.id) }
            .accessibilityRepresentation {
                Button {
                    open(item.id)
                } label: {
                    NotificationSummary(item: item, additional: additional)
                }
                .accessibilityIdentifier("notification-\(item.id)")
                .accessibilityValue(item.isRead ? Text("Read") : Text("Unread"))
                .accessibilityActions {
                    if let profile { Button("View Profile", action: profile) }
                }
            }
    }
}

/// ``NotificationSummary/openProfile`` is left out: it does the same for the same notification.
extension NotificationSummary: Equatable {
    nonisolated static func == (one: Self, other: Self) -> Bool {
        one.item == other.item && one.additional == other.additional
    }
}

struct NotificationSummary: View {
    let item: NotificationItem
    var additional = 0
    /// Opens the profile of the account, from its picture and its name; nil where they lead nowhere of their own.
    var openProfile: (() -> Void)?
    @ScaledMetric(relativeTo: .body) private var avatarSize: CGFloat = 40

    var body: some View {
        HStack(alignment: .top, spacing: 12) {
            picture
            VStack(alignment: .leading, spacing: 4) {
                HStack(alignment: .firstTextBaseline, spacing: 8) {
                    if let label = item.status?.post.filterLabel {
                        Text("Matches filter: \(label)")
                    } else {
                        title.fontWeight(item.isRead ? .regular : .semibold)
                    }
                    Spacer(minLength: 0)
                    Text(item.createdAt, format: .relative(presentation: .numeric, unitsStyle: .abbreviated))
                        .font(.caption).foregroundStyle(.secondary).fixedSize()
                    if !item.isRead {
                        Image(systemName: "circle.fill").font(.caption2).foregroundStyle(.tint)
                            .accessibilityHidden(true)
                    }
                }
                if item.status?.post.filterLabel == nil { content }
            }
        }
    }

    @ViewBuilder private var title: some View {
        if let openProfile, item.account != nil {
            Text(item.title(additional: additional, actor: Self.link(item.actorName)))
                .environment(
                    \.openURL,
                    OpenURLAction { _ in
                        openProfile()
                        return .handled
                    })
        } else {
            Text(item.title(additional: additional))
        }
    }

    /// The name as a link, which looks like the sentence around it.
    private static func link(_ name: String) -> AttributedString {
        var link = AttributedString(name)
        link.link = URL(string: "profile:")
        link.foregroundColor = .primary
        return link
    }

    @ViewBuilder private func avatar(of account: Account) -> some View {
        let picture = Avatar(url: account.avatar).frame(width: avatarSize, height: avatarSize)
        if let openProfile {
            Button(action: openProfile) { picture.contentShape(Circle()) }.buttonStyle(.borderless)
        } else {
            picture
        }
    }

    /// The actor with what happened on the corner, or only what happened for a notice of the server.
    @ViewBuilder private var picture: some View {
        if let account = item.account, item.status?.post.filterLabel == nil {
            avatar(of: account)
                .overlay(alignment: .bottomTrailing) {
                    Image(systemName: item.symbol)
                        .font(.caption2.bold())
                        .foregroundStyle(.white)
                        .padding(4)
                        .background(.tint, in: Circle())
                        .overlay(Circle().stroke(.background, lineWidth: 2))
                        .offset(x: 6, y: 6)
                        .accessibilityHidden(true)
                        .allowsHitTesting(false)
                }
        } else {
            Image(systemName: item.symbol)
                .font(.title3)
                .foregroundStyle(.tint)
                .frame(width: avatarSize, height: avatarSize)
                .accessibilityHidden(true)
        }
    }

    @ViewBuilder private var content: some View {
        if let reaction = item.reaction {
            ReactionGlyph(reaction: reaction)
        } else if let subject = item.details.subject, !subject.isEmpty {
            EmojiText(subject).lineLimit(2)
        }
        if let excerpt = item.excerpt {
            EmojiText(excerpt)
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .lineLimit(2)
        }
    }
}
