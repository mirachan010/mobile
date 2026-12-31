package dev.mycroblog.feature.timeline.impl

import android.app.Application
import android.content.Context
import android.os.Looper
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.test.core.app.ApplicationProvider
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The controls of a video go away while it plays, and are there when they are needed. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w480dp-h800dp-mdpi")
class VideoPlayerTest {
    @get:Rule val compose = createComposeRule()

    private val player = FakePlayer()

    private fun show() {
        compose.mainClock.autoAdvance = false
        compose.setContent { MaterialTheme { VideoPlayer(player, Modifier.size(400.dp).testTag("video")) } }
        pass(FADE)
    }

    private fun pass(millis: Long) {
        // What the player or a finger changed reaches the composition before the clock goes on.
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(millis)
        compose.waitForIdle()
    }

    private fun tap() {
        compose.onNodeWithTag("video").performTouchInput {
            down(Corner)
            up()
        }
        pass(FADE)
    }

    private fun assertControls(shown: Boolean) {
        val buttons = listOf("Play", "Pause").sumOf {
            compose.onAllNodesWithContentDescription(it).fetchSemanticsNodes().size
        }
        assertEquals(if (shown) 1 else 0, buttons)
    }

    @Test
    fun theyGoAwayWhileTheVideoPlaysAndATapBringsThemBack() {
        show()
        assertControls(shown = true)
        pass(CONTROLS_TIMEOUT)
        assertControls(shown = false)
        tap()
        assertControls(shown = true)
        pass(CONTROLS_TIMEOUT)
        assertControls(shown = false)
    }

    @Test
    fun aTapHidesThem() {
        show()
        tap()
        assertControls(shown = false)
    }

    @Test
    fun theyComeBackAndStayWhenTheVideoStops() {
        show()
        pass(CONTROLS_TIMEOUT)
        compose.runOnUiThread { player.pause() }
        pass(FADE)
        assertControls(shown = true)
        pass(CONTROLS_TIMEOUT * 2)
        assertControls(shown = true)
    }

    @Test
    fun theyComeBackWhenTheVideoEnds() {
        show()
        pass(CONTROLS_TIMEOUT)
        compose.runOnUiThread { player.end() }
        pass(FADE)
        assertControls(shown = true)
    }

    @Test
    fun theyStayUnderAFinger() {
        show()
        compose.onNodeWithTag("video").performTouchInput { down(Corner) }
        pass(CONTROLS_TIMEOUT * 2)
        assertControls(shown = true)
    }

    @Test
    fun theyStayWithAScreenReader() {
        val context: Context = ApplicationProvider.getApplicationContext()
        shadowOf(context.getSystemService(AccessibilityManager::class.java)).setTouchExplorationEnabled(true)
        show()
        pass(CONTROLS_TIMEOUT * 2)
        assertControls(shown = true)
    }

    private class FakePlayer : SimpleBasePlayer(Looper.getMainLooper()) {
        private var state = State.Builder()
            .setAvailableCommands(Player.Commands.Builder().addAllCommands().build())
            .setPlaylist(listOf(MediaItemData.Builder("video").setMediaItem(MediaItem.EMPTY).build()))
            .setPlaybackState(STATE_READY)
            .setPlayWhenReady(true, PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .build()

        fun end() {
            state = state.buildUpon().setPlaybackState(STATE_ENDED).build()
            invalidateState()
        }

        override fun getState() = state

        override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
            state = state.buildUpon()
                .setPlayWhenReady(playWhenReady, PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
                .build()
            return Futures.immediateVoidFuture()
        }

        override fun handleSetVideoOutput(videoOutput: Any): ListenableFuture<*> = Futures.immediateVoidFuture()

        override fun handleClearVideoOutput(videoOutput: Any?): ListenableFuture<*> = Futures.immediateVoidFuture()
    }

    private companion object {
        /** Longer than the controls take to fade, and shorter than they stay. */
        const val FADE = 1000L
        val Corner = Offset(5f, 100f)
    }
}
