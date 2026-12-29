import Domain
import Foundation
import GeneratedAPI

extension APIClient {
    package static func rejection(_ problem: Components.Schemas.StatusRejectedProblem) -> PostRejection {
        PostRejection(
            text: problem.value1.detail ?? problem.value1.title, decisionID: problem.value2.hookDecisionId?.value1)
    }

    func applyFocus(_ draft: PostDraft, ids: [String], key: String) async throws {
        let saved = (draft.savedMedia ?? []).filter { $0.fromPost != true && draft.editingArticleID == nil }
        let points = saved.map { ($0.id, $0.focus) } + zip(ids, draft.media).map { ($0.0, $0.1.focus) }
        for (index, point) in points.enumerated() {
            guard let focus = point.1 else { continue }
            switch try await generated.updateMedia(
                path: .init(id: point.0),
                headers: .init(idempotencyKey: key + ".focus." + String(index)),
                body: .json(.init(focus: .init(x: focus.x, y: focus.y))))
            {
            case .ok: break
            case .default(let status, let response): throw Self.timelineError(status: status, response)
            }
        }
    }

    /// Posts the immutable payload of an outbox item. A repeated request uses the same key and media order.
    public func createStatus(_ draft: PostDraft, mediaIDs: [String], key: String) async throws -> PostPage {
        guard draft.hasValidQuoteVisibility else { throw TimelineLoadError.invalidAnswer }
        guard draft.eventID == nil, draft.article == nil, draft.serverID == nil, draft.delivery == nil,
            draft.poll?.isValid != false, draft.poll == nil || draft.attachmentCount == 0,
            let visibility = Components.Schemas.Visibility(rawValue: draft.visibility.rawValue),
            draft.media.count == mediaIDs.count
        else { throw TimelineLoadError.invalidAnswer }
        try await applyFocus(draft, ids: mediaIDs, key: key)
        let media = draft.attachments(mediaIDs)
        let poll = draft.poll.map {
            Components.Schemas.PollInput(
                options: $0.options, expiresIn: $0.expiresIn, multiple: $0.multiple, hideTotals: $0.hideTotals)
        }
        let request = Components.Schemas.CreateStatusRequest(
            text: draft.text, spoilerText: draft.spoilerText, sensitive: draft.marksSensitive,
            language: draft.language.isEmpty ? nil : draft.language, visibility: visibility,
            inReplyToId: draft.replyTo, media: media.isEmpty ? nil : media, poll: poll,
            quotedStatusId: draft.quoteID.map { .init(value1: $0) },
            interactionPolicy: try draft.policyJSON.map {
                .init(value1: try JSONDecoder().decode(Components.Schemas.InteractionPolicyChange.self, from: $0))
            })
        do {
            switch try await generated.createStatus(headers: .init(idempotencyKey: key), body: .json(request)) {
            case .created(let response):
                return PostPage(status: try response.body.json)
            case .unprocessableContent(let response):
                throw Self.rejection(try response.body.applicationProblemJson)
            case .default(let status, let response):
                throw Self.timelineError(status: status, response)
            }
        } catch let error as TimelineLoadError {
            throw error
        } catch let error as PostRejection {
            throw error
        } catch {
            throw try Self.timelineError(error)
        }
    }

    public func mediaIsReady(_ id: String) async throws -> Bool {
        do {
            switch try await generated.getMedia(path: .init(id: id)) {
            case .ok(let response):
                switch try response.body.json.state {
                case .ready: return true
                case .processing, .unrecognized: return false
                case .failed: throw TimelineLoadError.invalidAnswer
                }
            case .default(let status, let response):
                throw Self.timelineError(status: status, response)
            }
        } catch let error as TimelineLoadError {
            throw error
        } catch {
            throw try Self.timelineError(error)
        }
    }

