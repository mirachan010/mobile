package dev.mycroblog.app.navigation

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.scene.Scene
import androidx.navigation3.scene.SceneStrategy
import androidx.navigation3.scene.SceneStrategyScope
import androidx.navigation3.ui.NavDisplay
import dev.mycroblog.core.designsystem.LocalReduceMotion
import dev.mycroblog.feature.timeline.impl.ComposerPaneMetadata
import dev.mycroblog.feature.timeline.impl.LocalTimelineComposerPane
import dev.mycroblog.feature.timeline.impl.TimelinePaneMetadata

/**
 * An entry provider whose entries show what [provider] gives now. A back stack keeps the entries of its keys for as long
 * as the keys are the same, and with them every value that the provider had when it made them.
 */
@Composable
internal fun <T : Any> rememberCurrentEntries(provider: (T) -> NavEntry<T>): (T) -> NavEntry<T> {
    val current = rememberUpdatedState(provider)
    return remember { { key -> NavEntry(navEntry = current.value(key)) { current.value(it).Content() } } }
}

/**
 * The screens of [entries], moving by their relation: [switched] tells a move to another destination from one deeper or
 * back. It is one NavDisplay whether motion is reduced or not: an entry in two of them, even while one replaces the
 * other, ends the app, since its saved state has one place.
 */
@Composable
internal fun <T : Any> ReaderNavDisplay(
    entries: List<NavEntry<T>>,
    switched: () -> Boolean,
    onBack: () -> Unit,
    flickDirection: () -> Int = { 0 },
) {
    val reduced = LocalReduceMotion.current
    val reading = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1 else -1
    fun unlessReduced(transition: () -> ContentTransform) =
        if (reduced) EnterTransition.None togetherWith ExitTransition.None else transition()
    NavDisplay(
        entries,
        onBack = onBack,
        sceneStrategies = listOf(remember { TimelineComposerStrategy<T>() }),
        transitionSpec = {
            unlessReduced {
                if (flickDirection() != 0) ScreenTransitions.forward(reading * flickDirection())
                else if (switched()) ScreenTransitions.fadeThrough() else ScreenTransitions.forward(reading)
            }
        },
        popTransitionSpec = {
            unlessReduced {
                if (flickDirection() != 0) ScreenTransitions.forward(reading * flickDirection())
                else if (switched()) ScreenTransitions.fadeThrough() else ScreenTransitions.backward(reading)
            }
        },
        predictivePopTransitionSpec = { unlessReduced(ScreenTransitions::predictiveBack) },
    )
}

/** Only a new post immediately over a timeline is shown in two panes. Other routes stay full screen. */
internal class TimelineComposerStrategy<T : Any> : SceneStrategy<T> {
    override fun SceneStrategyScope<T>.calculateScene(entries: List<NavEntry<T>>): Scene<T>? {
        val editor = entries.lastOrNull()?.takeIf { it.metadata[ComposerPaneMetadata] == true } ?: return null
        val timeline = entries.getOrNull(entries.lastIndex - 1)
            ?.takeIf { it.metadata[TimelinePaneMetadata] == true } ?: return null
        return TimelineComposerScene(timeline, editor, entries.dropLast(1))
    }
}

private data class TimelineComposerScene<T : Any>(
    val timeline: NavEntry<T>,
    val editor: NavEntry<T>,
    override val previousEntries: List<NavEntry<T>>,
) : Scene<T> {
    override val key: Any = timeline.contentKey to editor.contentKey
    override val entries: List<NavEntry<T>> = listOf(timeline, editor)
    override val content: @Composable () -> Unit = {
        CompositionLocalProvider(LocalTimelineComposerPane provides true) {
            BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
                val sideBySide = maxWidth >= 600.dp && maxWidth > maxHeight
                var fraction by rememberSaveable { mutableFloatStateOf(0.55f) }
                val extent = with(LocalDensity.current) {
                    (if (sideBySide) maxWidth else maxHeight).toPx().coerceAtLeast(1f)
                }
                val setFraction: (Float) -> Unit = { fraction = it.coerceIn(0.28f, 0.68f) }
                val dragFraction: (Float) -> Unit = { delta -> setFraction(fraction + delta / extent) }
                if (sideBySide) {
                    Row(Modifier.fillMaxSize()) {
                        Box(Modifier.weight(fraction)) { timeline.Content() }
                        ComposerDivider(true, fraction, setFraction, dragFraction)
                        Box(Modifier.weight(1f - fraction)) { editor.Content() }
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        Box(Modifier.weight(fraction)) { timeline.Content() }
                        ComposerDivider(false, fraction, setFraction, dragFraction)
                        Box(Modifier.weight(1f - fraction)) { editor.Content() }
                    }
                }
            }
        }
    }
}


/** A small handle between the panes. Drag it to give more space to the timeline or the editor. */
@Composable
private fun ComposerDivider(
    horizontal: Boolean,
    fraction: Float,
    setFraction: (Float) -> Unit,
    dragFraction: (Float) -> Unit,
) {
    val label = stringResource(dev.mycroblog.app.R.string.timeline_composer_resize)
    val size = if (horizontal) Modifier.width(18.dp).fillMaxHeight() else Modifier.height(18.dp).fillMaxWidth()
    val direction = LocalLayoutDirection.current
    val drag = rememberDraggableState { delta ->
        val adjusted = if (horizontal && direction == LayoutDirection.Rtl) -delta else delta
        dragFraction(adjusted)
    }
    Box(
        size.background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .semantics {
                contentDescription = label
                progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0.28f..0.68f)
                setProgress { setFraction(it); true }
            }
            .draggable(drag, if (horizontal) Orientation.Horizontal else Orientation.Vertical),
        contentAlignment = Alignment.Center,
    ) {
        val grip = if (horizontal) Modifier.width(4.dp).height(38.dp) else Modifier.width(38.dp).height(4.dp)
        Box(grip.clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.onSurfaceVariant))
    }
}
