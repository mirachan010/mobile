package dev.mycroblog.core.model

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class ArticleTest {
    private val body = PostContentParser.parseHtml(
        "<h2>Tea</h2><p><img src=\"https://my.example/a.webp\" alt=\"cup\" width=\"4\" height=\"2\"></p>" +
            "<table><tr><th>a</th><th>b</th></tr><tr><td>1</td><td>2</td></tr></table>",
        emptyList(),
    )

    @Test
    fun theImagesOfTheBodyAreMediaOfTheViewer() {
        val image = Article("Title", "Summary", body).images.single()
        assertEquals("https://my.example/a.webp", image.url)
        assertEquals("cup", image.description)
        assertEquals(2f, image.aspectRatio)
    }

    @Test
    fun aBlockReadsAsText() {
        assertEquals(listOf("Tea", "cup", "a · b\n1 · 2"), body.map { it.plainText })
        val list = PostContentParser.parseHtml(
            "<ol start=\"3\"><li>three</li><li><pre>x</pre></li></ol><hr><ul><li>dot</li></ul>",
            emptyList(),
        )
        assertEquals(listOf("3. three", "4.", "x", "", "dot"), list.map { it.plainText })
    }

    @Test
    fun anItemStoredWithoutItsLevelIsRead() {
        val old = Json.decodeFromString<ContentBlock>("""{"type":"list_item","runs":[]}""")
        assertEquals(ContentBlock(BlockType.LIST_ITEM), old)
        val item = ContentBlock(BlockType.LIST_ITEM, level = 2, ordinal = 3)
        assertEquals(item, Json.decodeFromString<ContentBlock>(Json.encodeToString(item)))
    }
}
