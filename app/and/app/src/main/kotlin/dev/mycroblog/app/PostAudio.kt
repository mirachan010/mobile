package dev.mycroblog.app

import android.content.Context
import androidx.media3.exoplayer.ExoPlayer
import dagger.hilt.android.ActivityRetainedLifecycle
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.android.scopes.ActivityRetainedScoped
import dev.mycroblog.core.designsystem.post.AudioPlayback
import javax.inject.Inject

/** The player of the audio files in posts, kept across configuration changes and freed with the activity. */
@ActivityRetainedScoped
class PostAudio @Inject constructor(@ApplicationContext context: Context, lifecycle: ActivityRetainedLifecycle) {
    val playback = AudioPlayback { ExoPlayer.Builder(context).setHandleAudioBecomingNoisy(true).build() }

    init {
        lifecycle.addOnClearedListener(playback::release)
    }
}
