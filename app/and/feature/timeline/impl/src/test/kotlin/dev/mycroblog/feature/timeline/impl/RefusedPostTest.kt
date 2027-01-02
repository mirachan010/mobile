package dev.mycroblog.feature.timeline.impl

import android.app.Application
import android.content.ClipboardManager
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.mycroblog.core.designsystem.RowDialogHost
import dev.mycroblog.core.model.ArticleDraft
import dev.mycroblog.core.model.OutgoingPost
import dev.mycroblog.core.model.PostDraft
import dev.mycroblog.core.model.PostFailure
import dev.mycroblog.core.model.PostOutbox
import dev.mycroblog.core.model.ReaderContext
import dev.mycroblog.core.model.SocialActions
import dev.mycroblog.feature.timeline.api.ComposeKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The row of a post that the automated review of the server refused. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class RefusedPostTest {
    @get:Rule val compose = createComposeRule()
    private val context = ReaderContext("https://my.example", "me")
    private val opened = mutableListOf<ComposeKey>()
    private val pages = mutableListOf<String>()
    private val clipboard =
        RuntimeEnvironment.getApplication().getSystemService(ClipboardManager::class.java)

    private fun show(draft: PostDraft) {
        val post = OutgoingPost("one", null, draft, 0, PostFailure.REJECTED, "Held for review")
        val outbox = object : PostOutbox by FakeOutbox() {
            override fun observe(context: ReaderContext): Flow<List<OutgoingPost>> = flowOf(listOf(post))
        }
        val model = OutboxViewModel(outbox, unused<SocialActions>())
        val browser = object : UriHandler {
            override fun openUri(uri: String) {
                pages += uri
            }
        }
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalUriHandler provides browser) {
                    RowDialogHost {
                        OutgoingDialogs(context, model)
                        OutgoingRow(context, post, model, { opened += it })
                    }
                }
            }
        }
        compose.onNodeWithContentDescription("More options").performClick()
    }

    /** What everything that can be tapped says, without the button that opens the menu. */
    private fun choices() = compose.onAllNodes(hasClickAction()).fetchSemanticsNodes()
        .mapNotNull { it.config.getOrNull(SemanticsProperties.Text)?.joinToString() }.toSet()

    private fun choose(label: String) = compose.onNodeWithText(label).performClick()

    @Test
    fun withoutADecisionItSaysWhyAndCanBeEditedOrDiscardedButNotAppealed() {
        show(PostDraft("Refused words"))
        assertEquals(setOf("Unsent, Refused words, Held for review", "Edit", "Retry", "Discard"), choices())
        choose("Edit")
        compose.runOnIdle { assertEquals(listOf("unsent:one"), opened.map { it.recoveryId }) }
    }

    @Test
    fun withADecisionItsWordsAreCopiedAndThePageOfTheAppealOpens() {
        show(PostDraft("Refused words", spoilerText = "Careful", refusalId = "decision"))
        choose("Appeal")
        compose.runOnIdle { assertEquals(emptyList<String>(), pages) }
        choose("Copy text and open")
        compose.runOnIdle {
            assertEquals(listOf("https://my.example/settings/account/status/refused-posts/decision"), pages)
            assertEquals("Careful\n\nRefused words", clipboard.primaryClip?.getItemAt(0)?.text.toString())
        }
    }

    @Test
    fun thePageOpensWithoutCopyingAnything() {
        show(PostDraft("Refused words", refusalId = "decision"))
        choose("Appeal")
        choose("Open only")
        compose.runOnIdle {
            assertEquals(listOf("https://my.example/settings/account/status/refused-posts/decision"), pages)
            assertNull(clipboard.primaryClip)
        }
    }

    @Test
    fun anArticleIsCopiedWithItsTitleAndSummary() {
        val article = ArticleDraft("Title", "Summary", "tag")
        assertEquals("Title\n\nSummary\n\nBody", refusedText(PostDraft("Body", article = article)))
        assertEquals("Title\n\nBody", refusedText(PostDraft("Body", article = article.copy(summary = ""))))
    }
}
