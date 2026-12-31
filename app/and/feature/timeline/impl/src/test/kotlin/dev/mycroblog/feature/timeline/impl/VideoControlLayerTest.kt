package dev.mycroblog.feature.timeline.impl

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class VideoControlLayerTest {
    @get:Rule val compose = createComposeRule()

    private val playing = mutableStateOf(false)
    private val ended = mutableStateOf(false)
    private var clicks = 0

    private fun show() {
        compose.setContent {
            MaterialTheme {
                VideoControlLayer(playing.value, ended.value, Modifier.testTag("video")) { visible ->
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Box(Modifier.align(Alignment.TopCenter).size(80.dp).testTag("picture"))
                        if (visible) TextButton(onClick = { clicks++ }) { Text("Play or pause") }
                    }
                }
            }
        }
        compose.onNodeWithText("Play or pause").assertExists()
        compose.mainClock.autoAdvance = false
    }

    private fun tapPicture() {
        // Dispatch a real pointer tap at a deliberately empty, laid-out part of the picture.
        // Let the Android event loop and Compose frame clock settle before asserting the result.
        compose.mainClock.autoAdvance = true
        try {
            compose.onNodeWithTag("picture", useUnmergedTree = true).performTouchInput { click() }
            compose.waitForIdle()
        } finally {
            compose.mainClock.autoAdvance = false
        }
        compose.mainClock.advanceTimeBy(100)
    }

    @Test
    fun tappingThePictureHidesAndShowsControlsAlsoWhenPaused() {
        show()
        tapPicture()
        compose.onNodeWithText("Play or pause").assertDoesNotExist()
        tapPicture()
        compose.onNodeWithText("Play or pause").assertExists()
        compose.mainClock.advanceTimeBy(VideoControlsTimeoutMillis + 500)
        compose.onNodeWithText("Play or pause").assertExists()
    }

    @Test
    fun playingHidesControlsAndTappingRestartsTheirTimeout() {
        playing.value = true
        show()
        compose.mainClock.advanceTimeBy(VideoControlsTimeoutMillis + 500)
        compose.onNodeWithText("Play or pause").assertDoesNotExist()
        tapPicture()
        compose.onNodeWithText("Play or pause").assertExists()
        compose.mainClock.advanceTimeBy(VideoControlsTimeoutMillis + 500)
        compose.onNodeWithText("Play or pause").assertDoesNotExist()
    }

    @Test
    fun controlsReceiveTheirOwnTapsAndAnEndedVideoRestoresTheControls() {
        show()
        compose.onNodeWithText("Play or pause").performTouchInput { click() }
        compose.mainClock.advanceTimeBy(100)
        compose.runOnIdle { assertEquals(1, clicks) }
        compose.onNodeWithText("Play or pause").assertExists()
        tapPicture()
        compose.onNodeWithText("Play or pause").assertDoesNotExist()
        // The playback callback is an external state change; settle its LaunchedEffect and recomposition.
        compose.mainClock.autoAdvance = true
        compose.runOnIdle { ended.value = true }
        compose.waitForIdle()
        compose.onNodeWithText("Play or pause").assertExists()
    }
}
