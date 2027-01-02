package dev.mycroblog.feature.search.impl

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.navigation3.runtime.NavKey
import dev.mycroblog.core.designsystem.RowDialogHost
import dev.mycroblog.core.model.Account
import dev.mycroblog.core.model.FoundPost
import dev.mycroblog.core.model.SocialFeed
import dev.mycroblog.core.model.SocialKind
import dev.mycroblog.core.model.SocialPage
import dev.mycroblog.core.model.TextRun
import dev.mycroblog.core.model.TimelineFailure
import dev.mycroblog.feature.profile.api.AccountProfileKey
import dev.mycroblog.feature.timeline.api.ThreadKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The address of a post in the search field. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w400dp-h800dp")
class SearchAddressTest {
    @get:Rule val compose = createComposeRule()

    private val search = RecordedSearch()
    private val posts = RecordedAddresses()
    private val opened = mutableListOf<NavKey>()
    private val field = compose.onNode(hasSetTextAction())
    private val offer get() = compose.onNodeWithText("Open this address")
    private val accountsThere = SocialFeed(SocialKind.SEARCH_ACCOUNTS, ADDRESS, resolve = true)

    @Before
    fun open() {
        val model = search.model()
        val addresses = AddressViewModel(posts)
        compose.setContent {
            MaterialTheme { RowDialogHost { SearchScreen(READER, model, addresses, null) { opened += it } } }
        }
    }

    /** Lets more time pass than the search waits for the next letter. */
    private fun typed() {
        compose.mainClock.advanceTimeBy(5_000)
        compose.waitForIdle()
    }

    private fun assertOpened(key: NavKey) = compose.runOnIdle { assertEquals(listOf(key), opened) }

    @Test
    fun nothingIsAskedForAnAddressBeforeTheReaderOpensIt() {
        compose.onNodeWithText("Or paste the address of a post.", substring = true).assertExists()
        posts.result = FoundPost.Found("post")
        field.performTextInput(" $ADDRESS ")
        typed()
        compose.onNodeWithText(ADDRESS).assertExists()
        compose.runOnIdle {
            assertTrue("${posts.asked}", posts.asked.isEmpty())
            assertTrue("${search.loaded}", search.loaded.none { "two.example" in it.value })
            assertTrue(opened.isEmpty())
        }
        offer.performClick()
        assertOpened(ThreadKey(READER, "post"))
        assertEquals(listOf(ADDRESS), posts.asked)
    }

    @Test
    fun theSearchKeyOpensItToo() {
        posts.result = FoundPost.Found("post")
        field.performTextInput(ADDRESS)
        field.performImeAction()
        assertOpened(ThreadKey(READER, "post"))
        assertEquals(listOf(ADDRESS), posts.asked)
    }

    @Test
    fun whereNeitherAPostNorAnAccountIsTheAppSaysSo() {
        field.performTextInput(ADDRESS)
        offer.performClick()
        compose.onNodeWithText("No post at this address").assertExists()
        compose.runOnIdle {
            assertEquals(listOf(accountsThere), search.loaded.filter { "two.example" in it.value })
            assertTrue(opened.isEmpty())
        }
    }

    @Test
    fun theAccountAtAnAddressIsOfferedInPlaceOfAPost() {
        val bob = Account("bob", listOf(TextRun("Bob")), "@bob@two.example", null, emptyList(), null)
        search.pages.value = mapOf(accountsThere to SocialPage(loaded = true, accounts = listOf(bob)))
        field.performTextInput(ADDRESS)
        offer.performClick()
        compose.onNodeWithText("No post at this address").assertDoesNotExist()
        compose.onNodeWithText("Bob").performClick()
        assertOpened(AccountProfileKey("bob"))
    }

    @Test
    fun aServerThatDoesNotAnswerIsToldApartAndAskedAgain() {
        posts.result = FoundPost.Failed(TimelineFailure.NoAnswer)
        field.performTextInput(ADDRESS)
        offer.performClick()
        compose.onNodeWithText("The server did not answer.", substring = true).assertExists()
        compose.onNodeWithText("No post at this address").assertDoesNotExist()
        posts.result = FoundPost.Found("post")
        compose.onNodeWithText("Try again").performClick()
        assertOpened(ThreadKey(READER, "post"))
        assertEquals(listOf(ADDRESS, ADDRESS), posts.asked)
    }

    @Test
    fun anotherAddressIsOfferedAnew() {
        field.performTextInput(ADDRESS)
        offer.performClick()
        field.performTextReplacement("$ADDRESS/2")
        compose.onNodeWithText("No post at this address").assertDoesNotExist()
        offer.assertExists()
        assertEquals(listOf(ADDRESS), posts.asked)
    }

    @Test
    fun anythingElseIsSearchedForAsItIsTyped() {
        field.performTextInput("cats")
        typed()
        offer.assertDoesNotExist()
        compose.runOnIdle {
            assertTrue("${search.loaded}", SocialFeed(SocialKind.SEARCH_ACCOUNTS, "cats") in search.loaded)
            assertTrue(posts.asked.isEmpty())
        }
    }

    private companion object {
        const val ADDRESS = "https://two.example/@bob/1"
    }
}