    /// Background sessions require a file upload. Stage the complete request once, using an opaque file name.
    /// The editable description travels with createStatus. Keep memory bounded even for long videos.
    /// The poster of a video goes with it, since no server makes one.
    public static func stageUpload(_ media: DraftMedia, from source: URL, to file: URL) throws {
        let input = try FileHandle(forReadingFrom: source)
        defer { try? input.close() }
        guard media.mimeType.allSatisfy({ $0.isASCII && ($0.isLetter || $0.isNumber || "/.+-".contains($0)) }),
            UUID(uuidString: media.id) != nil
        else { throw TimelineLoadError.invalidAnswer }
        var start = Data()
        if media.mimeType.hasPrefix("video/"), let poster = VideoPoster.jpeg(of: source, mimeType: media.mimeType) {
            start = uploadPart(media, name: "thumbnail", mimeType: "image/jpeg") + poster + Data("\r\n".utf8)
        }
        try (start + uploadHeader(media)).write(to: file, options: .withoutOverwriting)
        let output = try FileHandle(forWritingTo: file)
        defer { try? output.close() }
        try output.seekToEnd()
        while let data = try input.read(upToCount: 256 * 1024), !data.isEmpty {
            try Task.checkCancellation()
            try output.write(contentsOf: data)
        }
        try output.write(contentsOf: uploadFooter(media))
        try output.synchronize()
    }

    private static func uploadPart(_ media: DraftMedia, name: String, mimeType: String) -> Data {
        let disposition = "Content-Disposition: form-data; name=\"\(name)\"; filename=\"media\""
        return Data("--\(media.id)\r\n\(disposition)\r\nContent-Type: \(mimeType)\r\n\r\n".utf8)
    }

    private static func uploadHeader(_ media: DraftMedia) -> Data {
        uploadPart(media, name: "file", mimeType: media.mimeType)
    }

    private static func uploadFooter(_ media: DraftMedia) -> Data { Data("\r\n--\(media.id)--\r\n".utf8) }

    /// Copies the attachment itself out of the request that ``stageUpload(_:from:to:)`` staged.
    public static func unstageUpload(_ media: DraftMedia, from staged: URL, to file: URL) throws {
        let input = try FileHandle(forReadingFrom: staged)
        defer { try? input.close() }
        // The poster of a video comes before the file, with a part header of its own.
        let start = try input.read(upToCount: VideoPoster.maximumBytes + 1024) ?? Data()
        guard let found = start.range(of: uploadHeader(media)) else { throw CocoaError(.fileReadCorruptFile) }
        let header = UInt64(found.upperBound)
        let end = try input.seekToEnd()
        let footer = UInt64(uploadFooter(media).count)
        guard end >= header + footer else { throw CocoaError(.fileReadCorruptFile) }
        var remaining = Int(end - header - footer)
        try input.seek(toOffset: header)
        try Data().write(to: file, options: .withoutOverwriting)
        let output = try FileHandle(forWritingTo: file)
        defer { try? output.close() }
        while remaining > 0, let data = try input.read(upToCount: min(remaining, 1024 * 1024)), !data.isEmpty {
            try Task.checkCancellation()
            try output.write(contentsOf: data)
            remaining -= data.count
        }
    }

    public func uploadRequest(for media: DraftMedia, key: String) async throws -> URLRequest {
        guard let tokens else { throw AuthenticationError.signedOut }
        let token = try await tokens.accessToken()
        var request = URLRequest(url: Self.baseURL(of: origin).appending(path: "media"))
        request.httpMethod = "POST"
        request.setValue("Bearer " + token, forHTTPHeaderField: "Authorization")
        request.setValue("multipart/form-data; boundary=" + media.id, forHTTPHeaderField: "Content-Type")
        request.setValue(key, forHTTPHeaderField: "Idempotency-Key")
        return request
    }

    public static func uploadedMediaID(response: HTTPURLResponse, data: Data) throws -> String {
        let status = response.statusCode
        let delay = response.value(forHTTPHeaderField: "Retry-After").flatMap(Int.init)
        if status == 429 || (status == 409 && delay != nil) {
            throw TimelineLoadError.rateLimited(retryAfter: delay)
        }
        guard status == 202 else {
            let problem = try? JSONDecoder().decode(Components.Schemas.Problem.self, from: data)
            let title = problem?.detail ?? problem?.title ?? HTTPURLResponse.localizedString(forStatusCode: status)
            throw TimelineLoadError.problem(title: title, status: status)
        }
        let media = try JSONDecoder().decode(Components.Schemas.MediaAttachment.self, from: data)
        return media.id
    }
}
