package dev.mycroblog.feature.voice.impl

import android.app.Application
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import dev.mycroblog.core.model.ComposerSource
import dev.mycroblog.core.model.PickerEmoji
import dev.mycroblog.core.model.PostingDefaults
import dev.mycroblog.core.model.ReaderContext
import dev.mycroblog.core.model.RoomJoin
import dev.mycroblog.core.model.TimelineFailure
import dev.mycroblog.core.model.VoiceFailure
import dev.mycroblog.core.model.VoiceRooms
import dev.mycroblog.core.model.VoiceSettings
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The language of the post that tells of a new room. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w400dp-h1600dp")
class VoiceAnnouncementTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val opened = mutableListOf<VoiceSettings>()
    private val rooms = object : VoiceRooms by unused() {
        override suspend fun open(context: ReaderContext, settings: VoiceSettings): RoomJoin {
            opened += settings
            throw VoiceFailure(TimelineFailure.NoAnswer)
        }
    }
    private val composer = object : ComposerSource by unused() {
        override suspend fun cached(reader: ReaderContext) = PostingDefaults(language = "en")
        override suspend fun defaults(reader: ReaderContext) = PostingDefaults(language = "en")
        override suspend fun emoji(reader: ReaderContext) = emptyList<PickerEmoji>()
    }

    private fun editing(close: () -> Unit = {}, use: () -> Unit) {
        val reader = ReaderContext("https://my.example", "me")
        val active = ActiveVoice(rooms, { VoiceSessionTest.Audio() }, unused(), VoiceSessionTest.Host(), unused())
        val model = VoiceEditorViewModel(reader, null, rooms, active, composer)
        Robolectric.buildActivity(EditorActivity::class.java).use { screen ->
            screen.setup().get().setContent { MaterialTheme { VoiceEditor(reader, model, true, close) {} } }
            use()
        }
    }

    /** Opens the form of a new room, fills in its name, and has [choose] change the rest before the room is started. */
    private fun started(choose: () -> Unit): VoiceSettings {
        editing {
            compose.onNode(hasSetTextAction() and hasText("Name")).performTextInput("Room")
            choose()
            compose.onNode(hasText("Start") and hasClickAction()).performClick()
            compose.waitUntil(5_000) { opened.isNotEmpty() }
        }
        return opened.single()
    }

    @Test
    fun thePostIsInTheLanguageOfNewPostsUntilAnotherIsChosen() {
        val settings = started { compose.onNodeWithText("English").assertExists() }
        assertEquals("en", settings.postLanguage)
    }

    /** Icelandic is not the language of the device or of the account. */
    @Test
    fun thePostCanBeInAnyLanguageOfTheComposer() {
        val settings = started {
            compose.onNodeWithText("Language of the post").performScrollTo().performClick()
            compose.onNode(hasSetTextAction() and hasText("Search languages")).performTextInput("Icelandic")
            compose.onNode(hasText("Icelandic", substring = true) and !hasSetTextAction()).performClick()
        }
        assertEquals("is", settings.postLanguage)
    }

    @Test
    fun aFormThatNobodyTouchedClosesWithoutAQuestion() {
        var closed = 0
        editing({ closed++ }) {
            compose.onNodeWithContentDescription("Close").performClick()
            compose.waitForIdle()
            assertEquals(1, closed)
            compose.onNode(hasSetTextAction() and hasText("Name")).performTextInput("Room")
            compose.onNodeWithContentDescription("Close").performClick()
            compose.onNodeWithText("Discard your changes?").assertExists()
            assertEquals(1, closed)
        }
    }
}
