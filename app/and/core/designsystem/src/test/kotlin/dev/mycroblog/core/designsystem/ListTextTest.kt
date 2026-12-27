package dev.mycroblog.core.designsystem

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import dev.mycroblog.core.designsystem.post.ArticleBlocks
import dev.mycroblog.core.designsystem.post.BlocksText
import dev.mycroblog.core.model.BlockType
import dev.mycroblog.core.model.ContentBlock
import dev.mycroblog.core.model.PostContentParser
import dev.mycroblog.core.model.TextRun
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The lists and the rules of a text as they are laid out and read (#291). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "w400dp-h800dp-mdpi")
class ListTextTest {
    @get:Rule val compose = createComposeRule()

    private fun blocks(html: String) = PostContentParser.parseHtml(html, emptyList())

    private fun show(scale: Float = 1f, content: @Composable () -> Unit) = compose.setContent {
        CompositionLocalProvider(LocalDensity provides Density(1f, scale)) { MaterialTheme(content = content) }
    }

    /** The text that holds [part], as it is laid out. */
    private fun layout(part: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        compose.onNode(hasText(part, substring = true)).fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
        return results.single()
    }

    private fun TextLayoutResult.left(part: String) = getBoundingBox(layoutInput.text.text.indexOf(part)).left

    /** The text without the spaces that only place the marks. */
    private fun TextLayoutResult.words() = layoutInput.text.text.replace("\u2007", "").replace('\u00A0', ' ')

    @Test
    fun theTextSaysTheNumbersTheLevelsAndTheRules() {
        show {
            BlocksText(
                blocks(
                    "<ol start=\"9\"><li>one<ul><li>dot<ol><li>deep</li></ol></li></ul></li><li>two</li></ol><hr>end",
                ),
                emptyList(),
            )
        }
        assertEquals("9. oneLevel 2,• dotLevel 3,1. deep10. two\nSeparator\nend", layout("one").words())
    }

    @Test
    fun theTextsOfAListStartInOneLineAndFurtherInAtEachLevel() {
        val long = "word ".repeat(40)
        show {
            BlocksText(
                blocks("<ol start=\"9\"><li><p>nine $long</p><p>more</p><ul><li>inner</li></ul></li><li>ten</li></ol>"),
                emptyList(),
            )
        }
        val text = layout("nine")
        val nine = text.left("nine")
        assertEquals(nine, text.left("ten"), 1f)
        assertEquals(nine, text.left("more"), 1f)
        assertEquals(nine, text.getBoundingBox(text.getLineStart(1)).left, 1f)
        // An em further in, at 16 sp, but for the bullet that is not as wide as a digit and a dot.
        assertEquals(nine + 16f, text.left("inner"), 3f)
    }

    @Test
    fun aDeepListKeepsRoomForLargeText() {
        show(scale = 2f) {
            BlocksText(blocks("<ul><li>".repeat(9) + "a few words" + "</li></ul>".repeat(9)), emptyList())
        }
        val text = layout("a few")
        assertTrue(text.left("a few") < text.size.width / 2f)
    }

    @Test
    fun anArticleShowsThemToo() {
        show { ArticleBlocks(blocks("<p>before</p><hr><ol><li>one<ol><li>inner</li></ol></li></ol>"), emptyList()) }
        compose.onNodeWithContentDescription("Separator").assertIsDisplayed()
        assertEquals("1. one", layout("one").words())
        assertEquals("Level 2,1. inner", layout("inner").words())
    }

    @Test
    fun anItemStoredWithoutItsLevelIsABullet() {
        show { BlocksText(listOf(ContentBlock(BlockType.LIST_ITEM, listOf(TextRun("old")))), emptyList()) }
        assertEquals("• old", layout("old").words())
        compose.onNodeWithText("old", substring = true).assertIsDisplayed()
    }
}
