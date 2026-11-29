package dev.pocketcut.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import dev.pocketcut.core.Project
import dev.pocketcut.core.VideoClip
import dev.pocketcut.media.EffectCompiler
import kotlinx.coroutines.delay

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun ClipPreview(clip: VideoClip, project: Project, onPosition: (Long) -> Unit, onError: (String) -> Unit,
    seekRequest: Long?, onSeekHandled: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val positionCallback by rememberUpdatedState(onPosition)
    val errorCallback by rememberUpdatedState(onError)
    val player = remember(clip.id) { ExoPlayer.Builder(context).build().apply { repeatMode = Player.REPEAT_MODE_ONE } }

    DisposableEffect(player, lifecycle) {
        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                errorCallback("Preview unavailable: ${error.message ?: "unsupported video"}")
            }
        }
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) player.pause() }
        player.addListener(listener)
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            player.removeListener(listener)
            player.release()
        }
    }
    LaunchedEffect(player, project.clips, project.output) {
        try {
            player.pause()
            player.setVideoEffects(EffectCompiler.previewEffects(project, clip))
            player.setMediaItem(EffectCompiler.mediaItem(clip))
            player.setPlaybackSpeed(clip.speed)
            player.volume = clip.volume
            player.prepare()
            positionCallback(0)
        } catch (e: Exception) { errorCallback(e.message ?: "Cannot prepare preview") }
    }
    LaunchedEffect(player, seekRequest) {
        if (seekRequest != null) {
            player.pause()
            // Selecting a thumbnail in a different clip constructs a fresh player. A seek during
            // prepare can update its time bar yet leave the first GL frame displayed while paused.
            val ready = kotlinx.coroutines.withTimeoutOrNull(15_000) {
                while (player.playbackState != Player.STATE_READY && player.playerError == null) delay(30)
                player.playerError == null
            } == true
            if (ready) {
                player.setSeekParameters(androidx.media3.exoplayer.SeekParameters.EXACT)
                player.seekTo(seekRequest)
                positionCallback(seekRequest)
            } else if (player.playerError == null) errorCallback("Timed out waiting to seek this clip")
            onSeekHandled()
        }
    }
    LaunchedEffect(player) {
        while (true) {
            positionCallback(player.currentPosition.coerceAtLeast(0))
            delay(100)
        }
    }
    AndroidView(
        factory = { PlayerView(it).apply {
            this.player = player
            setShowNextButton(false); setShowPreviousButton(false)
            setShowFastForwardButton(false); setShowRewindButton(false)
            controllerShowTimeoutMs = 0
        } },
        update = { it.player = player },
        onRelease = { it.player = null },
        modifier = Modifier.fillMaxWidth().height(240.dp).background(Color.Black),
    )
}
