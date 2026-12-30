# Media3 playback: focus, state, controls (1.11.1, checked 2026-12-30)

X = <https://dl.google.com/android/maven2/androidx/media3/media3-exoplayer/1.11.1/media3-exoplayer-1.11.1-sources.jar>,
M = <https://dl.google.com/android/maven2/androidx/media3/media3-common/1.11.1/media3-common-1.11.1-sources.jar>,
U = <https://dl.google.com/android/maven2/androidx/media3/media3-ui-compose/1.11.1/media3-ui-compose-1.11.1-sources.jar>,
P = <https://dl.google.com/android/maven2/androidx/media3/media3-ui-compose-material3/1.11.1/media3-ui-compose-material3-1.11.1-sources.jar>

- `setAudioAttributes` may come before or after `playWhenReady`/`prepare()`: IDLE requests no focus, a later call requests it if playWhenReady [X ExoPlayerImplInternal.java; M AudioFocusManager.java]
- handleAudioFocus true->false abandons focus and keeps playWhenReady (a transient suppression is cleared, so it resumes); false->true while playWhenReady requests GAIN, refusal pauses with reason AUDIO_FOCUS_LOSS [same]
- Only contentType SPEECH changes Media3 focus handling (pause instead of duck) [M AudioFocusManager.java]
- `Player(showControls)` is a plain flag: no auto-hide, no tap toggle; the app toggles it [P Player.kt; https://developer.android.com/media/media3/exoplayer/hello-world]
- State holders: `rememberPlayPauseButtonState(player)`, `rememberErrorState(player)`, `rememberProgressStateWithTickInterval(player, tickIntervalMs = 0, scope)` (currentPositionMs, durationMs), `rememberProgressStateWithTickCount(player, totalTickCount = 0, scope)`; none for buffering/ended (use listener or `observeState`) [U state/]
- material3 `ProgressSlider(player, ...)` (ExperimentalApi) is an M3 Slider that seeks on release, disabled until duration is known [P indicator/ProgressSlider.kt]
- ViewModels should not hold Context references [https://developer.android.com/topic/libraries/architecture/viewmodel]
