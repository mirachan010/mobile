package dev.mycroblog.feature.timeline.impl

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import dev.mycroblog.core.model.Account
import dev.mycroblog.core.model.ArticleDraft
import dev.mycroblog.core.model.Delivery
import dev.mycroblog.core.model.DeliveryKind
import dev.mycroblog.core.model.DraftFocus
import dev.mycroblog.core.model.DraftMedia
import dev.mycroblog.core.model.PostDraft
import dev.mycroblog.core.model.PostQuote
import dev.mycroblog.core.model.PostVisibility
import dev.mycroblog.feature.timeline.api.ComposeKey
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What the author of a published post can change of it in the editor that it opens in, and what is then sent. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w400dp-h1600dp")
class EditedPostScreenTest {
    @get:Rule(order = 0)
    val folder = TemporaryFolder()

    @get:Rule(order = 1)
    val compose = createComposeRule()

    private val outbox = FakeOutbox()
    private val server = FakeServer()
    private val author = Account("zoe", emptyList(), "@zoe", null, emptyList(), null)
    private val post = PostDraft("Old", visibility = PostVisibility.PUBLIC, editedPostId = "post")
    private val quoting = post.copy(quote = PostQuote("accepted", "quoted", author, "The quoted words"))
    private val attached = DraftMedia("old", "image/png", "A cat", "old", DraftFocus(), DraftFocus(), attached = true)
    private val question = "Remove the quote for good?"

    /** Both pictures are on the device, so that the editor can show either. */
    @Before
    fun keepPictures() {
        val png = folder.newFile("pixel.png").apply { writeBytes(Base64.getDecoder().decode(PIXEL)) }
        for (id in listOf(attached.id, "content://new")) outbox.files[id] = png
    }

    private fun edit(source: PostDraft): ComposeViewModel {
        server.source = source
        val view = composer(ComposeKey("https://my.example", "me", editPostId = "post"), outbox, server)
        compose.setContent { MaterialTheme { ComposeRoute(view, onClose = {}) } }
        compose.waitUntil(5_000) { view.draft != null }
        return view
    }

    private fun save(): PostDraft {
        compose.onNodeWithText("Save").performClick()
        compose.waitUntil(5_000) { outbox.sent.isNotEmpty() }
        assertEquals(Delivery(DeliveryKind.EDIT), outbox.queue.single().second)
        return outbox.sent.single()
    }

    private fun askToRemoveTheQuote() {
        compose.onNodeWithText("The quoted words").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Remove quote").performScrollTo().performClick()
        compose.onNodeWithText(question).assertExists()
    }

    private fun answer(label: String) =
        compose.onNode(hasText(label) and hasClickAction() and hasAnyAncestor(isDialog())).performClick()

    @Test
    fun theQuoteIsTakenAwayOnceTheAuthorConfirmsThatItIsForGood() {
        val view = edit(quoting)
        askToRemoveTheQuote()
        assertEquals(quoting.quote, view.draft?.quote)
        answer("Remove quote")
        compose.onNodeWithText(question).assertDoesNotExist()
        compose.onNodeWithText("The quoted words").assertDoesNotExist()
        assertTrue(save().removesQuote)
    }

    @Test
    fun aQuoteThatTheAuthorKeepsAfterAllStays() {
        edit(quoting)
        askToRemoveTheQuote()
        answer("Cancel")
        compose.onNodeWithText("The quoted words").assertExists()
        val sent = save()
        assertFalse(sent.removesQuote)
        assertEquals(quoting.quote, sent.quote)
    }

    @Test
    fun aQuoteWhosePostIsGoneCanBeTakenAwayToo() {
        edit(post.copy(quote = PostQuote("deleted")))
        compose.onNodeWithText("Remove quote").performScrollTo().performClick()
        answer("Remove quote")
        assertTrue(save().removesQuote)
    }

    @Test
    fun aPostWithoutAQuoteOffersNoneToRemove() {
        edit(post)
        compose.onAllNodesWithText("Remove quote").assertCountEquals(0)
        assertFalse(save().removesQuote)
    }

    private val focus = hasContentDescription("Focus point")

    private fun openPicture(name: String) {
        compose.onNodeWithContentDescription(name).performScrollTo().performClick()
        compose.onNode(hasText("Media description", substring = true)).assertExists()
    }

    private fun nudgeFocus(label: String) {
        val moves = SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions)
        val node = compose.onNode(focus and moves).fetchSemanticsNode()
        val move = node.config[SemanticsActions.CustomActions].single { it.label == label }
        compose.runOnIdle { assertTrue(move.action()) }
    }

    @Test
    fun aPictureThatThePostHasOffersNoFocusAndOneAddedInTheEditDoes() {
        val view = edit(post.copy(media = listOf(attached)))
        compose.runOnIdle { view.attach(listOf("content://new")) }
        openPicture("Photo 2")
        compose.onNode(focus).assertExists()
        nudgeFocus("Move right")
        compose.runOnIdle {
            val (old, new) = checkNotNull(view.draft).media
            assertEquals(attached, old)
            assertFalse(new.attached)
            assertTrue(checkNotNull(new.focus).x > 0)
        }
    }

    @Test
    fun aPictureThatThePostHasCanBeDescribedButNotFocused() {
        val view = edit(post.copy(media = listOf(attached)))
        openPicture("Photo 1")
        compose.onNode(focus).assertDoesNotExist()
        compose.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextReplacement("A black cat")
        assertEquals(listOf(attached.copy(description = "A black cat")), view.draft?.media)
    }

    @Test
    fun theCoverThatAnArticleHasOffersNoFocusEither() {
        edit(post.copy(article = ArticleDraft("Title"), media = listOf(attached)))
        openPicture("Photo 1")
        compose.onNode(focus).assertDoesNotExist()
    }

    private companion object {
        /** One pixel, as a PNG. */
        const val PIXEL =
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg=="
    }
}
