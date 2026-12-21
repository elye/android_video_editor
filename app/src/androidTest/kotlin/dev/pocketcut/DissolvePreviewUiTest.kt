package dev.pocketcut

import android.content.ContentValues
import android.net.Uri
import android.provider.MediaStore
import android.view.ViewGroup
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.core.view.descendants
import androidx.lifecycle.ViewModelProvider
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.pocketcut.core.*
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class DissolvePreviewUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val resolver get() = context.contentResolver
    private val fixtures = mutableMapOf<Uri, ByteArray>()
    private val cache get() = File(context.cacheDir, "film-previews")
    private fun operations() = cache.listFiles()?.toSet().orEmpty()
    private fun view(): PlayerView? = ui.activity.requireViewById<ViewGroup>(android.R.id.content)
        .descendants.filterIsInstance<PlayerView>().singleOrNull()

    private fun source(color: String): VideoClip {
        val bytes = instrumentation.context.assets.open("film-preview/dissolve-$color.mp4").use { it.readBytes() }
        val uri = requireNotNull(resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "dissolve-preview-${newId()}.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }))
        fixtures[uri] = bytes
        requireNotNull(resolver.openOutputStream(uri)).use { it.write(bytes) }
        return VideoClip(uri = uri.toString(), name = color, sourceDurationMs = 3_000)
    }

    private fun ready(excluding: Player? = null): Player {
        ui.waitUntil(60_000) {
            ui.runOnUiThread {
                val player = view()?.player
                player?.playerError?.let { throw AssertionError("Cached player failed", it) }
                player != null && player !== excluding && player.playbackState == Player.STATE_READY
            }
        }
        return ui.runOnUiThread { requireNotNull(view()?.player) }
    }

    @Test fun cachedPlayerSurvivesLabelsSelectionAndViewportButMediaEditsInvalidateIt() {
        val baseline = operations()
        val vm = ui.runOnIdle { ViewModelProvider(ui.activity)[EditorViewModel::class.java] }
        try {
            val clips = listOf(source("red").copy(transitionToNext = TransitionSpec(TransitionKind.CROSS_DISSOLVE, 1_000)), source("blue"))
            ui.runOnIdle { vm.change { it.copy(clips = clips) } }
            ui.waitUntil(10_000) { (operations() - baseline).isNotEmpty() }
            val cancelled = operations() - baseline
            // Edit while the original snapshot is encoding, before any ExoPlayer is attached.
            ui.runOnUiThread { vm.change { p -> p.copy(clips = p.clips.map { it.copy(volume = 0.7f) }) } }
            val film = ready()
            assertTrue("Dissolves must use the rendered-file player", film is ExoPlayer)
            val playerView = ui.runOnIdle { requireNotNull(view()) }
            val cached = ui.runOnIdle { File(requireNotNull(film.currentMediaItem!!.localConfiguration!!.uri.path)) }
            assertTrue(cached.isFile)
            assertFalse("Cancelled snapshot was attached", cached.parentFile in cancelled)
            ui.waitUntil(10_000) { cancelled.none { it.exists() } }
            ui.runOnIdle { film.seekTo(1_700); film.play() }
            ui.waitUntil(10_000) { ui.runOnUiThread { film.isPlaying && film.currentPosition > 1_850 } }
            val before = ui.runOnUiThread { film.currentPosition }
            ui.runOnIdle {
                vm.select(clips.last().id)
                vm.change { it.copy(name = "Preview rename") }
            }
            ui.onNodeWithText("Full screen").performClick()
            ui.runOnIdle {
                assertSame(playerView, view()); assertSame(film, view()?.player)
                assertTrue(film.playWhenReady)
                playerView.showController()
            }
            ui.onNodeWithText("Exit full screen").performClick()
            ui.runOnIdle {
                assertSame(playerView, view()); assertSame(film, view()?.player)
                assertTrue(film.currentPosition >= before)
                assertTrue(cached.isFile)
                film.pause(); film.seekTo(2_000)
            }
            ui.waitUntil(10_000) { ui.runOnUiThread { film.playbackState == Player.STATE_READY } }
            ui.runOnIdle { vm.change { p -> p.copy(clips = p.clips.map { it.copy(volume = 0.3f) }) } }
            val replacement = ready(excluding = film)
            val replacementFile = ui.runOnIdle { File(requireNotNull(replacement.currentMediaItem!!.localConfiguration!!.uri.path)) }
            ui.runOnIdle {
                assertFalse(replacement.playWhenReady)
                assertEquals(2_000L, replacement.currentPosition)
            }
            assertNotEquals(cached, replacementFile)
            ui.waitUntil(10_000) { !cached.exists() }
            ui.runOnIdle { vm.change { it.copy(clips = emptyList()) } }
            ui.waitUntil(10_000) { operations() == baseline }
            fixtures.forEach { (uri, bytes) ->
                assertArrayEquals(bytes, requireNotNull(resolver.openInputStream(uri)).use { it.readBytes() })
            }
        } finally {
            ui.runOnUiThread { vm.change { it.copy(clips = emptyList()) } }
            fixtures.keys.forEach { resolver.delete(it, null, null) }
        }
    }

    @Test fun exportingWhilePreparingCancelsThePrivatePreview() {
        val baseline = operations()
        val vm = ui.runOnIdle { ViewModelProvider(ui.activity)[EditorViewModel::class.java] }
        try {
            val clips = listOf(source("red").copy(transitionToNext = TransitionSpec(TransitionKind.CROSS_DISSOLVE, 1_000)), source("blue"))
            ui.runOnIdle { vm.change { it.copy(clips = clips) } }
            ui.waitUntil(10_000) { (operations() - baseline).isNotEmpty() }
            val pending = operations() - baseline
            ui.runOnUiThread { vm.export() }
            ui.waitUntil(10_000) { pending.none { it.exists() } }
            ui.runOnUiThread { vm.cancelExport() }
            ui.waitUntil(10_000) { !vm.state.value.exporting }
            assertFalse(vm.state.value.message.orEmpty().startsWith("Export failed"))
            ui.runOnIdle { vm.change { it.copy(clips = emptyList()) } }
            ui.waitUntil(10_000) { operations() == baseline }
        } finally {
            ui.runOnUiThread { vm.cancelExport() }
            ui.waitUntil(10_000) { !vm.state.value.exporting }
            ui.runOnUiThread { vm.change { it.copy(clips = emptyList()) } }
            vm.state.value.exportedUri?.let { resolver.delete(it, null, null) }
            fixtures.keys.forEach { resolver.delete(it, null, null) }
        }
    }

    @Test fun failedRenderOffersRetryAndDisposalCleansItsArtifacts() {
        val baseline = operations()
        val vm = ui.runOnIdle { ViewModelProvider(ui.activity)[EditorViewModel::class.java] }
        try {
            val missing = VideoClip(uri = "content://dev.pocketcut.missing/video", name = "Missing", sourceDurationMs = 3_000)
            ui.runOnIdle { vm.change { it.copy(clips = listOf(
                missing.copy(transitionToNext = TransitionSpec(TransitionKind.CROSS_DISSOLVE, 500)), missing.copy(id = newId()))) } }
            ui.waitUntil(15_000) { ui.onAllNodesWithText("Retry preview").fetchSemanticsNodes().isNotEmpty() }
            ui.waitUntil(10_000) { operations() == baseline }
            ui.onNodeWithText("Retry preview").performClick()
            ui.waitUntil(15_000) { ui.onAllNodesWithText("Retry preview").fetchSemanticsNodes().isNotEmpty() }
            ui.waitUntil(10_000) { operations() == baseline }
            ui.runOnIdle { assertNull(view()?.player) }
        } finally { ui.runOnUiThread { vm.change { it.copy(clips = emptyList()) } } }
    }
}
