import API
import Foundation
import Testing

struct OAuthOutageTests {
    /// Answers each request with the status that its host names.
    private final class Answers: URLProtocol {
        override class func canInit(with request: URLRequest) -> Bool { true }
        override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
        override func stopLoading() {}
        override func startLoading() {
            guard let url = request.url, let status = url.host()?.split(separator: ".").first.flatMap({ Int($0) }),
                let response = HTTPURLResponse(url: url, statusCode: status, httpVersion: nil, headerFields: nil)
            else { return }
            client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
            client?.urlProtocol(self, didLoad: Data("<html></html>".utf8))
            client?.urlProtocolDidFinishLoading(self)
        }
    }

    /// The stream and every other request try again after ``OAuthError/unreachable``, and after no other failure.
    @Test(arguments: [
        (500, OAuthError.unreachable), (502, .unreachable), (503, .unreachable), (400, .invalidAnswer),
    ])
    func aServerThatFailsIsLikeOneThatIsAway(status: Int, error: OAuthError) async throws {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [Answers.self]
        let client = OAuthClient(session: URLSession(configuration: configuration))
        await #expect(throws: error) {
            try await client.authorizationServer(at: URL(string: "https://\(status).example.org")!)
        }
    }
}
