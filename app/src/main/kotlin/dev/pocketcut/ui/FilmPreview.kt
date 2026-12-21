package dev.pocketcut.ui

import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.Point
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.CompositionPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import dev.pocketcut.core.Canvas
import dev.pocketcut.core.FilmLayout
import dev.pocketcut.core.Project
import dev.pocketcut.core.VideoClip
import dev.pocketcut.media.CompositionFactory
import dev.pocketcut.media.RenderedPreviewCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Full screen changes the viewport, not the player, surface, media graph or playhead. */
@androidx.annotation.OptIn(UnstableApi::class, ExperimentalApi::class)
@Composable
internal fun FilmPreview(project: Project, displayedClip: VideoClip?, expanded: Boolean, modifier: Modifier, onExpand: () -> Unit,
    initialPosition: () -> Long, seekMs: Long?, onSeekHandled: (Long) -> Unit, onPosition: (Long, Boolean) -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val report by rememberUpdatedState(onPosition)
    val startingPosition by rememberUpdatedState(initialPosition)
    val scope = rememberCoroutineScope()
    val snapshot = remember(project) { RenderedPreviewCache.snapshot(project) }
    val renderFirst = remember(snapshot) { FilmLayout(snapshot.clips).hasOverlaps }
    var player by remember { mutableStateOf<Player?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var rendering by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<Int?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var controlsVisible by remember { mutableStateOf(true) }
    var fillOverride by rememberSaveable(expanded) { mutableStateOf<Boolean?>(null) }
    var extraZoom by rememberSaveable(expanded) { mutableFloatStateOf(1f) }
    val aspects = remember(snapshot) { mutableStateMapOf<String, Float>() }
    // Match the shot on entry, not the bars around it. Don't rotate at each cut in a mixed film.
    val entryId = rememberSaveable(expanded) { displayedClip?.id.orEmpty() }
    val entryAspect = aspects[entryId]
    val matchCanvas = when {
        entryAspect == null -> project.output.canvas
        entryAspect < 1f -> Canvas.PORTRAIT
        entryAspect > 1f -> Canvas.LANDSCAPE
        else -> Canvas.SQUARE
    }
    // A window rotation changes geometry, not the viewer's framing choice.
    val fill = fillOverride ?: (matchCanvas != Canvas.SQUARE)
    var orientation by rememberSaveable(expanded) { mutableStateOf(FilmOrientation.MATCH) }
    var orientationNotice by remember(expanded) { mutableStateOf(false) }
    if (expanded) ImmersiveFilmWindow(orientation.request(matchCanvas)) {
        orientation = FilmOrientation.DEVICE
        orientationNotice = true
        if (fillOverride == null) fillOverride = true
    }
    DisposableEffect(snapshot, retry, lifecycle) {
        var active = true
        var owned: Player? = null
        failure = null
        rendering = renderFirst
        progress = null
        controlsVisible = true
        report(startingPosition().coerceIn(0, snapshot.durationMs), false)
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (active && player.playbackState != Player.STATE_IDLE) report(player.currentPosition.coerceAtLeast(0),
                    player.playbackState == Player.STATE_READY && !player.playWhenReady && player.playerError == null)
            }
            override fun onPlayerError(error: PlaybackException) {
                if (active) failure = error.localizedMessage ?: error.errorCodeName
            }
        }
        fun release() {
            val film = owned
            owned = null
            film?.removeListener(listener)
            film?.release()
            if (player === film) player = null
        }
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) owned?.pause() }
        lifecycle.addObserver(observer)
        val main = Handler(Looper.getMainLooper())
        val aspectChanged: (String, Float) -> Unit = { id, aspect ->
            // GL callbacks from a cancelled snapshot must not change the replacement viewport.
            main.post { if (active) aspects[id] = aspect }
        }
        val job = scope.launch {
            try {
                if (renderFirst) {
                    // Media3 1.10.1 live multi-input preview stalls at a secondary gap -> video.
                    // Encode the exact export graph locally; ExoPlayer then owns its film clock.
                    RenderedPreviewCache(context).withPreview(snapshot,
                        onProgress = { if (active) progress = it }, onPictureAspect = aspectChanged) { file ->
                        if (!active) return@withPreview
                        try {
                            val film = ExoPlayer.Builder(context).build()
                            owned = film
                            film.addListener(listener)
                            film.setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(file)),
                                startingPosition().coerceIn(0, snapshot.durationMs))
                            film.prepare()
                            player = film
                            rendering = false
                            awaitCancellation()
                        } finally { release() }
                    }
                } else {
                    val composition = CompositionFactory.create(snapshot, aspectChanged)
                    // Serial films need the default single-input graph; 1.10.1's multi-input
                    // graph can stall paused cross-item seeks even with only one video lane.
                    val film = CompositionPlayer.Builder(context).build()
                    owned = film
                    film.addListener(listener)
                    film.setComposition(composition, startingPosition().coerceIn(0, snapshot.durationMs))
                    film.prepare() // No autoplay on import, edit or return from background.
                    player = film
                    awaitCancellation()
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (active) { rendering = false; failure = e.localizedMessage ?: "Could not prepare this film" }
            } finally { release() }
        }
        onDispose {
            active = false
            lifecycle.removeObserver(observer)
            release()
            job.cancel() // Releases the encoder and deletes only this operation's private preview.
        }
    }
    LaunchedEffect(player) {
        val film = player ?: return@LaunchedEffect
        while (true) {
            if (film.isPlaying) report(film.currentPosition.coerceAtLeast(0), false)
            delay(if (film.isPlaying) 66 else 200) // Follow the film clock without polling a paused decoder at display rate.
        }
    }
    LaunchedEffect(player, seekMs) {
        val film = player ?: return@LaunchedEffect
        if (seekMs != null) {
            film.pause()
            // Coalesce drag updates while Media3 is preparing the previous decoded frame. A
            // newer LaunchedEffect cancels this wait, so the final release position always wins.
            while (film.playbackState == Player.STATE_BUFFERING && film.playerError == null) delay(16)
            if (film.playerError != null) { onSeekHandled(seekMs); return@LaunchedEffect }
            film.seekTo(seekMs.coerceIn(0, project.durationMs))
            report(film.currentPosition.coerceAtLeast(0), film.playbackState == Player.STATE_READY && film.playerError == null)
            onSeekHandled(seekMs)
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
                    // Motion can pan away from center; preserve that authored framing rather than
                    // assuming the original fitted rectangle is still centered after the camera edit.
                    view.setPictureCrop(if (expanded && fill && displayedClip?.motion == null) aspects[displayedClip?.id] else null,
                        if (expanded && fill) extraZoom else 1f)
                    if (view.player !== player) view.player = player
                },
                onRelease = { it.player = null }, modifier = Modifier.fillMaxSize(),
            )
        }
        if (rendering || problem != null) {
            Column(Modifier.align(Alignment.Center).background(Color.Black.copy(alpha = 0.85f)).padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (problem != null) {
                    Text("Film preview unavailable: $problem", color = Color.White)
                    TextButton(onClick = { retry++ }) { Text("Retry preview") }
                } else {
                    Text("Preparing cross-dissolve preview", color = Color.White)
                    val percent = progress
                    if (percent == null) LinearProgressIndicator(Modifier.width(200.dp))
                    else {
                        LinearProgressIndicator(progress = { percent / 100f }, modifier = Modifier.width(200.dp))
                        Text("$percent%", color = Color.White)
                    }
                    Text("Rendering on this device. Edits restart the preview.", color = Color.White,
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (controlsVisible || problem != null || rendering) {
            Column(modifier = Modifier.align(Alignment.TopEnd).then(if (expanded) Modifier.displayCutoutPadding() else Modifier)
                .padding(4.dp), horizontalAlignment = Alignment.End) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (expanded) {
                        Box {
                            var menu by remember { mutableStateOf(false) }
                            ViewportButton("Orientation") { menu = true }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                FilmOrientation.entries.forEach { option ->
                                    DropdownMenuItem(text = { Text(option.label) },
                                        trailingIcon = { if (option == orientation) Text("✓") },
                                        onClick = { orientation = option; orientationNotice = false; menu = false })
                                }
                            }
                        }
                        if (problem == null) ViewportButton(if (fill) "Fit entire film" else "Fill screen") {
                            fillOverride = !fill; extraZoom = 1f
                        }
                    }
                    ViewportButton(if (expanded) "Exit full screen" else "Full screen", onExpand)
                }
                if (orientationNotice) Text("Display rotation is restricted. Following device.",
                    color = Color.White, modifier = Modifier.background(Color.Black.copy(alpha = 0.72f)).padding(4.dp))
                if (expanded && fill && problem == null) {
                    Row(Modifier.background(Color.Black.copy(alpha = 0.72f)).padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("Zoom", color = Color.White)
                        Slider(value = extraZoom, onValueChange = { extraZoom = it }, valueRange = 1f..4f,
                            modifier = Modifier.width(120.dp).semantics { contentDescription = "Full-screen picture zoom" })
                    }
                }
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

    private val frame get() = findViewById<AspectRatioFrameLayout>(androidx.media3.ui.R.id.exo_content_frame)
    private var pictureAspect: Float? = null
    private var extraZoom = 1f

    fun setPictureCrop(aspect: Float?, zoom: Float) {
        if (pictureAspect == aspect && extraZoom == zoom) return
        pictureAspect = aspect; extraZoom = zoom
        updatePictureScale()
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        updatePictureScale()
    }

    private fun updatePictureScale() {
        val content = frame ?: return
        if (content.width <= 0 || content.height <= 0 || filmAspect <= 0) return
        val source = pictureAspect
        val scale = if (source != null && source.isFinite() && source > 0) {
            // Media3 already fitted the source inside the film canvas. Scale *that rectangle*
            // to cover the viewport, not the entire (potentially pillarboxed) canvas. Use
            // measured pixel sizes to account for the outer Fit/Zoom pass and multi-window.
            val pictureWidth = content.width * minOf(1f, source / filmAspect)
            val pictureHeight = content.height * minOf(1f, filmAspect / source)
            maxOf(1f, width / pictureWidth, height / pictureHeight)
        } else 1f
        content.scaleX = scale * extraZoom
        content.scaleY = scale * extraZoom
    }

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

private enum class FilmOrientation(val label: String) {
    MATCH("Match video"), DEVICE("Follow device"), PORTRAIT("Portrait"), LANDSCAPE("Landscape");

    fun request(canvas: Canvas): Int = when {
        this == PORTRAIT || (this == MATCH && canvas == Canvas.PORTRAIT) -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        this == LANDSCAPE || (this == MATCH && canvas == Canvas.LANDSCAPE) -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        else -> ActivityInfo.SCREEN_ORIENTATION_USER
    }
}

@Composable
private fun ImmersiveFilmWindow(request: Int, onLetterboxed: () -> Unit) {
    val activity = LocalActivity.current ?: return
    val window = activity.window
    DisposableEffect(activity) {
        val priorOrientation = activity.requestedOrientation
        val view = window.decorView
        val bars = WindowCompat.getInsetsController(window, view)
        val previous = ViewCompat.getRootWindowInsets(view)
        val cutout = window.attributes.layoutInDisplayCutoutMode
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30) WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        val behavior = bars.systemBarsBehavior
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            activity.requestedOrientation = priorOrientation
            window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = cutout }
            bars.systemBarsBehavior = behavior
            for (type in listOf(WindowInsetsCompat.Type.statusBars(), WindowInsetsCompat.Type.navigationBars(), WindowInsetsCompat.Type.captionBar())) {
                if (previous?.isVisible(type) != false) bars.show(type) else bars.hide(type)
            }
        }
    }
    LaunchedEffect(activity, request) { activity.requestedOrientation = request }
    val config = LocalConfiguration.current
    val fallback by rememberUpdatedState(onLetterboxed)
    LaunchedEffect(activity, request, config.screenWidthDp, config.screenHeightDp) {
        if (request == ActivityInfo.SCREEN_ORIENTATION_USER) return@LaunchedEffect
        // Wait for window-manager rotation and the new surface layout before diagnosing a box.
        delay(700)
        if (activity.isInMultiWindowMode || activity.isInPictureInPictureMode || activity.requestedOrientation != request) return@LaunchedEffect
        val decor = window.decorView
        @Suppress("DEPRECATION") val display = activity.windowManager.defaultDisplay
        val available = if (Build.VERSION.SDK_INT >= 30) {
            // An Activity's metrics may be sandboxed to its compatibility letterbox. Query the
            // display independently of that Activity, not the physical panel's native resolution.
            val displayContext = activity.applicationContext.createDisplayContext(display)
                .createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION, null)
            displayContext.getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds.let { Point(it.width(), it.height()) }
        } else Point().also { @Suppress("DEPRECATION") display.getRealSize(it) }
        val clipped = decor.width < available.x * 0.95f || decor.height < available.y * 0.95f
        if (decor.width > 0 && decor.height > 0 && clipped) fallback()
    }
}
