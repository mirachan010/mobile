package dev.mycroblog.core.designsystem

import android.app.Application
import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Mail
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import dev.mycroblog.core.designsystem.post.PostItem
import dev.mycroblog.core.designsystem.post.icon
import dev.mycroblog.core.model.Account
import dev.mycroblog.core.model.PostContentParser
import dev.mycroblog.core.model.PostCounts
import dev.mycroblog.core.model.PostQuote
import dev.mycroblog.core.model.PostRecord
import dev.mycroblog.core.model.PostVisibility
import dev.mycroblog.core.model.TextRun
import dev.mycroblog.core.model.TimelinePost
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A post says who sees it and what the reader's reply or boost waits for, wherever it is shown (#288). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w400dp-h800dp-mdpi")
class PostAudienceTest {
    @get:Rule val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val bob = Account("2", listOf(TextRun("Bob")), "@bob", null, emptyList(), null)
    private val record = PostRecord(
        id = "1", accountId = "2", boostId = null, createdAt = 0, url = null, contentWarning = null,
        content = PostContentParser.parsePlainText("the post", emptyList()), sensitive = false, media = emptyList(),
        omittedMediaCount = 0, edited = false, counts = PostCounts(0, 0, 0), emojis = emptyList(),
    )
    private var post by mutableStateOf(record)
    private var compact by mutableStateOf(false)
    private var focused by mutableStateOf(false)
    private var contentOpen by mutableStateOf(true)

    private fun show() = compose.setContent {
        MaterialTheme {
            PostItem(
                TimelinePost("1", null, bob, post),
                contentOpen,
                {},
                true,
                {},
                focused = focused,
                compact = compact,
            )
        }
    }

    /** What the element with [text] says of its icons. */
    private fun icons(text: String): List<String> = compose.onNode(hasText(text, substring = true)).fetchSemanticsNode()
        .config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()

    private val names = mapOf(
        PostVisibility.PUBLIC to "Public",
        PostVisibility.LOCAL to "Local",
        PostVisibility.UNLISTED to "Unlisted",
        PostVisibility.PRIVATE to "Followers",
        PostVisibility.DIRECT to "Mentioned accounts",
    )

    @Test
    fun theLineOfTheAuthorNamesTheAudienceInEveryList() {
        show()
        for (layout in listOf(false, true)) {
            compact = layout
            for (visibility in PostVisibility.entries) {
                post = record.copy(visibility = visibility)
                assertEquals(listOf(names.getValue(visibility)), icons("@bob"))
            }
        }
    }

    @Test
    fun everyVisibilityHasItsOwnIconAndADirectPostTheLetterOfTheMessages() {
        assertEquals(PostVisibility.entries.size, PostVisibility.entries.map { it.icon.name }.toSet().size)
        assertEquals(Icons.Outlined.Mail.name, PostVisibility.DIRECT.icon.name)
    }

    @Test
    fun theOpenedPostNamesItBesideItsFullTime() {
        focused = true
        post = record.copy(visibility = PostVisibility.PRIVATE)
        show()
        assertEquals(emptyList<String>(), icons("@bob"))
        assertEquals(listOf("Followers"), icons("1970"))
    }

    @Test
    fun aPostOnTheBoardOfAnEventNamesTheBoard() {
        post = record.copy(visibility = PostVisibility.DIRECT, eventId = "event")
        show()
        assertEquals(listOf("Event board"), icons("@bob"))
    }

    @Test
    fun aPostStoredWithoutItsAudienceNamesNone() {
        show()
        assertEquals(emptyList<String>(), icons("@bob"))
    }

    @Test
    fun aQuotedPostNamesItsOwn() {
        val quoted = record.copy(id = "3", visibility = PostVisibility.UNLISTED)
        val carol = Account("4", listOf(TextRun("Carol")), "@carol", null, emptyList(), null)
        post = record.copy(visibility = PostVisibility.PUBLIC, quote = PostQuote.from("accepted", quoted, carol))
        show()
        compose.onNode(hasContentDescription("Unlisted")).assertIsDisplayed()
        assertEquals(listOf("Public"), icons("@bob"))
    }

    @Test
    fun whatTheReaderWaitsForIsSaidInEveryLayoutAndUnderAContentWarning() {
        val notes = mapOf(
            R.string.post_reply_waiting to record.copy(pendingApproval = true),
            R.string.post_reply_declined to record.copy(declinedApproval = true),
            R.string.post_boost_waiting to record.copy(pendingBoost = true),
        )
        show()
        for (layout in listOf(Triple(false, false, true), Triple(true, false, true), Triple(false, true, true)) +
            Triple(false, false, false)) {
            compact = layout.first
            focused = layout.second
            contentOpen = layout.third
            for ((note, waiting) in notes) {
                post = waiting.copy(contentWarning = listOf(TextRun("Spoilers")).takeIf { !contentOpen })
                compose.onNodeWithText(context.getString(note)).assertIsDisplayed()
                for (other in notes.keys - note) {
                    compose.onNodeWithText(context.getString(other)).assertDoesNotExist()
                }
            }
            post = record
            for (note in notes.keys) compose.onNodeWithText(context.getString(note)).assertDoesNotExist()
        }
    }
}
