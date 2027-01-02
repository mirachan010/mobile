package dev.mycroblog.feature.timeline.impl

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import dev.mycroblog.core.model.Accounts
import dev.mycroblog.core.model.ArticleDraft
import dev.mycroblog.core.model.Notifications
import dev.mycroblog.core.model.PostDraft
import dev.mycroblog.core.model.SignedInAccount
import dev.mycroblog.core.model.Socials
import dev.mycroblog.core.model.ThreadStore
import dev.mycroblog.feature.timeline.api.ComposeKey
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What a person can add to a post with the controls of the composer. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w400dp-h800dp")
class ComposeScreenTest {
    @get:Rule val compose = createComposeRule()

    private val outbox = FakeOutbox()
    private val warning = hasSetTextAction() and hasText("Content warning")

    private fun open(
        key: ComposeKey = ComposeKey("https://my.example", "me"),
        inline: Boolean = false,
    ): ComposeViewModel {
        val accounts = object : Accounts by unused() {
            override val accounts = flowOf(listOf(SignedInAccount("https://my.example", "me", "me", "Me")))
        }
        val view = ComposeViewModel(
            key,
            outbox,
            accounts,
            unused<ThreadStore>(),
            unused<Notifications>(),
            FakeServer(),
            FakeComposer(),
            unused<Socials>(),
        )
        compose.setContent {
            MaterialTheme {
                if (inline) InlinePostEditorContent(view, onDrafts = {}) else ComposeRoute(view, onClose = {})
            }
        }
        compose.waitUntil(5_000) { view.draft != null }
        return view
    }

    private fun tapWarning() = compose.onNodeWithContentDescription("Content warning").performScrollTo().performClick()

    @Test
    fun anEmptyPostGetsAContentWarning() {
        val view = open()
        compose.onAllNodes(warning).assertCountEquals(0)
        tapWarning()
        compose.onNode(warning).assertIsFocused().performTextInput("Spoilers")
        compose.runOnIdle { view.edit(checkNotNull(view.draft).copy(text = "The end")) }
        compose.runOnIdle { view.send() }
        compose.waitUntil(5_000) { outbox.sent.isNotEmpty() }
        assertEquals("Spoilers", outbox.sent.single().spoilerText)
    }

    @Test
    fun theToolTakesTheWarningAway() {
        val view = open()
        tapWarning()
        compose.onNode(warning).performTextInput("Spoilers")
        tapWarning()
        compose.onAllNodes(warning).assertCountEquals(0)
        assertEquals("", view.draft?.spoilerText)
    }

    @Test
    fun aPostOnAnEventBoardGetsOneToo() {
        open(ComposeKey("https://my.example", "me", eventId = "party"))
        tapWarning()
        compose.onNode(warning).assertExists()
    }

    @Test
    fun inlinePostCanAddAndRemoveAContentWarning() {
        val view = open(inline = true)
        compose.onAllNodes(warning).assertCountEquals(0)
        compose.onNodeWithContentDescription("Post options").performClick()
        tapWarning()
        compose.onNode(warning).assertIsFocused().performTextInput("Spoilers")
        assertEquals("Spoilers", view.draft?.spoilerText)
        tapWarning()
        compose.onAllNodes(warning).assertCountEquals(0)
        assertEquals("", view.draft?.spoilerText)
    }

    @Test
    fun anArticleHasNoContentWarning() {
        outbox.drafts[null] = PostDraft("Text", article = ArticleDraft("Title"))
        open()
        compose.onAllNodesWithContentDescription("Content warning").assertCountEquals(0)
    }
}
