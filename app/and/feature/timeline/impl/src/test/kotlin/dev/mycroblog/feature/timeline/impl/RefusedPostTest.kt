package dev.mycroblog.feature.timeline.impl

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.mycroblog.core.designsystem.RowDialogHost
import dev.mycroblog.core.model.OutgoingPost
import dev.mycroblog.core.model.PostDraft
import dev.mycroblog.core.model.PostFailure
import dev.mycroblog.core.model.ReaderContext
import dev.mycroblog.core.model.SocialActions
import dev.mycroblog.feature.timeline.api.ComposeKey
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The row of a post that the automated review of the server refused. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class RefusedPostTest {
    @get:Rule val compose = createComposeRule()
    private val context = ReaderContext("https://my.example", "me")
    private val post = OutgoingPost("one", null, PostDraft("Refused words"), 0, PostFailure.REJECTED, "Held for review")
    private val opened = mutableListOf<ComposeKey>()

    /** What everything that can be tapped says, without the button that opens the menu. */
    private fun choices() = compose.onAllNodes(hasClickAction()).fetchSemanticsNodes()
        .mapNotNull { it.config.getOrNull(SemanticsProperties.Text)?.joinToString() }.toSet()

    /** No page of the server takes the appeal of an app, so the row leads to none. */
    @Test
    fun itSaysWhyAndCanBeEditedOrDiscardedButNotAppealed() {
        val model = OutboxViewModel(FakeOutbox(), unused<SocialActions>())
        compose.setContent {
            MaterialTheme { RowDialogHost { OutgoingRow(context, post, model, { opened += it }) } }
        }
        compose.onNodeWithContentDescription("More options").performClick()
        assertEquals(setOf("Unsent, Refused words, Held for review", "Edit", "Retry", "Discard"), choices())
        compose.onNodeWithText("Edit").performClick()
        compose.runOnIdle { assertEquals(listOf("unsent:one"), opened.map { it.recoveryId }) }
    }
}
