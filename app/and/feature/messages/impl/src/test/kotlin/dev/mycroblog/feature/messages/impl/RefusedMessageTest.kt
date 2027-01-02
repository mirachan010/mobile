package dev.mycroblog.feature.messages.impl

import android.app.Application
import android.content.ClipboardManager
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.mycroblog.core.designsystem.RowDialogHost
import dev.mycroblog.core.model.OutgoingPost
import dev.mycroblog.core.model.PostDraft
import dev.mycroblog.core.model.PostFailure
import dev.mycroblog.core.model.PostVisibility
import dev.mycroblog.core.model.ReaderContext
import dev.mycroblog.core.social.AppealDialogs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** A message that the automated review of the server refused, above the conversations. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w400dp-h800dp")
class RefusedMessageTest {
    @get:Rule val compose = createComposeRule()

    private val pages = mutableListOf<String>()
    private val done = mutableListOf<String>()
    private val clipboard = RuntimeEnvironment.getApplication().getSystemService(ClipboardManager::class.java)

    private fun show(decision: String?) {
        val draft = PostDraft("@bob Refused words", visibility = PostVisibility.DIRECT, refusalId = decision)
        val post = OutgoingPost("one", null, draft, 0, PostFailure.REJECTED, "Held for review")
        val browser = object : UriHandler {
            override fun openUri(uri: String) {
                pages += uri
            }
        }
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalUriHandler provides browser) {
                    RowDialogHost {
                        AppealDialogs(ReaderContext("https://my.example", "me")) { id -> post.takeIf { it.id == id } }
                        UnsentRow(post, edit = { done += "edit" }, retry = { done += "retry" })
                    }
                }
            }
        }
        compose.onNodeWithText("Held for review").assertExists()
    }

    private fun tap(label: String) = compose.onNodeWithText(label).performClick()

    private fun assertOpened() =
        assertEquals(listOf("https://my.example/settings/account/status/refused-posts/decision"), pages)

    @Test
    fun withADecisionItCanBeAppealedWithItsWordsCopied() {
        show("decision")
        tap("Appeal")
        compose.onNodeWithText("The server does not keep refused posts", substring = true).assertExists()
        compose.runOnIdle { assertEquals(emptyList<String>(), pages) }
        tap("Copy text and open")
        compose.runOnIdle {
            assertOpened()
            assertEquals("@bob Refused words", clipboard.primaryClip?.getItemAt(0)?.text.toString())
        }
    }

    @Test
    fun thePageOpensWithoutCopyingAnything() {
        show("decision")
        tap("Appeal")
        tap("Open only")
        compose.runOnIdle {
            assertOpened()
            assertNull(clipboard.primaryClip)
        }
    }

    @Test
    fun withoutADecisionItCanOnlyBeEditedSentAgainOrDiscarded() {
        show(null)
        compose.onAllNodesWithText("Appeal").assertCountEquals(0)
        compose.onNodeWithText("Discard").assertExists()
        tap("Edit")
        tap("Try again")
        compose.runOnIdle { assertEquals(listOf("edit", "retry"), done) }
    }
}
