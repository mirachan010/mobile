package dev.mycroblog.feature.profile.impl

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.mycroblog.core.designsystem.RowDialogHost
import dev.mycroblog.core.model.Account
import dev.mycroblog.core.model.ActionKind
import dev.mycroblog.core.model.CommunityAction
import dev.mycroblog.core.model.SocialFeed
import dev.mycroblog.core.model.SocialKind
import dev.mycroblog.core.model.SocialPage
import dev.mycroblog.core.model.SocialProfile
import dev.mycroblog.core.model.SocialRelation
import dev.mycroblog.core.model.TextRun
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What the menu of another account's profile offers in each relation to it, and what a choice sends. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w400dp-h1600dp")
class ProfileMenuTest {
    @get:Rule val compose = createComposeRule()

    private val social = RecordedSocial()
    private val following = SocialRelation(following = true)
    private val waiting = SocialRelation(requested = true)

    /** Opens the menu of Bob, who is on this server or a [remote] one. */
    private fun open(relation: SocialRelation, remote: Boolean = true) {
        val handle = if (remote) "@bob@two.example" else "@bob"
        val bob = Account("bob", listOf(TextRun("Bob")), handle, null, emptyList(), null)
        val profile = SocialProfile(bob, emptyList(), 1, 1, relation, "Bob", null)
        social.pages.value = mapOf(SocialFeed(SocialKind.ACCOUNT, "bob") to SocialPage(true, profile = profile))
        val model = social.model()
        compose.setContent {
            MaterialTheme { RowDialogHost { ProfileScreen(READER, "bob", null, model, null) {} } }
        }
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Private note").assertExists()
    }

    private fun choose(label: String) = compose.onNodeWithText(label).performClick()

    private fun assertSent(vararg actions: CommunityAction) =
        compose.runOnIdle { assertEquals(actions.toList(), social.managed) }

    @Test
    fun nobodyIsToldOfTheNewPostsOfARemoteAccountThatTheyDoNotFollow() {
        open(SocialRelation())
        compose.onAllNodesWithText("Notify me", substring = true).assertCountEquals(0)
    }

    @Test
    fun theNewPostsOfAFollowedRemoteAccountAreSubscribedTo() {
        open(following)
        choose("Notify me about posts")
        assertSent(CommunityAction.Subscribe("bob", true))
    }

    @Test
    fun whileAFollowWaitsForItsServerTheyAreAskedForWithIt() {
        open(waiting)
        choose("Notify me about posts once accepted")
        assertSent(CommunityAction.Subscribe("bob", true, withRequest = true))
    }

    @Test
    fun whatWasAskedForWithAFollowCanBeTakenBack() {
        open(waiting.copy(subscriptionAsked = true))
        compose.onAllNodesWithText("Notify me", substring = true).assertCountEquals(0)
        choose("Stop post notifications")
        compose.runOnIdle {
            val sent = social.managed.single() as CommunityAction.Subscribe
            assertEquals("bob" to false, sent.id to sent.subscribe)
        }
    }

    @Test
    fun aLocalAccountNeedsNoFollow() {
        open(SocialRelation(), remote = false)
        choose("Notify me about posts")
        assertSent(CommunityAction.Subscribe("bob", true))
    }

    /** The server notifies of a local account with or without a follow, so nothing waits for its answer. */
    @Test
    fun norDoesALocalAccountThatHasNotAcceptedYet() {
        open(waiting, remote = false)
        choose("Notify me about posts")
        assertSent(CommunityAction.Subscribe("bob", true))
    }

    @Test
    fun boostsAreHiddenWhileAFollowWaits() {
        open(waiting)
        choose("Hide boosts on Home")
        assertSent(CommunityAction.ShowBoosts("bob", false))
    }

    @Test
    fun hiddenBoostsAreShownAgainWhileItWaits() {
        open(waiting.copy(showBoosts = false))
        choose("Show boosts on Home")
        assertSent(CommunityAction.ShowBoosts("bob", true))
    }

    @Test
    fun withoutAFollowThereAreNoBoostsToHide() {
        open(SocialRelation())
        compose.onAllNodesWithText("boosts on Home", substring = true).assertCountEquals(0)
    }

    private fun duration(label: String) = compose.onNode(isSelectable() and hasText(label))
    private val notifications get() = compose.onNodeWithText("Also mute notifications")

    private fun mute(seconds: IntRange, notifications: Boolean) = compose.runOnIdle {
        val sent = social.acted.single()
        assertEquals(ActionKind.MUTE to "bob", sent.kind to sent.id)
        assertTrue("${sent.muteSeconds}", sent.muteSeconds in seconds)
        assertEquals(notifications, sent.hideNotifications)
    }

    @Test
    fun aMuteIsChangedFromWhatItIs() {
        val end = System.currentTimeMillis() + 2 * 3_600_000
        open(SocialRelation(muting = true, mutesNotifications = false, mutedUntil = end))
        choose("Change mute settings")
        notifications.assertIsOff().performClick()
        duration("1 day").performClick()
        choose("Save")
        mute(86_400..86_400, notifications = true)
    }

    @Test
    fun theEndOfAMuteStaysWhereOnlyItsNotificationsChange() {
        val end = System.currentTimeMillis() + 2 * 3_600_000
        open(SocialRelation(muting = true, mutesNotifications = false, mutedUntil = end))
        choose("Change mute settings")
        compose.onNode(hasText("Until ", substring = true) and !hasText("Until I unmute")).assertIsSelected()
        notifications.performClick()
        choose("Save")
        mute(7_100..7_200, notifications = true)
    }

    @Test
    fun aMuteWithoutAnEndStartsFromThat() {
        open(SocialRelation(muting = true, mutesNotifications = true))
        choose("Change mute settings")
        duration("Until I unmute").assertIsSelected()
        duration("1 hour").performClick()
        choose("Save")
        mute(3_600..3_600, notifications = true)
    }
}
