package dev.pocketcut.ui

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import dev.pocketcut.core.MusicTrack

/** Solo source audition, intentionally not presented as full-project mixed playback. */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun MusicAudition(music: MusicTrack, onStopped: () -> Unit, onError: (String) -> Unit,
    onPlayingChanged: (Boolean) -> Unit = {}) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val stopped by rememberUpdatedState(onStopped)
    val errorCallback by rememberUpdatedState(onError)
    val playingChanged by rememberUpdatedState(onPlayingChanged)
    val player = remember(music.uri) { ExoPlayer.Builder(context).build() }
    DisposableEffect(player, lifecycle) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playingChanged(isPlaying) }
            override fun onPlaybackStateChanged(playbackState: Int) { if (playbackState == Player.STATE_ENDED) stopped() }
            override fun onPlayerError(error: PlaybackException) {
                errorCallback("Song audition failed: ${error.message ?: "unsupported audio"}")
                stopped()
            }
        }
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) { player.pause(); stopped() } }
        lifecycle.addObserver(observer); player.addListener(listener)
        onDispose { lifecycle.removeObserver(observer); player.removeListener(listener); player.release() }
    }
    LaunchedEffect(player, music.trimStartMs, music.trimEndMs) {
        try {
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true).build()
            player.setMediaItem(MediaItem.Builder().setUri(music.uri)
                .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(music.trimStartMs).setEndPositionMs(requireNotNull(music.trimEndMs)).build()).build())
            player.volume = music.volume
            player.prepare(); player.play()
        } catch (e: Exception) { errorCallback(e.message ?: "Cannot audition song"); stopped() }
    }
    LaunchedEffect(player, music.volume, music.loop) {
        player.volume = music.volume
        player.repeatMode = if (music.loop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
    }
}
