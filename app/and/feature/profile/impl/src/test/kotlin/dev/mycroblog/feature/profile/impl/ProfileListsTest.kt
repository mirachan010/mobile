package dev.mycroblog.feature.profile.impl

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.navigation3.runtime.NavKey
import dev.mycroblog.core.designsystem.RowDialogHost
import dev.mycroblog.core.model.Account
import dev.mycroblog.core.model.CommunityAction
import dev.mycroblog.core.model.CommunityDetails
import dev.mycroblog.core.model.CommunityItem
import dev.mycroblog.core.model.ProfileDetails
import dev.mycroblog.core.model.ProfileEvent
import dev.mycroblog.core.model.ProfileScope
import dev.mycroblog.core.model.SocialFeed
import dev.mycroblog.core.model.SocialKind
import dev.mycroblog.core.model.SocialPage
import dev.mycroblog.core.model.SocialProfile
import dev.mycroblog.core.model.SocialRelation
import dev.mycroblog.core.model.TextRun
import dev.mycroblog.feature.events.api.AccountEventsKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What a profile leads to: the events of the account, its posts without boosts, and the lists it is on. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w400dp-h1600dp")
class ProfileListsTest {
    @get:Rule val compose = createComposeRule()

    private val social = RecordedSocial()
    private val opened = mutableListOf<NavKey>()

    private fun open(
        id: String = "bob",
        handle: String = "@$id",
        relation: SocialRelation? = SocialRelation(),
        details: ProfileDetails = ProfileDetails(),
    ) {
        val account = Account(id, listOf(TextRun("Someone")), handle, null, emptyList(), null)
        val profile = SocialProfile(account, emptyList(), 1, 1, relation, "Someone", null, details)
        social.pages.value += SocialFeed(SocialKind.ACCOUNT, id) to SocialPage(true, profile = profile)
        val model = social.model()
        compose.setContent {
            MaterialTheme { RowDialogHost { ProfileScreen(READER, id, null, model, null) { opened += it } } }
        }
    }

    private fun tap(label: String) = compose.onNodeWithText(label).performClick()

    private fun menu() {
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Featured hashtags").assertExists()
    }

    private fun assertOpened(key: NavKey) = compose.runOnIdle { assertEquals(listOf(key), opened) }

    @Test
    fun theMenuLeadsToTheEventsOfAnAccountOfThisServer() {
        open()
        menu()
        tap("Events")
        assertOpened(AccountEventsKey("bob", "@bob"))
    }

    @Test
    fun theMenuLeadsToTheReadersOwnEventsToo() {
        open("me", relation = null)
        menu()
        tap("Events")
        assertOpened(AccountEventsKey("me", "@me"))
    }

    @Test
    fun besideTheNextEventsAreAllOfThem() {
        open(details = ProfileDetails(events = listOf(ProfileEvent("party", "Party", null))))
        compose.onNodeWithText("All events").performScrollTo().performClick()
        assertOpened(AccountEventsKey("bob", "@bob"))
    }

    private fun assertNoEvents() {
        menu()
        compose.onAllNodesWithText("Events").assertCountEquals(0)
    }

    @Test
    fun theServerKnowsNoEventsOfARemoteAccount() {
        open(handle = "@bob@two.example")
        assertNoEvents()
    }

    @Test
    fun norAreThoseOfABlockedAccountOffered() {
        open(relation = SocialRelation(blocking = true))
        assertNoEvents()
    }

    @Test
    fun norThoseOfAnAccountThatIsNotAvailable() {
        open(details = ProfileDetails(unavailable = true))
        assertNoEvents()
    }

    private fun posts(scope: ProfileScope, withoutBoosts: Boolean) =
        SocialFeed(SocialKind.PROFILE, "bob", scope, withoutBoosts = withoutBoosts)

    private fun filter() = compose.onNodeWithContentDescription("Filter posts")

    private fun lists() = social.loaded.filter { it.kind == SocialKind.PROFILE }.distinct()

    @Test
    fun theBoostsAreLeftOutOfThePostsAndBackAgain() {
        open()
        compose.runOnIdle { assertEquals(listOf(posts(ProfileScope.POSTS, false)), lists()) }
        filter().performClick()
        tap("Without boosts")
        compose.runOnIdle { assertEquals(posts(ProfileScope.POSTS, true), lists().last()) }
        filter().assert(hasStateDescription("Without boosts"))
        compose.runOnIdle { social.loaded.clear() }
        tap("Include replies")
        compose.runOnIdle { assertEquals(listOf(posts(ProfileScope.REPLIES, true)), lists()) }
        filter().performClick()
        tap("Without boosts")
        compose.runOnIdle { assertEquals(posts(ProfileScope.REPLIES, false), lists().last()) }
    }

    @Test
    fun articlesHoldNoBoostsToLeaveOut() {
        open()
        filter().performClick()
        tap("Without boosts")
        compose.runOnIdle { social.loaded.clear() }
        compose.onNodeWithText("Articles").performScrollTo().performClick()
        filter().assertIsNotEnabled()
        compose.runOnIdle { assertEquals(listOf(posts(ProfileScope.ARTICLES, false)), lists()) }
    }

    private fun onList(member: Boolean) {
        val friends = CommunityItem("friends", CommunityDetails.NamedList("Friends", 3, member), null, null)
        social.pages.value = mapOf(SocialFeed(SocialKind.LISTS, "me") to SocialPage(true, tools = listOf(friends)))
        open("me", relation = null)
        menu()
        tap("Add to or remove from lists")
        tap("Friends")
        val change = CommunityAction.Membership("friends", "me", !member)
        compose.runOnIdle { assertEquals(listOf<CommunityAction>(change), social.managed) }
    }

    @Test
    fun theReaderAddsThemselvesToAListFromTheirProfile() = onList(member = false)

    @Test
    fun theReaderTakesThemselvesOutOfAListThere() = onList(member = true)

    @Test
    fun someoneNotFollowedIsOnNoList() {
        open()
        menu()
        assertTrue(compose.onAllNodesWithText("lists", substring = true).fetchSemanticsNodes().isEmpty())
    }
}
