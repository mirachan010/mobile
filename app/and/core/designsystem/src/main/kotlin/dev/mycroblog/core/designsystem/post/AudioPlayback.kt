package dev.mycroblog.core.designsystem.post

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player

/**
 * The one audio file of a post that plays in its place (#319), on a player that [create] makes when the first one
 * starts. It keeps its position while it is paused, until another one plays. Used on the main thread.
 */
class AudioPlayback(private val create: () -> Player) {
    /** The file that plays, or that was paused last. */
    var url: String? by mutableStateOf(null)
        private set
    var playing: Boolean by mutableStateOf(false)
        private set

    /** Whether it should sound but waits for its data. */
    var waiting: Boolean by mutableStateOf(false)
        private set
    var failed: Boolean by mutableStateOf(false)
        private set

    /** Where it is, in milliseconds, as last read. */
    var position: Long by mutableLongStateOf(0)
        private set

    /** How long it is in milliseconds, once that is known. */
    var duration: Long? by mutableStateOf(null)
        private set

    private var player: Player? = null

    /** The player on the screen that the reader started it from: another one of the same file does not stop it. */
    private var owner: Any? = null

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            // At its end a file goes back to its start, where the next tap plays it from.
            if (player.playbackState == Player.STATE_ENDED && player.playWhenReady) {
                player.pause()
                player.seekTo(0)
            }
            read()
        }
    }

    /**
     * Plays the file at [url] from where it was, or pauses it, for the player [owner]. Beside a voice chat ([inCall])
     * it leaves the audio focus to the chat, which would stop without it.
     */
    fun toggle(url: String, owner: Any, inCall: Boolean) {
        if (this.url == url && playing) {
            player?.pause()
            read()
            return
        }
        val player = player ?: create().also {
            it.addListener(listener)
            player = it
        }
        this.owner = owner
        player.setAudioAttributes(Music, !inCall)
        if (this.url != url) {
            this.url = url
            position = 0
            duration = null
            player.setMediaItem(MediaItem.fromUri(url))
            player.prepare()
        } else if (player.playbackState == Player.STATE_IDLE) {
            // Preparing again clears the error and goes on where the player stopped.
            player.prepare()
        }
        player.play()
        read()
    }

    /** Pauses what plays. */
    fun stop() {
        owner = null
        player?.pause()
        read()
    }

    /** Stops what plays when it was started from the player [owner], which leaves the screen. */
    fun leave(owner: Any) {
        if (this.owner === owner) stop()
    }

    fun seekTo(milliseconds: Long) {
        player?.seekTo(milliseconds)
        read()
    }

    /** Where the file at [url] was left, in milliseconds. */
    fun positionOf(url: String): Long = if (this.url == url) position else 0

    /** Reads what the player does now. Nothing tells how its position moves, so what shows it asks again. */
    fun read() {
        val player = player ?: return
        failed = player.playerError != null
        playing = !failed && player.playWhenReady && player.playbackState != Player.STATE_ENDED
        waiting = playing && player.playbackState == Player.STATE_BUFFERING
        position = player.currentPosition
        player.duration.takeIf { it != C.TIME_UNSET && it > 0 }?.let { duration = it }
    }

    fun release() {
        player?.release()
        player = null
        url = null
        playing = false
    }

    private companion object {
        val Music: AudioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()
    }
}

/** Plays the audio files of posts in their place, or null where they only show. */
val LocalAudioPlayback = staticCompositionLocalOf<AudioPlayback?> { null }
