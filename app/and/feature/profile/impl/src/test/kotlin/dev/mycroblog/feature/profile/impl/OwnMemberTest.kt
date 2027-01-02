package dev.mycroblog.feature.profile.impl

import android.app.Application
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import dev.mycroblog.core.designsystem.AccountAccess
import dev.mycroblog.core.designsystem.LocalReaderActions
import dev.mycroblog.core.designsystem.ReaderActions
import dev.mycroblog.core.designsystem.RowDialogHost
import dev.mycroblog.core.model.Account
import dev.mycroblog.core.model.CommunityAction
import dev.mycroblog.core.model.CommunityDetails
import dev.mycroblog.core.model.CommunityItem
import dev.mycroblog.core.model.SignedInAccount
import dev.mycroblog.core.model.SocialFeed
import dev.mycroblog.core.model.SocialKind
import dev.mycroblog.core.model.SocialPage
import dev.mycroblog.core.model.SocialProfile
import dev.mycroblog.core.model.TextRun
import dev.mycroblog.core.model.TimelineFailure
import dev.mycroblog.core.model.TimelineLoad
import dev.mycroblog.feature.profile.api.ProfileFeedKey
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The reader among those who can be on a list of theirs. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class OwnMemberTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val members = SocialFeed(SocialKind.LIST_ACCOUNTS, "friends")
    private val me = person("me", "Mia")
    private val bob = person("bob", "Bob")
    private val people = compose.onAllNodes(isToggleable())
    private val mine = compose.onNode(isToggleable() and hasText("Mia", substring = true))

    private fun person(id: String, name: String) = Account(id, listOf(TextRun(name)), "@$id", null, emptyList(), null)

    private fun add(id: String, add: Boolean) = CommunityAction.Membership("friends", id, add)

    /** Opens the members of a list, which the reader is on when they are a [member], and there the choice of more. */
    private fun choosing(member: Boolean = false, profileRead: Boolean = true, test: (RecordedSocial) -> Unit) =
        Robolectric.buildActivity(SocialActivity::class.java).use { screen ->
            val activity = screen.setup().get()
            val onList = if (member) listOf(CommunityItem("me", CommunityDetails.Member, me, null)) else emptyList()
            val profile = SocialProfile(me, emptyList(), 1, 1, null, "Mia", null)
            activity.social.pages.value = buildMap {
                put(members, SocialPage(loaded = true, tools = onList))
                put(SocialFeed(SocialKind.FOLLOWING, "me"), SocialPage(loaded = true, accounts = listOf(bob)))
                if (profileRead) put(SocialFeed(SocialKind.ACCOUNT, "me"), SocialPage(loaded = true, profile = profile))
            }
            val account = SignedInAccount(READER.origin, "me", "me", "Mia")
            val actions = ReaderActions(account, {}, {}, {}, {}, {}, {}, {}, emptyFlow())
            val entries = entryProvider<NavKey> { communityEntries({ null }, { AccountAccess.SignedIn }, READER) {} }
            activity.setContent {
                MaterialTheme {
                    CompositionLocalProvider(LocalReaderActions provides actions) {
                        RowDialogHost { entries(ProfileFeedKey(SocialKind.LIST_ACCOUNTS, "friends")).Content() }
                    }
                }
            }
            // The floating button hides its text from the merged tree.
            compose.onNodeWithContentDescription("Add a member").performClick()
            test(activity.social)
        }

    @Test
    fun theReaderIsThereWithoutASearchAndAddsThemselves() = choosing { social ->
        people.assertCountEquals(2)
        people[0].assertIsOff().performClick()
        mine.assertIsOn()
        compose.runOnIdle { assertEquals(listOf<CommunityAction>(add("me", true)), social.managed) }
    }

    @Test
    fun aReaderOnTheListTakesThemselvesOut() = choosing(member = true) { social ->
        mine.assertIsOn().performClick()
        mine.assertIsOff()
        compose.runOnIdle { assertEquals(listOf<CommunityAction>(add("me", false)), social.managed) }
    }

    @Test
    fun theReaderIsThereBeforeTheirProfileWasRead() = choosing(profileRead = false) { social ->
        mine.performClick()
        compose.runOnIdle { assertEquals(listOf<CommunityAction>(add("me", true)), social.managed) }
    }

    @Test
    fun aServerThatDoesNotAllowItIsSaidToAndTheReaderIsNotOnTheList() = choosing { social ->
        social.outcome = TimelineLoad.Failed(TimelineFailure.NotOwnMember)
        mine.performClick()
        compose.onNodeWithText("This server does not allow you to add yourself to a list.", substring = true)
            .assertExists()
        compose.onNodeWithText("Follow this account to add it").assertDoesNotExist()
        // Asking again changes nothing.
        compose.onNodeWithText("Try again").assertDoesNotExist()
        mine.assertIsOff()
    }

    private fun search(text: String) {
        compose.onNode(hasSetTextAction()).performTextReplacement(text)
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
    }

    @Test
    fun aSearchFindsTheReaderOnlyByTheirName() = choosing {
        search("mi")
        mine.assertExists()
        search("bob")
        mine.assertDoesNotExist()
    }

    @Test
    fun theReaderIsFoundByTheirNameTheirUsernameAndTheirHandle() {
        val mia = person("anna", "Mia Smith")
        for (query in listOf("", "smith", "ANN", "@anna", "@anna@my.example", "anna@my")) {
            assertTrue(query, mia.matches(query, READER))
        }
        for (query in listOf("bob", "@anna@two.example", "my.example")) assertFalse(query, mia.matches(query, READER))
    }
}
