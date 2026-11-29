package dev.pocketcut.ui

import android.content.Context
import android.view.SurfaceView
import android.view.View
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.CompositionPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import dev.pocketcut.core.Project
import dev.pocketcut.media.CompositionFactory
import kotlinx.coroutines.delay

/** Full screen changes the viewport, not the player, surface, media graph or playhead. */
@androidx.annotation.OptIn(UnstableApi::class, ExperimentalApi::class)
@Composable
internal fun FilmPreview(project: Project, expanded: Boolean, modifier: Modifier, onExpand: () -> Unit,
    initialPosition: () -> Long, seekMs: Long?, onSeekHandled: () -> Unit, onPosition: (Long, Boolean) -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val report by rememberUpdatedState(onPosition)
    var player by remember { mutableStateOf<CompositionPlayer?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var controlsVisible by remember { mutableStateOf(true) }
    var fill by rememberSaveable(expanded) { mutableStateOf(false) }
    DisposableEffect(project.id, project.clips, project.music, project.output, lifecycle) {
        var owned: CompositionPlayer? = null
        failure = null
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (player.playbackState != Player.STATE_IDLE) report(player.currentPosition.coerceAtLeast(0),
                    player.playbackState == Player.STATE_READY && !player.playWhenReady && player.playerError == null)
            }
            override fun onPlayerError(error: PlaybackException) { failure = error.localizedMessage ?: error.errorCodeName }
        }
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) owned?.pause() }
        lifecycle.addObserver(observer)
        try {
            val composition = CompositionFactory.create(project)
            val film = CompositionPlayer.Builder(context).build()
            owned = film
            film.addListener(listener)
            film.setComposition(composition, initialPosition().coerceIn(0, project.durationMs))
            film.prepare() // No autoplay on import, edit or return from background.
            player = film
        } catch (e: Exception) { failure = e.localizedMessage ?: "Could not prepare this film" }
        onDispose {
            lifecycle.removeObserver(observer)
            owned?.removeListener(listener)
            owned?.release()
            player = null
        }
    }
    LaunchedEffect(player) {
        val film = player ?: return@LaunchedEffect
        while (true) {
            if (film.isPlaying) report(film.currentPosition.coerceAtLeast(0), false)
            delay(200)
        }
    }
    LaunchedEffect(player, seekMs) {
        val film = player ?: return@LaunchedEffect
        if (seekMs != null) {
            film.pause()
            film.seekTo(seekMs.coerceIn(0, project.durationMs))
            report(film.currentPosition.coerceAtLeast(0), film.playbackState == Player.STATE_READY && film.playerError == null)
            onSeekHandled()
        }
    }
    Box(modifier.background(Color.Black).clipToBounds()) {
        val problem = failure
        if (problem == null) {
            AndroidView(
                factory = { FilmPlayerView(it).apply {
                    setShowNextButton(false); setShowPreviousButton(false)
                    setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                    setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { visibility ->
                        controlsVisible = visibility == View.VISIBLE
                    })
                } },
                update = { view ->
                    view.setFilmCanvas(project.output.width, project.output.height)
                    view.resizeMode = if (expanded && fill) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT
                    if (view.player !== player) view.player = player
                },
                onRelease = { it.player = null }, modifier = Modifier.fillMaxSize(),
            )
        } else Text("Film preview unavailable: $problem", color = Color.White, modifier = Modifier.align(Alignment.Center).padding(16.dp))
        if (controlsVisible || problem != null) {
            Row(modifier = Modifier.align(Alignment.TopEnd).then(if (expanded) Modifier.displayCutoutPadding() else Modifier)
                .padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (expanded && problem == null) ViewportButton(if (fill) "Fit entire film" else "Fill screen") { fill = !fill }
                ViewportButton(if (expanded) "Exit full screen" else "Full screen", onExpand)
            }
        }
    }
}

@Composable
private fun ViewportButton(label: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, colors = ButtonDefaults.textButtonColors(containerColor = Color.Black.copy(alpha = 0.72f), contentColor = Color.White)) { Text(label) }
}

/** CompositionPlayer does not always publish a VideoSize. The project's output canvas is authoritative. */
@androidx.annotation.OptIn(UnstableApi::class)
private class FilmPlayerView(context: Context) : PlayerView(context) {
    private var canvasWidth = 0
    private var canvasHeight = 0
    private val filmAspect get() = if (canvasHeight == 0) 0f else canvasWidth.toFloat() / canvasHeight

    fun setFilmCanvas(width: Int, height: Int) {
        if (width == canvasWidth && height == canvasHeight) return
        canvasWidth = width; canvasHeight = height
        // Resize the *view*, not its GL buffers: reallocating buffers loses the visible paused frame.
        (videoSurfaceView as? SurfaceView)?.holder?.setFixedSize(width, height)
        findViewById<AspectRatioFrameLayout>(androidx.media3.ui.R.id.exo_content_frame)?.setAspectRatio(filmAspect)
    }
    override fun onContentAspectRatioChanged(contentFrame: AspectRatioFrameLayout?, aspectRatio: Float) {
        super.onContentAspectRatioChanged(contentFrame, if (filmAspect > 0) filmAspect else aspectRatio)
    }
}

@Composable
internal fun ImmersiveFilmWindow() {
    val window = LocalActivity.current?.window ?: return
    DisposableEffect(window) {
        val view = window.decorView
        val bars = WindowCompat.getInsetsController(window, view)
        val previous = ViewCompat.getRootWindowInsets(view)
        val behavior = bars.systemBarsBehavior
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            bars.systemBarsBehavior = behavior
            for (type in listOf(WindowInsetsCompat.Type.statusBars(), WindowInsetsCompat.Type.navigationBars(), WindowInsetsCompat.Type.captionBar())) {
                if (previous?.isVisible(type) != false) bars.show(type) else bars.hide(type)
            }
        }
    }
}
