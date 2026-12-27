import Domain
import Foundation
import Testing

struct ArticleContentTests {
    private let body = PostContentParser.blocks(
        html: "<h2>Tea</h2><p><img src=\"https://my.example/a.webp\" alt=\"cup\" width=\"4\" height=\"2\"></p>"
            + "<table><tr><th>a</th><th>b</th></tr><tr><td>1</td><td>2</td></tr></table>", emojis: [])

    @Test func theImagesOfTheTextFollowTheMediaInTheViewer() throws {
        var post = Post(id: "p", accountID: "a", createdAt: .now, content: body)
        post.media = [MediaAttachment(id: "cover", kind: .image, description: nil, preview: nil, blurhash: nil)]
        #expect(post.viewerMedia.map(\.id) == ["cover", "https://my.example/a.webp"])
        let image = try #require(post.viewerMedia.last)
        #expect(image.description == "cup")
        #expect(image.aspectRatio == 2)
    }

    @Test func aBlockReadsAsText() {
        #expect(body.map(\.plainText) == ["Tea", "cup", "a · b\n1 · 2"])
        let list = PostContentParser.blocks(
            html: "<ol start=\"3\"><li>three</li><li><pre>x</pre></li></ol><hr><ul><li>dot</li></ul>", emojis: [])
        #expect(list.map(\.plainText) == ["3. three", "4.", "x", "", "dot"])
    }

    @Test func aQuotedListKeepsItsNumbers() throws {
        let list = PostContentParser.blocks(html: "<ol start=\"3\"><li>three</li><li>four</li></ol>", emojis: [])
        let post = Post(id: "p", accountID: "a", createdAt: .now, content: list)
        let author = Account(id: "a", displayName: [], handle: "@a", avatar: nil)
        let quote = PostQuote(state: "accepted", source: TimelineItem(id: "p", post: post, author: author))
        #expect(quote.content == list)
    }

    /// A record of an older version of the app has neither the level nor the number of an item.
    @Test func anItemStoredWithoutItsLevelIsRead() throws {
        let old = Data(#"{"kind":"list_item","runs":[]}"#.utf8)
        #expect(try JSONDecoder().decode(ContentBlock.self, from: old) == ContentBlock(kind: .listItem))
        let item = ContentBlock(kind: .listItem, level: 2, ordinal: 3)
        #expect(try JSONDecoder().decode(ContentBlock.self, from: JSONEncoder().encode(item)) == item)
    }
}
