package dev.mycroblog.feature.timeline.impl

import android.view.accessibility.AccessibilityManager
import androidx.annotation.OptIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.media3.common.Player as MediaPlayer
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.compose.material3.Player
import kotlinx.coroutines.delay

/**
 * The video of [player] with controls that leave the picture free: they go away a while after the video starts or was
 * last touched, and a tap shows or hides them. They stay while the video does not play, while a finger is on it, and
 * with a screen reader, which could not find them again.
 */
@OptIn(UnstableApi::class, ExperimentalApi::class)
@Composable
internal fun VideoPlayer(player: MediaPlayer, modifier: Modifier = Modifier) {
    var shown by remember(player) { mutableStateOf(true) }
    var touched by remember { mutableStateOf(false) }
    var playing by remember(player) { mutableStateOf(player.isPlaying) }
    var stopped by remember(player) { mutableStateOf(player.stopped) }
    val explored = touchExploration()
    DisposableEffect(player) {
        val listener = object : MediaPlayer.Listener {
            override fun onEvents(player: MediaPlayer, events: MediaPlayer.Events) {
                playing = player.isPlaying
                stopped = player.stopped
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    LaunchedEffect(stopped) {
        if (stopped) shown = true
    }
    val timeout = LocalAccessibilityManager.current?.calculateRecommendedTimeoutMillis(
        CONTROLS_TIMEOUT,
        containsIcons = true,
        containsText = true,
        containsControls = true,
    ) ?: CONTROLS_TIMEOUT
    LaunchedEffect(shown, playing, touched, explored, timeout) {
        if (shown && playing && !touched && !explored) {
            delay(timeout)
            shown = false
        }
    }
    val tap = if (explored) {
        Modifier
    } else {
        Modifier.clickable(interactionSource = null, indication = null) { shown = !shown }
    }
    Player(
        player = player,
        modifier = modifier
            .fillMaxSize()
            // Sees the touches of the controls too, and takes none of them.
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        touched = awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed }
                    }
                }
            }
            .then(tap),
        showControls = shown || explored,
    )
}

/** Whether the reader paused the video or it ended, and not that it waits for more of the file. */
private val MediaPlayer.stopped get() = !playWhenReady || playbackState == MediaPlayer.STATE_ENDED

/** Whether a screen reader such as TalkBack reads what a finger touches. */
@Composable
private fun touchExploration(): Boolean {
    val context = LocalContext.current
    val manager = remember(context) { context.getSystemService(AccessibilityManager::class.java) }
    var on by remember(manager) { mutableStateOf(manager.isTouchExplorationEnabled) }
    DisposableEffect(manager) {
        val listener = AccessibilityManager.TouchExplorationStateChangeListener { on = it }
        manager.addTouchExplorationStateChangeListener(listener)
        onDispose { manager.removeTouchExplorationStateChangeListener(listener) }
    }
    return on
}

internal const val CONTROLS_TIMEOUT = 3000L
