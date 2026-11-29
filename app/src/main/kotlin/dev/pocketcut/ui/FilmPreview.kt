package dev.pocketcut.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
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
import androidx.media3.transformer.CompositionPlayer
import androidx.media3.ui.PlayerView
import dev.pocketcut.core.Project
import dev.pocketcut.media.CompositionFactory

/** Plays one immutable edit snapshot. Opening it does not render, save, or publish a file. */
@androidx.annotation.OptIn(UnstableApi::class, androidx.media3.common.util.ExperimentalApi::class)
@Composable
internal fun FilmPreview(project: Project, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var player by remember { mutableStateOf<CompositionPlayer?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    DisposableEffect(project, lifecycle) {
        var owned: CompositionPlayer? = null
        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                failure = error.localizedMessage ?: error.errorCodeName
            }
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) owned?.pause()
        }
        lifecycle.addObserver(observer)
        try {
            val composition = CompositionFactory.create(project)
            val film = CompositionPlayer.Builder(context).build()
            owned = film
            film.addListener(listener)
            film.setComposition(composition)
            film.prepare()
            film.playWhenReady = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
            player = film
        } catch (e: Exception) {
            failure = e.localizedMessage ?: "Could not prepare this film"
        }
        onDispose {
            lifecycle.removeObserver(observer)
            owned?.removeListener(listener)
            owned?.release()
        }
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = onClose) { Text("Back to editor") }
        Text("Film preview", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground)
        Text("${project.clips.size} clips · ${formatTime(project.durationMs)}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onBackground)
        val problem = failure
        if (problem != null) {
            Text("Film preview unavailable: $problem", color = MaterialTheme.colorScheme.error)
        } else {
            AndroidView(
                factory = { PlayerView(it).apply {
                    setShowNextButton(false); setShowPreviousButton(false)
                    setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                } },
                update = { it.player = player },
                onRelease = { it.player = null },
                modifier = Modifier.fillMaxWidth().weight(1f).background(Color.Black),
            )
        }
    }
}
