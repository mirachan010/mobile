package dev.mycroblog.feature.timeline.impl

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.delay

internal const val VideoControlsTimeoutMillis = 3_000L

/**
 * A tap on the picture toggles the overlay; while playing it hides after an idle period.
 * Touches on the actual controls are left to them, including long seeks and the viewer's swipes.
 */
@Composable
internal fun VideoControlLayer(
    playing: Boolean,
    ended: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable (visible: Boolean) -> Unit,
) {
    var visible by remember { mutableStateOf(true) }
    var touching by remember { mutableStateOf(false) }
    var interaction by remember { mutableIntStateOf(0) }
    // Respect the system's accessibility timeout for interactive overlays.
    val timeout = LocalAccessibilityManager.current?.calculateRecommendedTimeoutMillis(
        VideoControlsTimeoutMillis,
        containsIcons = true,
        containsText = true,
        containsControls = true,
    ) ?: VideoControlsTimeoutMillis
    LaunchedEffect(ended) {
        if (ended) visible = true
    }
    LaunchedEffect(visible, playing, touching, interaction, timeout) {
        if (visible && playing && !touching) {
            delay(timeout)
            visible = false
        }
    }
    val label = stringResource(if (visible) R.string.media_hide_controls else R.string.media_show_controls)
    Box(
        modifier.fillMaxSize()
            .pointerInput(Unit) {
                // Observe child controls and pager gestures without taking their initial down event.
                // At Final pass the Main-pass consumers have already had their chance to handle it.
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    touching = true
                    try {
                        var event = awaitPointerEvent(PointerEventPass.Final)
                        var tap = true
                        while (true) {
                            val change = event.changes.firstOrNull { it.id == down.id }
                            if (change == null) break
                            if (event.changes.size != 1 || change.isConsumed ||
                                (change.position - down.position).getDistance() > viewConfiguration.touchSlop
                            ) {
                                tap = false
                            }
                            if (!change.pressed) {
                                if (tap && change.uptimeMillis - down.uptimeMillis <
                                    viewConfiguration.longPressTimeoutMillis
                                ) {
                                    change.consume()
                                    visible = !visible
                                }
                                break
                            }
                            event = awaitPointerEvent(PointerEventPass.Final)
                        }
                    } finally {
                        touching = false
                        interaction++
                    }
                }
            }
            .semantics {
                onClick(label = label) {
                    visible = !visible
                    true
                }
            },
    ) {
        content(visible)
    }
}
