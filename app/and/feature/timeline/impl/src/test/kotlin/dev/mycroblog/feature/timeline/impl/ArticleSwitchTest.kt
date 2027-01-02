package dev.mycroblog.feature.timeline.impl

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import dev.mycroblog.core.model.ArticleDraft
import dev.mycroblog.core.model.DraftMedia
import dev.mycroblog.core.model.PostDraft
import dev.mycroblog.feature.timeline.api.ComposeKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** When the options of a post offer to make it an article, and what becomes of what was written. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w400dp-h800dp")
class ArticleSwitchTest {
    @get:Rule val compose = createComposeRule()

    private val outbox = FakeOutbox()
    private val switch = hasText("Write an article") and isToggleable()
    private val question = "Turn this article into a post?"
    private val picture = DraftMedia("one", "image/png", "A cat")
    private val shared = PostDraft("Look", incoming = true)

    /** Opens the options of the editor of [draft], which another app shared where it is incoming. */
    private fun options(draft: PostDraft): ComposeViewModel {
        val share = "share:1".takeIf { draft.incoming }
        outbox.drafts[share] = draft
        val view = composer(ComposeKey("https://my.example", "me", shareId = share), outbox)
        compose.setContent { MaterialTheme { ComposeRoute(view, onClose = {}) } }
        compose.waitUntil(5_000) { view.draft != null }
        compose.onNodeWithContentDescription("Post options").performClick()
        compose.onNodeWithText("Who can interact").assertExists()
        return view
    }

    // The sheet is drawn in a window of its own, which the test cannot touch before it has come up.
    private fun flip() = compose.onNode(switch).performScrollTo().performSemanticsAction(SemanticsActions.OnClick)

    private fun answer(label: String) =
        compose.onNode(hasText(label) and hasClickAction() and hasAnyAncestor(isDialog())).performClick()

    @Test
    fun sharedTextBecomesAnArticle() {
        val view = options(shared)
        compose.onNode(switch).assertIsOff()
        flip()
        compose.onNode(hasSetTextAction() and hasText("Title", substring = true)).performTextInput("A title")
        compose.runOnIdle { view.send() }
        compose.waitUntil(5_000) { outbox.sent.isNotEmpty() }
        assertEquals("Look" to ArticleDraft("A title"), outbox.sent.single().let { it.text to it.article })
    }

    @Test
    fun theOnePictureOfAPostBecomesTheCoverAndBack() {
        val view = options(shared.copy(media = listOf(picture), sensitive = true))
        val before = view.draft
        flip()
        compose.runOnIdle {
            assertEquals(ArticleDraft(), view.draft?.article)
            assertEquals(listOf(picture), view.draft?.media)
            assertEquals(true, view.draft?.sensitive)
        }
        compose.onNodeWithText("Cover").assertExists()
        // Nothing of the article was written yet, so there is nothing to ask about.
        flip()
        compose.onNodeWithText(question).assertDoesNotExist()
        compose.runOnIdle { assertEquals(before, view.draft) }
    }

    @Test
    fun anArticleWithACoverTurnsBackIntoAPostOnceThePersonConfirms() {
        val view = options(PostDraft("Body", article = ArticleDraft("Title"), media = listOf(picture)))
        compose.onNode(switch).assertIsOn()
        flip()
        compose.onNodeWithText(question).assertExists()
        assertEquals(ArticleDraft("Title"), view.draft?.article)
        answer("Cancel")
        assertEquals(ArticleDraft("Title"), view.draft?.article)
        flip()
        answer("Turn into a post")
        compose.runOnIdle { view.send() }
        compose.waitUntil(5_000) { outbox.sent.isNotEmpty() }
        val sent = outbox.sent.single()
        assertNull(sent.article)
        assertEquals("Body" to listOf(picture), sent.text to sent.media)
    }

    /** An article has no content warning, and the switch would have to drop what the person wrote. */
    @Test
    fun aPostWithAContentWarningIsNotOfferedToBecomeOne() {
        options(shared.copy(spoilerText = "Spoilers"))
        compose.onAllNodes(switch).assertCountEquals(0)
    }

    @Test
    fun norIsOneWithMoreThanOnePicture() {
        options(shared.copy(media = listOf(picture, picture.copy(id = "two"))))
        compose.onAllNodes(switch).assertCountEquals(0)
    }
}
