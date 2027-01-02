package dev.mycroblog.feature.events.impl

import android.app.Application
import android.content.ClipboardManager
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.mycroblog.core.designsystem.RowDialogHost
import dev.mycroblog.core.model.OutgoingPost
import dev.mycroblog.core.model.PostDraft
import dev.mycroblog.core.model.PostFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** A post that the automated review of the server kept from the board of an event. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w400dp-h800dp")
class RefusedBoardPostTest {
    @get:Rule val compose = createComposeRule()

    private val pages = mutableListOf<String>()
    private val clipboard = RuntimeEnvironment.getApplication().getSystemService(ClipboardManager::class.java)

    private fun open(decision: String?) {
        val draft = PostDraft("Refused words", eventId = "party", refusalId = decision)
        val post = OutgoingPost("one", null, draft, 0, PostFailure.REJECTED, "Held for review")
        val screen = EventScreen(READER, RecordedEvents().model(listOf(post)), null) {}
        val browser = object : UriHandler {
            override fun openUri(uri: String) {
                pages += uri
            }
        }
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalUriHandler provides browser) { RowDialogHost { screen.Board("party") } }
            }
        }
        compose.onNodeWithText("Refused words").assertExists()
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Discard").assertExists()
    }

    @Test
    fun withADecisionItCanBeAppealedWithItsWordsCopied() {
        open("decision")
        compose.onNodeWithText("Appeal").performClick()
        compose.onNodeWithText("The server does not keep refused posts", substring = true).assertExists()
        compose.runOnIdle {
            assertEquals(emptyList<String>(), pages)
            assertNull(clipboard.primaryClip)
        }
        compose.onNodeWithText("Copy text and open").performClick()
        compose.runOnIdle {
            assertEquals(listOf("https://my.example/settings/account/status/refused-posts/decision"), pages)
            assertEquals("Refused words", clipboard.primaryClip?.getItemAt(0)?.text.toString())
        }
    }

    @Test
    fun withoutADecisionThereIsNoAppeal() {
        open(null)
        compose.onAllNodesWithText("Appeal").assertCountEquals(0)
    }
}
