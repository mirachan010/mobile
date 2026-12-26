package dev.mycroblog.app.navigation

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/** Horizontal flicks are only attached to top-level screens. Vertical list drags and child gestures win normally. */
internal fun Modifier.flickTabs(
    enabled: Boolean,
    layoutDirection: LayoutDirection,
    onFlick: (Int) -> Unit,
): Modifier = if (!enabled) this else pointerInput(layoutDirection, onFlick) {
    var distance = 0f
    val threshold = 64.dp.toPx()
    detectHorizontalDragGestures(
        onDragStart = { distance = 0f },
        onDragCancel = { distance = 0f },
        onDragEnd = {
            if (abs(distance) >= threshold) {
                val step = if (distance < 0) 1 else -1
                onFlick(if (layoutDirection == LayoutDirection.Ltr) step else -step)
            }
            distance = 0f
        },
        onHorizontalDrag = { _, delta -> distance += delta },
    )
}