import Domain
import Foundation
import GeneratedAPI

/// Web Push is attached to a grant and survives token refresh.
public struct PushSubscription: Sendable {
    public let endpoint: String
    public let serverKey: String
    /// The notification types that the server pushes. It can have left out some that it was asked for.
    public let alerts: [String]
    /// Whether the server tells of reads on other devices, or nil for one that cannot.
    public let tellsReads: Bool?

    init(_ value: Components.Schemas.PushSubscription) {
        alerts = value.alerts.filter { $0 != .unrecognized }.map(\.rawValue)
        tellsReads = value.notificationsRead
        endpoint = value.endpoint
        serverKey = value.serverKey
    }

    /// Whether the server pushes the types `alerts` and no others.
    public func pushes(_ alerts: [String]) -> Bool { Set(self.alerts) == Set(alerts) }
}

extension APIClient {
    public func notification(_ id: String) async throws -> ServerNotification {
        do {
            switch try await generated.getNotification(path: .init(id: id)) {
            case .ok(let response): return ServerNotification(try response.body.json)
            case .default(let status, let response): throw Self.timelineError(status: status, response)
            }
        } catch let error as TimelineLoadError {
            throw error
        } catch {
            throw try Self.timelineError(error)
        }
    }

    public func pushServerKey() async throws -> String? {
        switch try await generated.getInstance() {
        case .ok(let response): return try response.body.json.pushServerKey
        case .default(let status, let response): throw Self.timelineError(status: status, response)
        }
    }

    public func pushSubscription() async throws -> PushSubscription? {
        switch try await generated.getPushSubscription() {
        case .ok(let response): return PushSubscription(try response.body.json)
        case .default(404, _): return nil
        case .default(let status, let response): throw Self.timelineError(status: status, response)
        }
    }

    /// Asks for pushes of the notification types `alerts`; none keeps the subscription silent. It is also told of reads
    /// on other devices, where the server can. A server leaves out a type that it does not know; one of 0.5.0 or earlier
    /// refuses it, and one before 0.4.1 more than 32: each is then asked for those that it takes.
    public func subscribe(endpoint: String, keys: WebPushKeys, alerts: [String]) async throws -> PushSubscription {
        let request = Components.Schemas.PushSubscriptionRequest(
            endpoint: endpoint, keys: .init(p256dh: keys.p256dh, auth: keys.auth),
            alerts: alerts.compactMap(Components.Schemas.NotificationType.init(rawValue:)), notificationsRead: true)
        switch try await generated.putPushSubscription(
            headers: .init(idempotencyKey: UUID().uuidString), body: .json(request))
        {
        case .ok(let response): return PushSubscription(try response.body.json)
        case .default(422, let response):
            for refused in [PushTopic.newest, PushTopic.later].map({ Set($0.map(\.rawValue)) })
            where !refused.isDisjoint(with: alerts) {
                return try await subscribe(
                    endpoint: endpoint, keys: keys, alerts: alerts.filter { !refused.contains($0) })
            }
            throw Self.timelineError(status: 422, response)
        case .default(let status, let response): throw Self.timelineError(status: status, response)
        }
    }

    public func unsubscribe() async throws {
        switch try await generated.deletePushSubscription(headers: .init(idempotencyKey: UUID().uuidString)) {
        case .noContent, .default(404, _): return
        case .default(let status, let response): throw Self.timelineError(status: status, response)
        }
    }
}
