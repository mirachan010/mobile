package dev.mycroblog.feature.settings.impl

import android.app.Application
import android.content.Intent
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import dev.mycroblog.core.model.AccountPreferences
import dev.mycroblog.core.model.AccountTools
import dev.mycroblog.core.model.Accounts
import dev.mycroblog.core.model.DisplayOptions
import dev.mycroblog.core.model.Notifications
import dev.mycroblog.core.model.PostVisibility
import dev.mycroblog.core.model.PreferenceChange
import dev.mycroblog.core.model.ReaderContext
import dev.mycroblog.core.model.ReaderSource
import dev.mycroblog.core.model.ShownContext
import dev.mycroblog.core.model.SignedInAccount
import dev.mycroblog.core.model.defaultAudiences
import java.lang.reflect.Proxy
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** What the settings of an account offer, and what a choice sends. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w400dp-h1600dp")
class AccountControlsTest {
    @get:Rule val compose = createComposeRule()

    private val me = SignedInAccount("https://my.example", "me", "me", "Me")
    private val tags = mutableListOf<List<String>>()
    private val changes = mutableListOf<PreferenceChange>()
    private var singleUser = false
    private val tools = object : AccountTools by unused() {
        override suspend fun featuredTags(context: ReaderContext) = listOf("cats", "dogs", "birds")
        override suspend fun setFeaturedTags(context: ReaderContext, tags: List<String>) =
            tags.also { this@AccountControlsTest.tags += it }

        override suspend fun preferences(context: ReaderContext) = AccountPreferences(
            emptyMap(),
            PostVisibility.PUBLIC,
            null,
            false,
            DisplayOptions(),
            defaultAudiences(singleUser),
        )

        override suspend fun change(context: ReaderContext, change: PreferenceChange): AccountPreferences {
            changes += change
            return change.applyTo(preferences(context))
        }
    }

    private inline fun <reified T : Any> unused(): T = T::class.java.cast(
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
            error("${method.name} is not expected")
        },
    )!!

    private fun model() =
        AccountToolsViewModel(me.context, tools, EmojiImages(ApplicationProvider.getApplicationContext()))

    private fun openTags() {
        val model = model()
        compose.setContent { MaterialTheme { FeaturedTagsScreen(model) {} } }
    }

    /** The hashtags from top to bottom. */
    private fun shown() = compose.onAllNodes(hasText("#", substring = true)).fetchSemanticsNodes()
        .sortedBy { it.boundsInRoot.top }
        .map { it.config[SemanticsProperties.Text].joinToString("") }

    private fun move(label: String) = compose.onNodeWithContentDescription(label).performClick()

    @Test
    fun theFeaturedHashtagsArePutInAnotherOrder() {
        openTags()
        move("Move #birds up")
        compose.waitUntil(5_000) { tags.size == 1 }
        move("Move #cats down")
        compose.waitUntil(5_000) { tags.size == 2 }
        assertEquals(listOf(listOf("cats", "birds", "dogs"), listOf("birds", "cats", "dogs")), tags)
        assertEquals(listOf("#birds", "#cats", "#dogs"), shown())
    }

    @Test
    fun theFirstHashtagGoesNoHigherAndTheLastNoLower() {
        openTags()
        compose.onNodeWithContentDescription("Move #cats up").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Move #birds down").assertIsNotEnabled()
    }

    /** What dragging does where the finger lets go. */
    @Test
    fun aHashtagGoesAnyNumberOfPlacesAtOnce() {
        val model = model()
        compose.setContent { MaterialTheme { FeaturedTagsScreen(model) {} } }
        compose.runOnIdle { model.moveTag("cats", 2) }
        compose.waitUntil(5_000) { tags.isNotEmpty() }
        assertEquals(listOf("dogs", "birds", "cats"), tags.single())
        assertEquals(listOf("#dogs", "#birds", "#cats"), shown())
    }

    private fun audiences(): List<String> {
        val model = model()
        compose.setContent { MaterialTheme { PreferencesScreen(model, PreferenceGroup.WRITING) {} } }
        compose.onNodeWithText("Default visibility").performClick()
        return compose.onAllNodes(isSelectable()).fetchSemanticsNodes()
            .map { it.config[SemanticsProperties.Text].joinToString("") }
    }

    @Test
    fun onAServerOfOnePersonNewPostsDoNotStartAsLocal() {
        singleUser = true
        assertEquals(listOf("Public", "Unlisted", "Followers"), audiences())
    }

    @Test
    fun onAnotherServerTheyCan() {
        assertEquals(listOf("Public", "Local", "Unlisted", "Followers"), audiences())
        compose.onNodeWithText("Local").performClick()
        compose.waitUntil(5_000) { changes.isNotEmpty() }
        assertEquals(listOf(PreferenceChange.Visibility(PostVisibility.LOCAL)), changes)
    }

    @Test
    fun theDecisionsAndTheirAppealsAreOnThePageOfTheServer() {
        val accounts = object : Accounts by unused() {
            override val accounts = flowOf(listOf(me))
            override val shown = flowOf<ShownContext>(ShownContext.SignedIn(me))
        }
        val readers = object : ReaderSource by unused() {
            override val reader = flowOf(null)
        }
        val notifications = object : Notifications by unused() {
            override fun unread() = flowOf(emptyMap<String, Int>())
        }
        val settings = SettingsViewModel(accounts, readers, notifications)
        compose.setContent {
            MaterialTheme { AccountSettingsScreen(me.context, AccountGroup.DATA, {}, {}, null, settings) }
        }
        compose.onNodeWithText("Account status and appeals").performClick()
        val opened = shadowOf(ApplicationProvider.getApplicationContext<Application>()).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, opened.action)
        assertEquals("https://my.example/settings/account/status", opened.dataString)
    }
}
