import Domain
import Foundation
import ImageIO
import Testing

@testable import API

/// The poster of a video travels in its upload, before the file.
struct VideoPosterTests {
    private let directory = URL.temporaryDirectory.appending(component: UUID().uuidString)

    /// Stages `content` and returns the request's body and the file taken out of it again.
    private func staged(_ content: Data, mimeType: String) throws -> (body: Data, file: Data) {
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: directory) }
        let media = DraftMedia(id: UUID().uuidString, name: "media", mimeType: mimeType)
        let source = directory.appending(component: "source")
        let body = directory.appending(component: "body")
        let copy = directory.appending(component: "copy")
        try content.write(to: source)
        try APIClient.stageUpload(media, from: source, to: body)
        try APIClient.unstageUpload(media, from: body, to: copy)
        return (try Data(contentsOf: body), try Data(contentsOf: copy))
    }

    @Test func aVideoIsStagedWithItsFirstFrame() throws {
        let (body, file) = try staged(Self.video, mimeType: "video/mp4")
        #expect(file == Self.video)
        #expect(body.range(of: Data("name=\"thumbnail\"".utf8)) != nil)
        let start = try #require(body.range(of: Data("image/jpeg\r\n\r\n".utf8)))
        let end = try #require(body.range(of: Data("\r\n--".utf8), in: start.upperBound..<body.endIndex))
        let jpeg = body.subdata(in: start.upperBound..<end.lowerBound)
        let source = try #require(CGImageSourceCreateWithData(jpeg as CFData, nil))
        let image = try #require(CGImageSourceCreateImageAtIndex(source, 0, nil))
        // Its own size: a small video is not enlarged.
        #expect(image.width == 64)
        #expect(image.height == 32)
    }

    @Test(arguments: ["video/mp4", "audio/mpeg", "image/png"])
    func aFileWithoutAFrameIsStagedAlone(_ mimeType: String) throws {
        let content = Data("not a video".utf8)
        let (body, file) = try staged(content, mimeType: mimeType)
        #expect(file == content)
        #expect(body.range(of: Data("thumbnail".utf8)) == nil)
    }

    /// Two red frames of 64 by 32 pixels, in H.264.
    private static let video = Data(
        base64Encoded: """
            AAAAIGZ0eXBpc29tAAACAGlzb21pc28yYXZjMW1wNDEAAAMybW9vdgAAAGxtdmhkAAAAAAAAAAAAAAAAAAAD6AAAAZAAAQAAAQAA
            AAAAAAAAAAAAAAEAAAAAAAAAAAAAAAAAAAABAAAAAAAAAAAAAAAAAABAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAgAA
            Alx0cmFrAAAAXHRraGQAAAADAAAAAAAAAAAAAAABAAAAAAAAAZAAAAAAAAAAAAAAAAAAAAAAAAEAAAAAAAAAAAAAAAAAAAABAAAA
            AAAAAAAAAAAAAABAAAAAAEAAAAAgAAAAAAAkZWR0cwAAABxlbHN0AAAAAAAAAAEAAAGQAAAAAAABAAAAAAHUbWRpYQAAACBtZGhk
            AAAAAAAAAAAAAAAAAAAoAAAAEABVxAAAAAAALWhkbHIAAAAAAAAAAHZpZGUAAAAAAAAAAAAAAABWaWRlb0hhbmRsZXIAAAABf21p
            bmYAAAAUdm1oZAAAAAEAAAAAAAAAAAAAACRkaW5mAAAAHGRyZWYAAAAAAAAAAQAAAAx1cmwgAAAAAQAAAT9zdGJsAAAAv3N0c2QA
            AAAAAAAAAQAAAK9hdmMxAAAAAAAAAAEAAAAAAAAAAAAAAAAAAAAAAEAAIABIAAAASAAAAAAAAAABFUxhdmM2MC4zMS4xMDIgbGli
            eDI2NAAAAAAAAAAAAAAAGP//AAAANWF2Y0MBZAAK/+EAGGdkAAqs2URbARAAAAMAEAAAAwCg8SJZYAEABmjr48siwP34+AAAAAAQ
            cGFzcAAAAAEAAAABAAAAFGJ0cnQAAAAAAAAD1AAAA9QAAAAYc3R0cwAAAAAAAAABAAAAAgAACAAAAAAUc3RzcwAAAAAAAAABAAAA
            AQAAABxzdHNjAAAAAAAAAAEAAAABAAAAAgAAAAEAAAAcc3RzegAAAAAAAAAAAAAAAgAAACQAAAANAAAAFHN0Y28AAAAAAAAAAQAA
            A2IAAABidWR0YQAAAFptZXRhAAAAAAAAACFoZGxyAAAAAAAAAABtZGlyYXBwbAAAAAAAAAAAAAAAAC1pbHN0AAAAJal0b28AAAAd
            ZGF0YQAAAAEAAAAATGF2ZjYwLjE2LjEwMQAAAAhmcmVlAAAAOW1kYXQAAAAgZYiEABD//ubA+ZZVDVd//Wk9K/jNIuUl4pI6sKIl
            5fkAAAAJQZohbEP//qqM
            """, options: .ignoreUnknownCharacters)!
}
