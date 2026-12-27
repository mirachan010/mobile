package dev.mycroblog.core.designsystem

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.mycroblog.core.designsystem.post.PostItem
import dev.mycroblog.core.model.Account
import dev.mycroblog.core.model.EventDate
import dev.mycroblog.core.model.LinkedPage
import dev.mycroblog.core.model.PostContentParser
import dev.mycroblog.core.model.PostCounts
import dev.mycroblog.core.model.PostLink
import dev.mycroblog.core.model.PostLinkCard
import dev.mycroblog.core.model.PostRecord
import dev.mycroblog.core.model.TextRun
import dev.mycroblog.core.model.TimelinePost
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The card of a page of the reader's own server that a post links to (#308). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w400dp-h1600dp-mdpi")
class LinkedPageCardTest {
    @get:Rule val compose = createComposeRule()

    private val opened = mutableListOf<Any>()
    private val browser = object : UriHandler {
        override fun openUri(uri: String) {
            opened += uri
        }
    }
    private val alice = Account("a", listOf(TextRun("Alice")), "@alice", null, emptyList(), null)
    private val bob = Account("b", listOf(TextRun("Bob")), "@bob", null, emptyList(), null)
    private val event = LinkedPage.Event("e", "Meetup", EventDate(0, 1), "UTC", "scheduled", alice)
    private val post = LinkedPage.Post("p", alice, excerpt = "What Alice wrote")

    private fun show(page: LinkedPage, path: String = "/x", signedIn: Boolean = true) = compose.setContent {
        val record = PostRecord(
            id = "1", accountId = "b", boostId = null, createdAt = 0, url = null, contentWarning = null,
            content = PostContentParser.parseHtml(
                "<p>Look at <a href=\"https://my.example$path\">this page</a></p>",
                emptyList(),
            ),
            sensitive = false, media = emptyList(), omittedMediaCount = 0, edited = false,
            counts = PostCounts(0, 0, 0), emojis = emptyList(), page = page,
            card = PostLinkCard("https://site.example/", "Another page", "", "", null, null),
        )
        CompositionLocalProvider(LocalUriHandler provides browser) {
            MaterialTheme {
                PostItem(
                    TimelinePost("1", null, bob, record),
                    true,
                    {},
                    false,
                    {},
                    onOpenQuote = { id: String -> opened.add(id) }.takeIf { signedIn }?.let { open -> { open(it) } },
                    onOpenLink = { link: PostLink ->
                        opened.add(link)
                    }.takeIf { signedIn }?.let { open -> { open(it) } },
                    origin = "https://my.example",
                )
            }
        }
    }

    private fun tap(text: String) = compose.onNode(hasText(text) and hasClickAction()).performClick()

    @Test
    fun anEventSaysThatItEndedAndOpensInPlaceOfItsLinkAndOfAnotherCard() {
        show(event, "/events/e")
        compose.onNodeWithText("Look at").assertExists()
        compose.onNodeWithText("Another page").assertDoesNotExist()
        for (part in listOf(
            "Event",
            "Ended",
            "Alice",
        )) {
            compose.onNode(hasText(part) and hasText("Meetup")).assertExists()
        }
        tap("Meetup")
        assertEquals(listOf(PostLink.Event("e")), opened)
    }

    @Test
    fun anEventWhoseDateIsVotedOnShowsNoTime() {
        show(event.copy(state = "unscheduled"))
        compose.onNode(hasText("Date poll open") and hasText("Meetup")).assertExists()
        compose.onNodeWithText("Ended").assertDoesNotExist()
        compose.onNodeWithText("Look at this page").assertExists()
    }

    @Test
    fun aRoomOpensUntilItHasEnded() {
        show(LinkedPage.Room("r", "Tea", open = true, host = alice, count = 3))
        compose.onNode(hasText("Alice") and hasText("3 participants")).assertExists()
        tap("Tea")
        assertEquals(listOf(PostLink.Room("r")), opened)
    }

    @Test
    fun anEndedRoomSaysSoAndLeadsNowhere() {
        show(LinkedPage.Room("r", "Tea", open = false))
        compose.onNodeWithText("Ended").assertExists()
        compose.onNodeWithText("Tea").assertHasNoClickAction()
        compose.onNodeWithText("Join").assertDoesNotExist()
    }

    @Test
    fun aPostOpensItsThread() {
        show(post)
        tap("What Alice wrote")
        assertEquals(listOf("p"), opened)
    }

    @Test
    fun aWarningStandsForTheTextOfThePost() {
        show(post.copy(title = "A title", warning = "Spoilers", excerpt = "", sensitive = true))
        compose.onNode(hasText("Article") and hasText("Spoilers")).assertExists()
        compose.onNodeWithText("A title", substring = true).assertDoesNotExist()
    }

    @Test
    fun sensitiveMediaAreNamedAndNotShown() {
        show(post.copy(sensitive = true))
        compose.onNode(hasText("Sensitive media") and hasText("What Alice wrote")).assertExists()
    }

    @Test
    fun aProfileOpens() {
        show(LinkedPage.Profile(alice, "Tea first."))
        compose.onNode(hasText("@alice") and hasText("Tea first.")).assertExists()
        tap("Tea first.")
        assertEquals(listOf(PostLink.Profile("a")), opened)
    }

    @Test
    fun withoutAnAccountAPageOpensOnTheWeb() {
        show(LinkedPage.Profile(alice, "Tea first."), signedIn = false)
        tap("Tea first.")
        assertEquals(listOf("https://my.example/@alice"), opened)
    }
}
