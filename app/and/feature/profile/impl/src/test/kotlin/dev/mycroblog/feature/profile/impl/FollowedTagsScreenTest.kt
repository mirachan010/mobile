package dev.mycroblog.feature.profile.impl

import android.app.Application
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import dev.mycroblog.core.designsystem.AccountAccess
import dev.mycroblog.core.designsystem.RowDialogHost
import dev.mycroblog.core.model.CommunityAction
import dev.mycroblog.core.model.CommunityDetails
import dev.mycroblog.core.model.CommunityItem
import dev.mycroblog.core.model.MAX_FOLLOWED_TAGS
import dev.mycroblog.core.model.SocialFeed
import dev.mycroblog.core.model.SocialKind
import dev.mycroblog.core.model.SocialPage
import dev.mycroblog.feature.profile.api.ProfileFeedKey
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Following a hashtag by its name, where the followed ones are listed. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w400dp-h800dp")
class FollowedTagsScreenTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val field = compose.onNode(hasSetTextAction())
    private val follow = compose.onNode(hasText("Follow") and hasClickAction())

    /** Opens the list of [followed] hashtags as the account tools do. */
    private fun opened(followed: List<String> = emptyList(), test: (RecordedSocial) -> Unit) =
        Robolectric.buildActivity(SocialActivity::class.java).use { screen ->
            val activity = screen.setup().get()
            val tags = followed.map { CommunityItem(it, CommunityDetails.Hashtag(it, following = true), null, null) }
            activity.social.pages.value =
                mapOf(SocialFeed(SocialKind.FOLLOWED_TAGS) to SocialPage(loaded = true, tools = tags))
            val entries = entryProvider<NavKey> { communityEntries({ null }, { AccountAccess.SignedIn }, READER) {} }
            activity.setContent {
                MaterialTheme {
                    RowDialogHost { entries(ProfileFeedKey(SocialKind.FOLLOWED_TAGS)).Content() }
                }
            }
            test(activity.social)
        }

    @Test
    fun aHashtagThatNoPostHasUsedYetIsFollowedByItsName() = opened { social ->
        compose.onNodeWithText("You can follow a hashtag that no post has used yet.").assertExists()
        for (typed in listOf("brandnew", "#猫")) {
            field.performTextReplacement(typed)
            follow.assertIsEnabled().performClick()
        }
        compose.runOnIdle {
            assertEquals(listOf("brandnew", "猫").map { CommunityAction.Hashtag(it, true) }, social.managed)
        }
    }

    @Test
    fun whatIsNoHashtagIsNotSentAndTheFieldSaysWhy() = opened { social ->
        follow.assertIsNotEnabled()
        for (typed in listOf("2026", "two words")) {
            field.performTextReplacement(typed)
            compose.onNodeWithText("Use letters, digits and underscores, with at least one letter.").assertExists()
            follow.assertIsNotEnabled()
        }
        compose.runOnIdle { assertEquals(emptyList<CommunityAction>(), social.managed) }
    }

    @Test
    fun atTheLimitTheListSaysThatOneHasToGoFirst() = opened(List(MAX_FOLLOWED_TAGS) { "tag$it" }) {
        compose.onNodeWithText("The limit of followed hashtags is 100.", substring = true).assertExists()
        follow.assertIsNotEnabled()
    }
}
