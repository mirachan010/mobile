import API
import Domain
import Foundation
import Testing

/// What the controls of a profile, the hashtags and the drafts send.
struct ControlRequestTests {
    private func client(_ json: String) -> (APIClient, StubTransport) {
        let transport = ThreadRequestTests.answer(.ok, body: json)
        return (ThreadRequestTests.client(transport), transport)
    }

    /// A client of a server that answers every request about the account `a` with these fields of its relationship.
    private func client(relationship fields: String) -> (APIClient, StubTransport) {
        let value = #"{"id":"a",\#(fields)}"#
        return client(#"{"id":"a",\#(fields),"items":[\#(value)]}"#)
    }

    /// What was sent that changes something.
    private func changes(_ transport: StubTransport) -> [StubTransport.Sent] {
        transport.sent.filter { $0.request.method != .get }
    }

    @Test func aSubscriptionWhileTheFollowWaitsIsAPreferenceOfTheFollow() async throws {
        let (client, transport) = client(relationship: #""following":false,"requested":true,"notify":false"#)
        let waiting = try await client.changeRelationship("a", action: .subscribeOnceAccepted)
        #expect(changes(transport).map(\.operationID) == ["followAccount"])
        #expect(changes(transport).first?.json as? [String: Bool] == ["notify": true])
        #expect(waiting.awaitsSubscription == true)
        #expect(!waiting.subscribed)
    }

    @Test func aFollowThatWasAcceptedMeanwhileAwaitsNoSubscription() async throws {
        let (client, _) = client(relationship: #""following":true,"requested":false,"notify":true"#)
        let value = try await client.changeRelationship("a", action: .subscribeOnceAccepted)
        #expect(value.subscribed)
        #expect(value.awaitsSubscription != true)
    }

    @Test func whetherBoostsShowIsAskedForWithoutTheSubscription() async throws {
        let (client, transport) = client(relationship: #""requested":true,"show_boosts":false"#)
        let value = try await client.showBoosts(false, by: "a")
        #expect(!value.showBoosts)
        #expect(changes(transport).map(\.operationID) == ["followAccount"])
        #expect(changes(transport).first?.json as? [String: Bool] == ["show_boosts": false])
    }

    /// The preferences go to the address that follows, which would follow an account that was left elsewhere.
    @Test func aPreferenceNeverFollowsAnAccount() async {
        let (client, transport) = client(relationship: #""following":false,"requested":false"#)
        await #expect(throws: TimelineLoadError.self) {
            try await client.changeRelationship("a", action: .subscribeOnceAccepted)
        }
        await #expect(throws: TimelineLoadError.self) { try await client.showBoosts(false, by: "a") }
        #expect(changes(transport).isEmpty)
    }

    @Test func aChangedMuteReplacesItsSettings() async throws {
        let (client, transport) = client(relationship: #""muting":true"#)
        let value = try await client.changeRelationship("a", action: .mute(seconds: 3600, hideNotifications: false))
        #expect(transport.sent.map(\.operationID) == ["muteAccount"])
        #expect(transport.sent.first?.json["duration"] as? Int == 3600)
        #expect(transport.sent.first?.json["hide_notifications"] as? Bool == false)
        #expect(value.mute?.hideNotifications == false)
        #expect(value.mute?.expiresAt != nil)
    }

    @Test func theSettingsOfAMuteAreReadWithTheRelationship() async throws {
        let (client, _) = client(
            relationship:
                #""muting":true,"muting_notifications":false,"muting_expires_at":"2026-01-02T03:04:05Z""#)
        let end = Date(timeIntervalSince1970: 1_767_323_045)
        #expect(
            try await client.relationship("a").mute == MuteDetails(hideNotifications: false, expiresAt: end))
    }

    /// `/tags/search` is the search of hashtags.
    @Test(arguments: [("cats", "/tags/cats"), ("search", "/tags/%23search"), ("Search", "/tags/%23Search")])
    func aHashtagIsFollowedAndReadAtItsOwnAddress(_ name: String, _ path: String) async throws {
        let (client, transport) = client(#"{"name":"cats","url":"https://example.org/tags/cats","following":true}"#)
        try await client.updateCommunity(.tag(name, follow: true), key: "key")
        try await client.updateCommunity(.tag(name, follow: false), key: "key")
        _ = try await client.tagInfo(name)
        #expect(transport.sent.map(\.operationID) == ["followTag", "unfollowTag", "getTag"])
        #expect(transport.sent.allSatisfy { $0.request.path?.contains(path) == true })
    }

    @Test func theFeaturedHashtagsAreSentInTheirOrder() async throws {
        let (client, transport) = client(#"{"items":[]}"#)
        _ = try? await client.setFeaturedTags(["tea", "cats"])
        #expect(transport.sent.first?.operationID == "setFeaturedTags")
        #expect(transport.sent.first?.json["names"] as? [String] == ["tea", "cats"])
    }

    @Test func aDraftThatLetGoOfItsTargetsNamesNone() async throws {
        let (client, transport) = client("{}")
        var draft = PostDraft(replyTo: "parent")
        draft.quoteID = "quoted"
        draft.text = "Still here"
        func send() async -> [[String: Any]] {
            let before = transport.sent.count
            _ = try? await client.createStatus(draft, mediaIDs: [], key: "key")
            _ = try? await client.saveDraftVersion(draft, mediaIDs: [], key: "key")
            return transport.sent.dropFirst(before).map(\.json)
        }
        let whole = await send()
        #expect(whole.map { $0["quoted_status_id"] as? String } == ["quoted", "quoted"])
        #expect(whole.map { $0["in_reply_to_id"] as? String } == ["parent", "parent"])
        draft.removeTarget()
        let reply = await send()
        #expect(reply.map { $0["quoted_status_id"] as? String } == [nil, nil])
        #expect(reply.map { $0["in_reply_to_id"] as? String } == ["parent", "parent"])
        draft.removeTarget()
        let post = await send()
        #expect(post.map { $0["in_reply_to_id"] as? String } == [nil, nil])
        #expect(post.map { $0["text"] as? String } == ["Still here", "Still here"])
    }

    @Test(arguments: ["moderation_notice", "appeal_decided"])
    func aNotificationOfADecisionKnowsItsIDWhenTheServerTellsIt(_ type: String) throws {
        var json: [String: Any] = [
            "id": "notice", "created_at": "2026-01-02T03:04:05Z", "type": type, "read": false,
        ]
        func decision() throws -> String? {
            try ServerNotification(decodingJSON: JSONSerialization.data(withJSONObject: json)).details.decisionID
        }
        // The server tells only its own clients of the decision.
        #expect(try decision() == nil)
        json["moderation_action"] = [
            "id": "decision", "kind": "warning", "kind_label": "Warning", "reason_category": "spam",
            "reason_category_label": "Spam", "status_ids": [String](), "state": "active",
            "issued_at": "2026-01-02T03:04:05Z", "appealable": true,
        ]
        #expect(try decision() == "decision")
    }
}
