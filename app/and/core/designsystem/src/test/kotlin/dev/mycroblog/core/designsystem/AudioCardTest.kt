package dev.mycroblog.core.designsystem

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.test.core.app.ApplicationProvider
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import dev.mycroblog.core.designsystem.post.AudioPlayback
import dev.mycroblog.core.designsystem.post.LocalAudioPlayback
import dev.mycroblog.core.designsystem.post.MediaGrid
import dev.mycroblog.core.model.Media
import dev.mycroblog.core.model.MediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** An audio file plays in its post (#319), one at a time, for as long as its post is on the screen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w480dp-h1200dp-mdpi")
class AudioCardTest {
    @get:Rule val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val player = FakePlayer()
    private val audio = AudioPlayback { player }
    private val opened = mutableListOf<Int>()
    private var posts by mutableStateOf(listOf("first"))
    private var covered by mutableStateOf(false)

    private fun show() = compose.setContent {
        MaterialTheme {
            CompositionLocalProvider(LocalAudioPlayback provides audio) {
                Column {
                    posts.forEach { name ->
                        key(name) {
                            val file = "https://my.example/${name.substringBefore('-')}.mp3"
                            val media = Media(MediaType.AUDIO, name, null, null, null, url = file)
                            MediaGrid(listOf(media), covered, covered, { covered = !covered }, { opened += it })
                        }
                    }
                }
            }
        }
    }

    private fun play() = compose.onAllNodesWithContentDescription(context.getString(R.string.post_audio_play))
    private fun pause() = compose.onAllNodesWithContentDescription(context.getString(R.string.post_audio_pause))

    @Test
    fun aTapPlaysInPlaceAndTheNextPauses() {
        show()
        play().onFirst().performClick()
        pause().assertCountEquals(1)
        compose.runOnIdle {
            assertTrue(player.playWhenReady)
            assertEquals(emptyList<Int>(), opened)
        }
        pause().onFirst().performClick()
        play().assertCountEquals(1)
        compose.runOnIdle { assertFalse(player.playWhenReady) }
    }

    @Test
    fun theViewerStillOpensFromIt() {
        show()
        compose.onNodeWithContentDescription(context.getString(R.string.post_open_media)).performClick()
        compose.runOnIdle { assertEquals(listOf(0), opened) }
    }

    @Test
    fun anotherOneTakesThePlaceOfTheFirst() {
        posts = listOf("first", "second")
        show()
        play().onFirst().performClick()
        play().onFirst().performClick()
        pause().assertCountEquals(1)
        compose.runOnIdle { assertEquals("https://my.example/second.mp3", audio.url) }
    }

    @Test
    fun onlyThePostItWasStartedFromStopsItAndItsPlaceIsKept() {
        posts = listOf("first", "first-again")
        show()
        play().onFirst().performClick()
        compose.runOnIdle { audio.seekTo(30_000) }
        posts = listOf("first")
        compose.runOnIdle { assertTrue(audio.playing) }
        posts = emptyList()
        compose.runOnIdle {
            assertFalse(audio.playing)
            assertEquals(30_000, audio.positionOf("https://my.example/first.mp3"))
            assertEquals(0, audio.positionOf("https://my.example/second.mp3"))
        }
    }

    @Test
    fun hiddenAudioHasNoPlayerAndStopsWhenItIsHidden() {
        covered = true
        show()
        play().assertCountEquals(0)
        covered = false
        play().onFirst().performClick()
        covered = true
        compose.runOnIdle { assertFalse(audio.playing) }
    }

    @Test
    fun aFileThatDoesNotPlaySaysSoAndIsTriedAgain() {
        show()
        play().onFirst().performClick()
        compose.runOnIdle { player.fail() }
        compose.onNodeWithText(context.getString(R.string.post_audio_failed)).assertIsDisplayed()
        play().onFirst().performClick()
        compose.runOnIdle {
            assertFalse(audio.failed)
            assertTrue(audio.playing)
        }
    }

    @Test
    fun aVoiceChatKeepsTheAudioFocus() {
        val owner = Any()
        audio.toggle("https://my.example/first.mp3", owner, inCall = true)
        assertEquals(false, player.handlesFocus)
        audio.stop()
        audio.toggle("https://my.example/first.mp3", owner, inCall = false)
        assertEquals(true, player.handlesFocus)
    }

    private class FakePlayer : SimpleBasePlayer(Looper.getMainLooper()) {
        var handlesFocus: Boolean? = null
        private var state = State.Builder()
            .setAvailableCommands(Player.Commands.Builder().addAllCommands().build())
            .build()

        private fun change(edit: State.Builder.() -> Unit): ListenableFuture<*> {
            state = state.buildUpon().apply(edit).build()
            return Futures.immediateVoidFuture()
        }

        fun fail() {
            val error = PlaybackException("gone", null, PlaybackException.ERROR_CODE_IO_UNSPECIFIED)
            change { setPlaybackState(STATE_IDLE).setPlayerError(error) }
            invalidateState()
        }

        override fun getState() = state

        override fun handleSetPlayWhenReady(playWhenReady: Boolean) =
            change { setPlayWhenReady(playWhenReady, PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) }

        override fun handlePrepare() = change { setPlaybackState(STATE_BUFFERING).setPlayerError(null) }

        override fun handleSetMediaItems(items: List<MediaItem>, index: Int, position: Long) = change {
            setPlaylist(items.map { MediaItemData.Builder(it.localConfiguration?.uri ?: it).build() })
            setCurrentMediaItemIndex(0).setContentPositionMs(0)
        }

        override fun handleSeek(index: Int, position: Long, command: Int) = change { setContentPositionMs(position) }

        override fun handleSetAudioAttributes(attributes: AudioAttributes, handleAudioFocus: Boolean) = change {
            handlesFocus = handleAudioFocus
            setAudioAttributes(attributes)
        }

        override fun handleRelease(): ListenableFuture<*> = Futures.immediateVoidFuture()
    }
}
