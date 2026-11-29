package dev.pocketcut.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import dev.pocketcut.core.TimeInput
import dev.pocketcut.core.VideoClip
import dev.pocketcut.core.WaveformAccumulator
import dev.pocketcut.core.WaveformEnvelope
import dev.pocketcut.media.WaveformReader
import dev.pocketcut.media.WaveformResult
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.log10
import kotlin.math.roundToInt

private const val AUTO_LOAD_MS = 15_000L

/** Selected trim only: edits to volume, playback speed, captions, etc. must not cause another decode. */
@Composable
fun ClipWaveform(clip: VideoClip) {
    key(clip.id, clip.uri, clip.trimStartMs, clip.trimEndMs) {
        WaveformPanel(clip)
    }
}

@Composable
private fun WaveformPanel(clip: VideoClip) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var result by remember { mutableStateOf<WaveformResult?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var attempted by remember { mutableStateOf(false) }
    val eligible = clip.sourceSpanMs in 1..WaveformAccumulator.MAX_DURATION_MS
    fun load() {
        if (job != null || !eligible) return
        attempted = true
        result = null
        job = scope.launch {
            result = WaveformReader.read(context, clip)
            job = null
        }
    }
    fun cancel() { job?.cancel(); job = null }
    LifecycleStartEffect(Unit) {
        if (!attempted && clip.sourceSpanMs in 1..AUTO_LOAD_MS) load()
        onStopOrDispose { cancel() }
    }

    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Source waveform", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
            Text("${TimeInput.seconds(clip.trimStartMs)}–${TimeInput.seconds(clip.trimEndMs)} s in source · Mono, before volume and speed edits",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val loaded = result
            when {
                !eligible -> StatusText("Trim to 10 minutes or less to load a waveform.")
                job != null -> {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    StatusText("Reading source audio…")
                    OutlinedButton(onClick = ::cancel) { Text("Cancel waveform") }
                }
                loaded is WaveformResult.Decoded -> WaveformPlot(loaded.envelope)
                loaded == WaveformResult.NoTrack -> StatusText("This video has no audio track.")
                loaded == WaveformResult.EmptyTrim -> StatusText("The audio track has no samples in this trim.")
                else -> {
                    if (loaded is WaveformResult.Unavailable) StatusText(loaded.reason)
                    OutlinedButton(onClick = ::load) { Text(if (loaded is WaveformResult.Unavailable) "Retry waveform" else "Load waveform") }
                }
            }
        }
    }
}

@Composable
private fun StatusText(text: String) {
    Text(text, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun WaveformPlot(envelope: WaveformEnvelope) {
    val color = MaterialTheme.colorScheme.primary
    val axis = MaterialTheme.colorScheme.outline
    // Fixed dBFS scale across clips. Zero bins stay empty; waveforms are never normalized to their own peak.
    val heights = remember(envelope) {
        FloatArray(envelope.binCount) { i ->
            val value = envelope.magnitudeAt(i)
            if (value == 0) 0f else ((decibels(value) + 60.0) / 60.0).toFloat().coerceIn(0f, 1f)
        }
    }
    Canvas(Modifier.fillMaxWidth().height(64.dp).background(MaterialTheme.colorScheme.surface)) {
        val middle = size.height / 2f
        drawLine(axis, Offset(0f, middle), Offset(size.width, middle), strokeWidth = 1.dp.toPx())
        val step = size.width / heights.size
        heights.forEachIndexed { i, height ->
            if (height > 0) {
                val half = height * (middle - 2.dp.toPx())
                drawRect(color, Offset((i + 0.1f) * step, middle - half), Size(step * 0.8f, half * 2f))
            }
        }
    }
    // A single, visible text equivalent. Individual decorative bars must not become TalkBack stops.
    val at = envelope.peakSourceMs
    StatusText(if (at == null) "Silent: the decoded mono samples in this trim are all zero."
        else "Peak ${decibels(envelope.peakMagnitude).roundToInt()} dBFS at ${TimeInput.seconds(at)} s in source. Scale: −60 to 0 dBFS.")
}

private fun decibels(magnitude: Int): Double = 20.0 * log10(magnitude / 32768.0)
