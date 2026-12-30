package dev.mycroblog.core.designsystem.post

import android.text.format.DateUtils
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import coil3.compose.AsyncImage
import dev.mycroblog.core.designsystem.LocalInCall
import dev.mycroblog.core.designsystem.R
import dev.mycroblog.core.designsystem.imageModel
import dev.mycroblog.core.model.Media
import kotlinx.coroutines.delay

/**
 * The player of the audio file [media] at [url] in its post: play and pause, where it is, how long it is, and the way
 * to the media viewer ([onOpen]), which shares and saves the file. It stops when it leaves the screen.
 */
@Composable
internal fun AudioCard(media: Media, url: String, audio: AudioPlayback, onOpen: (() -> Unit)?) {
    val owner = remember { Any() }
    val inCall = LocalInCall.current
    val current = audio.url == url
    val playing = current && audio.playing
    val failed = current && audio.failed
    val toggle by rememberUpdatedState { audio.toggle(url, owner, inCall) }
    LifecycleStartEffect(audio, owner) { onStopOrDispose { audio.leave(owner) } }
    if (playing) {
        LaunchedEffect(audio) {
            while (true) {
                audio.read()
                delay(TICK)
            }
        }
    }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        // A tap that misses the controls plays too, and does not open the post.
        modifier = Modifier.fillMaxWidth().pointerInput(Unit) { detectTapGestures { toggle() } },
    ) {
        Row(
            Modifier.padding(8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (media.preview != null) {
                AsyncImage(
                    model = imageModel(media.preview),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)),
                )
            }
            PlayButton(playing, waiting = playing && audio.waiting, failed) { toggle() }
            Column(Modifier.weight(1f)) {
                Text(
                    text = when {
                        failed -> stringResource(R.string.post_audio_failed)
                        else -> media.description ?: stringResource(R.string.post_media_audio)
                    },
                    style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Progress(audio.positionOf(url), audio.duration.takeIf { current }, audio::seekTo)
            }
            if (onOpen != null) {
                IconButton(onOpen) {
                    Icon(Icons.Outlined.Fullscreen, stringResource(R.string.post_open_media))
                }
            }
        }
    }
}

@Composable
private fun PlayButton(playing: Boolean, waiting: Boolean, failed: Boolean, onClick: () -> Unit) {
    FilledIconButton(onClick) {
        val label = stringResource(if (playing) R.string.post_audio_pause else R.string.post_audio_play)
        if (waiting) {
            Box(Modifier.fillMaxSize().semantics { contentDescription = label }, Alignment.Center) {
                CircularProgressIndicator(Modifier.size(24.dp), color = LocalContentColor.current, strokeWidth = 2.dp)
            }
        } else {
            val icon = when {
                failed -> Icons.Filled.Refresh
                playing -> Icons.Filled.Pause
                else -> Icons.Filled.PlayArrow
            }
            Icon(icon, label)
        }
    }
}

/** Where a file is and how long it is, in milliseconds. It moves to where the reader leaves the slider. */
@Composable
private fun Progress(position: Long, duration: Long?, onSeek: (Long) -> Unit) {
    var held by remember { mutableStateOf<Float?>(null) }
    val end = (duration ?: 1).coerceAtLeast(1).toFloat()
    val shown = (held ?: position.toFloat()).coerceIn(0f, end)
    val label = stringResource(R.string.post_audio_position)
    val elapsed = clock(shown.toLong())
    Slider(
        value = shown,
        onValueChange = { held = it },
        onValueChangeFinished = {
            held?.let { onSeek(it.toLong()) }
            held = null
        },
        valueRange = 0f..end,
        enabled = duration != null,
        modifier = Modifier.semantics {
            contentDescription = label
            stateDescription = elapsed
        },
    )
    Row(Modifier.fillMaxWidth()) {
        Text(elapsed, style = MaterialTheme.typography.labelSmall)
        Spacer(Modifier.weight(1f))
        if (duration != null) Text(clock(duration), style = MaterialTheme.typography.labelSmall)
    }
}

private fun clock(milliseconds: Long): String = DateUtils.formatElapsedTime(milliseconds / MILLISECONDS)

private const val TICK = 250L
private const val MILLISECONDS = 1000L
