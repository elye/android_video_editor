package dev.pocketcut

import android.content.ContentValues
import android.graphics.Color
import android.graphics.Rect
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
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

    @Test fun wholeFilmPlaysAcrossJoinAndKeepsItsPausedViewportThroughFullscreen() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val resolver = instrumentation.targetContext.contentResolver
        val fixtures = mutableListOf<Uri>()
        fun fixture(name: String): VideoClip {
            val uri = requireNotNull(resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, "viewport-test-$name.mp4")
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }))
            fixtures.add(uri) // Track the exact insert even if copying the asset fails.
            instrumentation.context.assets.open("film-preview/$name.mp4").use { input ->
                requireNotNull(resolver.openOutputStream(uri)).use { output -> input.copyTo(output) }
            }
            return VideoClip(uri = uri.toString(), name = "$name.mp4", sourceDurationMs = 1_000)
        }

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
            assertPausedViewport()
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
