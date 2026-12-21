package dev.pocketcut

import android.content.ContentValues
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.graphics.Rect
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.core.view.descendants
import androidx.lifecycle.ViewModelProvider
import androidx.media3.common.Player
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.CompositionPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.pocketcut.core.Canvas
import dev.pocketcut.core.VideoClip
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@androidx.annotation.OptIn(UnstableApi::class, ExperimentalApi::class)
@RunWith(AndroidJUnit4::class)
class FilmViewportUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    // Called only on the main thread. A second attached player view is itself a regression.
    private fun viewport(): PlayerView = ui.activity.requireViewById<ViewGroup>(android.R.id.content)
        .descendants.filterIsInstance<PlayerView>().single()

    private fun awaitPlayback(label: String, player: Player, predicate: () -> Boolean) {
        // MediaCodec and the Media3 playback thread run on device time, not the Compose test clock.
        val deadline = SystemClock.elapsedRealtime() + 30_000
        do {
            val reached = ui.runOnUiThread {
                player.playerError?.let { throw AssertionError("$label: ${it.errorCodeName}", it) }
                predicate()
            }
            if (reached) return
            SystemClock.sleep(25)
        } while (SystemClock.elapsedRealtime() < deadline)
        val status = ui.runOnUiThread { "state=${player.playbackState}, position=${player.currentPosition}, duration=${player.duration}" }
        fail("Timed out waiting for $label ($status)")
    }

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val resolver get() = instrumentation.targetContext.contentResolver
    private val fixtures = mutableListOf<Uri>()

    private fun fixtureUri(name: String): Uri {
        val uri = requireNotNull(resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "viewport-test-$name.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }))
        fixtures.add(uri) // Track the exact insert even if copying the asset fails.
        instrumentation.context.assets.open("film-preview/$name.mp4").use { input ->
            requireNotNull(resolver.openOutputStream(uri)).use { output -> input.copyTo(output) }
        }
        return uri
    }

    private fun awaitAxis(view: PlayerView, portrait: Boolean) = ui.waitUntil(timeoutMillis = 8_000) {
        ui.runOnUiThread { if (portrait) view.height > view.width else view.width > view.height }
    }

    private fun orientation(label: String) {
        val view = ui.runOnUiThread { viewport() }
        val timeout = ui.runOnUiThread {
            view.controllerShowTimeoutMs.also {
                // Keep controls visible while Compose creates the orientation menu, even under load.
                view.controllerShowTimeoutMs = 0
                view.showController()
            }
        }
        try {
            ui.waitUntil(5_000) { ui.onAllNodesWithText("Orientation").fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText("Orientation").assertIsDisplayed().performClick()
            ui.waitUntil(5_000) { ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText(label).assertIsDisplayed().performClick()
        } finally { ui.runOnUiThread { view.controllerShowTimeoutMs = timeout } }
    }

    @Test fun nativePortraitFillsPortraitScreen() = checkPortrait("portrait")
    @Test fun rotationTaggedPortraitFillsPortraitScreen() = checkPortrait("portrait-tagged")

    private fun checkPortrait(name: String) {
        val activity = ui.activity
        val prior = activity.requestedOrientation
        try {
            val uri = fixtureUri(name)
            // Supply a persistable read grant on this test's own fixture, as a picker would.
            activity.grantUriPermission(activity.packageName, uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            val vm = ui.runOnIdle { ViewModelProvider(activity)[EditorViewModel::class.java].also { it.importVideos(listOf(uri)) } }
            ui.waitUntil(10_000) { !vm.state.value.busy }
            assertEquals(vm.state.value.message, Canvas.PORTRAIT, vm.state.value.project.output.canvas)
            val view = ui.runOnIdle { viewport() }
            val film = ui.runOnIdle { requireNotNull(view.player) }
            awaitPlayback("prepared portrait film", film) { film.playbackState == Player.STATE_READY }
            ui.onNodeWithText("Full screen").performClick()
            awaitAxis(view, portrait = true)
            ui.onNodeWithText("Fit entire film").assertIsDisplayed()
            ui.runOnIdle { assertEquals(AspectRatioFrameLayout.RESIZE_MODE_ZOOM, view.resizeMode); view.hideController() }
            // The film is red on top, green in the middle and blue below, regardless of how it
            // is coded. Probe all four edges while paused; dimensions alone can't detect inner bars.
            ui.waitUntil(8_000) {
                val b = instrumentation.uiAutomation.takeScreenshot() ?: return@waitUntil false
                try {
                    fun pixel(x: Int, y: Int) = b.getPixel(b.width * x / 100, b.height * y / 100)
                    fun green(p: Int) = Color.green(p) > maxOf(Color.red(p), Color.blue(p)) + 50
                    val top = pixel(15, 3); val bottom = pixel(15, 97)
                    b.height > b.width && Color.red(top) > maxOf(Color.blue(top), Color.green(top)) + 50 &&
                        Color.blue(bottom) > maxOf(Color.green(bottom), Color.red(bottom)) + 50 &&
                        green(pixel(3, 50)) && green(pixel(97, 50))
                } finally { b.recycle() }
            }
            ui.runOnIdle { view.showController(); film.play() }
            awaitPlayback("advancing portrait film", film) { film.isPlaying && film.currentPosition > 250 }
            val before = ui.runOnUiThread { film.currentPosition }
            orientation("Landscape")
            awaitAxis(view, portrait = false)
            awaitPlayback("still playing after rotation", film) { film.isPlaying && film.currentPosition > before }
            ui.runOnIdle {
                assertSame(film, viewport().player)
                assertSame(view, viewport())
                assertEquals(AspectRatioFrameLayout.RESIZE_MODE_ZOOM, view.resizeMode)
                view.showController()
            }
            orientation("Portrait")
            awaitAxis(view, portrait = true)
            ui.runOnIdle { view.showController() }
            orientation("Follow device")
            ui.runOnIdle {
                assertEquals(ActivityInfo.SCREEN_ORIENTATION_USER, activity.requestedOrientation)
                activity.onBackPressedDispatcher.onBackPressed()
            }
            ui.onNodeWithTag("editor-list").assertIsDisplayed()
            ui.runOnIdle {
                assertEquals(prior, activity.requestedOrientation)
                assertSame(film, viewport().player)
                assertTrue(film.playWhenReady)
                assertEquals(Canvas.PORTRAIT, vm.state.value.project.output.canvas)
            }
        } finally { fixtures.forEach { resolver.delete(it, null, null) } }
    }

    @Test fun portraitPlaybackCanCoverBordersEncodedInTheFile() {
        try {
            val clip = VideoClip(uri = fixtureUri("portrait-bordered").toString(), name = "Bordered video", sourceDurationMs = 12_000)
            val model = ui.runOnIdle { ViewModelProvider(ui.activity)[EditorViewModel::class.java].also { vm ->
                vm.change { it.selectCanvas(Canvas.PORTRAIT).copy(clips = listOf(clip)) }
            } }
            val snapshot = model.state.value.project
            val view = ui.runOnIdle { viewport() }
            val film = ui.runOnIdle { requireNotNull(view.player) }
            awaitPlayback("prepared bordered portrait", film) { film.playbackState == Player.STATE_READY }
            ui.onNodeWithText("Full screen").performClick()
            awaitAxis(view, portrait = true)
            fun corners(expectGreen: Boolean) = ui.waitUntil(5_000) {
                val b = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
                try {
                    val middle = b.getPixel(b.width / 2, b.height / 3)
                    fun green(p: Int) = Color.green(p) > maxOf(Color.red(p), Color.blue(p)) + 40
                    b.height > b.width && green(middle) && listOf(2 to 2, 98 to 2, 2 to 98, 98 to 98).all { (x, y) ->
                        green(b.getPixel(x * b.width / 100, y * b.height / 100)) == expectGreen
                    }
                } finally { b.recycle() }
            }
            ui.runOnIdle { view.hideController() }; corners(false)
            ui.runOnIdle { view.showController() }
            ui.onNodeWithContentDescription("Full-screen picture zoom").performSemanticsAction(SemanticsActions.SetProgress) { it(3f) }
            ui.runOnIdle { view.hideController(); film.play() }
            awaitPlayback("playing zoomed portrait", film) { film.isPlaying && film.currentPosition > 250 }
            corners(true)
            ui.runOnIdle { film.pause(); view.showController() }
            ui.onNodeWithText("Fit entire film").performClick()
            ui.runOnIdle { view.hideController() }; corners(false)
            assertEquals(snapshot, model.state.value.project)
        } finally { fixtures.forEach { resolver.delete(it, null, null) } }
    }

    @Test fun fullscreenDoesNotRemainInAnOrientationCompatibilityBox() {
        try {
            val clip = VideoClip(uri = fixtureUri("portrait").toString(), name = "Portrait", sourceDurationMs = 12_000)
            ui.runOnIdle { ViewModelProvider(ui.activity)[EditorViewModel::class.java].change {
                it.selectCanvas(Canvas.PORTRAIT).copy(clips = listOf(clip))
            } }
            val view = ui.runOnIdle { viewport() }
            val film = ui.runOnIdle { requireNotNull(view.player) }
            awaitPlayback("portrait", film) { film.playbackState == Player.STATE_READY }
            ui.onNodeWithText("Full screen").performClick()
            orientation("Landscape")
            ui.waitUntil(8_000) {
                val b = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
                try { ui.runOnUiThread {
                    // A supported request rotates the *display*. A refused request must release
                    // the lock rather than accepting a 4:3 window inside a portrait display.
                    val settled = b.width > b.height || ui.activity.requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_USER
                    settled && view.width == b.width && view.height == b.height
                } } finally { b.recycle() }
            }
            ui.runOnIdle { assertSame(film, viewport().player); assertFalse(film.playWhenReady) }
        } finally { fixtures.forEach { resolver.delete(it, null, null) } }
    }

    @Test fun portraitInsideLandscapeCanvasFillsDisplayWithoutChangingProject() {
        val activity = ui.activity
        try {
            // Old saved projects can legitimately contain a portrait shot fitted into a 16:9 canvas.
            val clip = VideoClip(uri = fixtureUri("portrait-tagged").toString(), name = "Phone movie", sourceDurationMs = 12_000)
            val next = VideoClip(uri = fixtureUri("blue").toString(), name = "Landscape", sourceDurationMs = 1_000)
            val vm = ui.runOnIdle { ViewModelProvider(activity)[EditorViewModel::class.java].also { model ->
                model.change { it.selectCanvas(Canvas.LANDSCAPE).copy(clips = listOf(clip, next)) }
            } }
            val original = vm.state.value.project
            val view = ui.runOnIdle { viewport() }
            val film = ui.runOnIdle { requireNotNull(view.player) }
            awaitPlayback("prepared legacy film", film) { film.playbackState == Player.STATE_READY }
            ui.onNodeWithText("Full screen").performClick()
            // On entry, match the actual portrait picture rather than the stored landscape canvas.
            awaitAxis(view, portrait = true)
            ui.waitUntil(5_000) { ui.runOnUiThread { activity.requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT } }
            ui.runOnIdle { view.hideController(); film.play() }
            awaitPlayback("old project playing in portrait", film) { film.isPlaying && film.currentPosition > 250 }
            ui.waitUntil(5_000) {
                val b = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
                try {
                    val left = b.getPixel(2, b.height / 2); val right = b.getPixel(b.width - 3, b.height / 2)
                    val top = b.getPixel(b.width / 4, 2); val bottom = b.getPixel(b.width / 4, b.height - 3)
                    b.height > b.width && Color.green(left) > 100 && Color.green(right) > 100 &&
                        Color.red(top) > 100 && Color.blue(bottom) > 100
                } finally { b.recycle() }
            }
            ui.runOnIdle { film.pause(); view.showController() }
            awaitPlayback("pause acknowledged", film) { !film.isPlaying && !film.playWhenReady }
            val pausedAt = ui.runOnUiThread { film.currentPosition }
            // Force landscape so scaling the canvas alone can't hide the inner pillars.
            orientation("Landscape")
            awaitAxis(view, portrait = false)
            ui.onNodeWithText("Fit entire film").assertIsDisplayed() // Rotating must not disable Fill.
            fun edges(green: Boolean) {
                ui.waitForIdle()
                val deadline = SystemClock.elapsedRealtime() + 5_000
                var samples = emptyList<Int>()
                do {
                    val b = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
                    try { samples = listOf(2, 98).map { x -> b.getPixel(b.width * x / 100, b.height / 2) } }
                    finally { b.recycle() }
                    if (samples.all { p -> if (green) Color.green(p) > maxOf(Color.red(p), Color.blue(p)) + 40
                            else maxOf(Color.red(p), Color.green(p), Color.blue(p)) < 20 }) return
                    SystemClock.sleep(100)
                } while (SystemClock.elapsedRealtime() < deadline)
                val geometry = ui.runOnUiThread {
                    val frame = view.requireViewById<View>(androidx.media3.ui.R.id.exo_content_frame)
                    "viewport=${view.width}×${view.height}, canvas=${frame.width}×${frame.height} scale=${frame.scaleX}, mode=${view.resizeMode}"
                }
                fail("Expected ${if (green) "picture" else "black bars"} at left/right edges, got ${samples.map { Integer.toHexString(it) }}; $geometry")
            }
            edges(true)
            ui.onNodeWithText("Fit entire film").performClick()
            edges(false)
            ui.runOnIdle {
                assertFalse(film.playWhenReady)
                assertTrue("Paused playhead jumped", kotlin.math.abs(pausedAt - film.currentPosition) <= 50)
                view.showController()
            }
            ui.onNodeWithText("Fill screen").performClick()
            ui.runOnIdle { film.play() }
            awaitPlayback("playing cropped video", film) { film.isPlaying && film.currentPosition > 250 }
            edges(true)
            ui.runOnIdle { film.pause(); film.seekTo(12_300) }
            awaitPlayback("seeked landscape frame", film) { film.playbackState == Player.STATE_READY && film.currentPosition == 12_300L }
            // Pausing shows the native controller's 80% black scrim; sample the picture, not its controls.
            ui.runOnIdle { view.hideController() }
            var seekStatus = ""
            try {
                ui.waitUntil(5_000) {
                    val b = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
                    try {
                        val color = b.getPixel(b.width / 4, b.height / 2)
                        ui.runOnUiThread {
                            val scale = view.requireViewById<View>(androidx.media3.ui.R.id.exo_content_frame).scaleX
                            seekStatus = "pixel=${Integer.toHexString(color)}, scale=$scale, position=${film.currentPosition}, state=${film.playbackState}, error=${film.playerError}"
                            Color.blue(color) > 80 && scale == 1f
                        }
                    } finally { b.recycle() }
                }
            } catch (e: androidx.compose.ui.test.ComposeTimeoutException) { throw AssertionError(seekStatus, e) }
            ui.runOnIdle { activity.onBackPressedDispatcher.onBackPressed() }
            ui.onNodeWithTag("editor-list").assertIsDisplayed()
            ui.runOnIdle { assertSame(film, viewport().player); assertEquals(original, vm.state.value.project) }
        } finally { fixtures.forEach { resolver.delete(it, null, null) } }
    }

    @Test fun wholeFilmPlaysAcrossJoinAndKeepsItsPausedViewportThroughFullscreen() {
        fun fixture(name: String) = VideoClip(uri = fixtureUri(name).toString(), name = "$name.mp4", sourceDurationMs = 1_000)

        try {
            val red = fixture("red")
            val blue = fixture("blue")
            val vm = ui.runOnIdle {
                ViewModelProvider(ui.activity)[EditorViewModel::class.java].also {
                    it.change { project -> project.copy(clips = listOf(red, blue)) }
                    it.select(blue.id)
                }
            }
            ui.onNodeWithTag("editor-list").assertIsDisplayed()
            val view = ui.runOnIdle { viewport() }
            val film = ui.runOnIdle { requireNotNull(view.player as? CompositionPlayer) { "Expected whole-film player in the editor" } }
            awaitPlayback("prepared two-second film", film) { film.playbackState == Player.STATE_READY && film.duration == 2_000L }
            ui.onNodeWithText("Full screen").assertIsDisplayed()
            ui.runOnUiThread {
                assertEquals(blue.id, vm.state.value.selectedId)
                assertFalse("Editor must not autoplay", film.playWhenReady)
                assertEquals("Film starts at the first clip", 0L, film.currentPosition)
                assertTrue(view.useController)
                view.showController()
                val playPause = view.requireViewById<View>(androidx.media3.ui.R.id.exo_play_pause)
                assertTrue("Native play/pause button is visible", playPause.isShown)
                assertTrue(playPause.performClick())
            }
            // No seek until the native player's clock has advanced into the second clip.
            awaitPlayback("playback past the one-second join", film) { film.currentPosition > 1_000L }
            ui.runOnUiThread { film.seekTo(1_300L); film.pause() }
            awaitPlayback("paused seek in second clip", film) {
                film.playbackState == Player.STATE_READY && !film.playWhenReady && film.currentPosition in 1_250L..1_350L
            }
            val pausedAt = ui.runOnUiThread { view.showController(); film.currentPosition }
            fun assertPausedViewport() = ui.runOnIdle {
                assertSame("PlayerView was replaced", view, viewport())
                assertSame("CompositionPlayer was replaced", film, view.player)
                assertFalse("Changing viewport restarted playback", film.playWhenReady)
                assertTrue("Paused position changed from $pausedAt to ${film.currentPosition}",
                    film.currentPosition in (pausedAt - 50)..(pausedAt + 50))
            }

            ui.onNodeWithText("Full screen").performClick()
            ui.onNodeWithText("Exit full screen").assertIsDisplayed()
            awaitAxis(view, portrait = false) // Landscape film matches its canvas on entry.
            ui.runOnIdle { assertEquals(AspectRatioFrameLayout.RESIZE_MODE_ZOOM, view.resizeMode) }
            orientation("Portrait")
            awaitAxis(view, portrait = true)
            assertPausedViewport()
            ui.onNodeWithText("Fit entire film").performClick()
            ui.runOnIdle {
                val content = ui.activity.requireViewById<View>(android.R.id.content)
                val window = Rect()
                val visible = Rect()
                assertTrue(content.getGlobalVisibleRect(window))
                assertTrue(view.getGlobalVisibleRect(visible))
                assertEquals("Expanded viewport must cover the activity content", window, visible)
                assertEquals(AspectRatioFrameLayout.RESIZE_MODE_FIT, view.resizeMode)
            }
            ui.onNodeWithText("Fill screen").performClick()
            ui.onNodeWithText("Fit entire film").assertIsDisplayed()
            ui.runOnIdle { assertEquals(AspectRatioFrameLayout.RESIZE_MODE_ZOOM, view.resizeMode) }
            // A resized SurfaceView can have the correct bounds/mode/time yet show only black
            // until playback restarts. Check a screen pixel well away from text and transport controls.
            ui.waitUntil(timeoutMillis = 5_000) {
                val bitmap = instrumentation.uiAutomation.takeScreenshot() ?: return@waitUntil false
                try {
                    val pixel = bitmap.getPixel(bitmap.width / 5, bitmap.height / 4)
                    Color.blue(pixel) > maxOf(Color.red(pixel), Color.green(pixel)) + 35
                } finally { bitmap.recycle() }
            }
            ui.onNodeWithText("Fit entire film").performClick()
            ui.runOnIdle { assertEquals(AspectRatioFrameLayout.RESIZE_MODE_FIT, view.resizeMode) }
            ui.onNodeWithText("Exit full screen").performClick()
            ui.onNodeWithTag("editor-list").assertIsDisplayed()
            assertPausedViewport()

            ui.onNodeWithText("Full screen").performClick()
            ui.onNodeWithText("Exit full screen").assertIsDisplayed()
            ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }
            ui.onNodeWithText("Full screen").assertIsDisplayed()
            ui.onNodeWithTag("editor-list").assertIsDisplayed()
            assertPausedViewport()
        } finally {
            fixtures.forEach { resolver.delete(it, null, null) }
        }
    }
}
