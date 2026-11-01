# Architecture and extension guide

## Modules and boundaries

```text
Compose UI → EditorViewModel → immutable Project / ProjectHistory (:core)
                         ├── ProjectRepository → atomic app-private JSON
                         ├── MediaRepository → document grants and metadata
                         ├── LocalCaptionTranscriber → MediaExtractor/MediaCodec → mono PCM16 → Vosk
                         └── ExportEngine → CompositionFactory → Media3 → MediaStore
ClipPreview → EffectCompiler / CaptionTimeline ← CompositionFactory
```

- `:core` is Kotlin/JVM with no Android dependency: serializable project model, validation, timeline operations, effect schemas and bounded undo/redo.
- `:app` supplies Android storage, media access, preview, export and Compose controls.
- All user media stays local. The packaged app has no INTERNET, microphone, camera, or broad storage permission. Media3 contributes the normal ACCESS_NETWORK_STATE permission, which does not allow internet access. The system document picker/provider can itself be cloud-backed; choose local files for fully offline operation.
- UI edits create immutable snapshots. Rendering never mutates the project; export captures one snapshot and locks editing until complete/cancelled.
- Named projects are explicitly saved. This version does not autosave. JSON contains retained content URIs, not bundled source files. Uninstalling clears projects and grants; copying JSON to another device alone will not transfer footage.

## Time and rendering contracts

- Domain time is integer **milliseconds**. `trimStartMs` is inclusive; `trimEndMs` is exclusive in the source file.
- Clip output duration is `(trimEndMs - trimStartMs) / speed`. Individual display values are rounded, but project duration sums unrounded values before rounding once. Transition windows use fractional milliseconds internally to avoid drift across many speed-adjusted clips. Export boundaries still vary by media sample/frame tolerances.
- ExoPlayer's clipped media position is relative to the trim start. Split converts it to source time by adding `trimStartMs`; do **not** multiply by playback speed.
- Only the Media3 adapter converts milliseconds to microseconds.
- Visual order: rotation/mirror → fit to output canvas → color effects → static text → timed subtitles → boundary colour dip. Static edits share `EffectCompiler.videoEffects`; boundary timing shares `TransitionTimeline` and `TransitionEffect`.
- Export speed uses Media3's linked audio/video speed effect. The video sequence forces audio so silent-first/mixed-audio clips can share a sequence. This experimental API is pinned to Media3 1.8.0 and requires device tests.
- One finite video sequence determines export duration. `MusicPlan` expands the optional trimmed song into a finite sequence of explicitly clipped repeats, with an optional leading silent gap. The final repeat is shortened to the video end; non-looping songs can end sooner. A hard 1,000-segment limit prevents pathological allocation. Input gain is per track, with no limiter; summed signals may clip.
- Output is H.264/AAC MP4, fit/letterboxed to a 16:9, 9:16 or 1:1 canvas. The short edge is 720 or 1080. HDR export is tone-mapped to SDR; preview tone mapping may differ by device/display.

## Add a new visual effect

Use a stable ID rather than serializing Android objects. Brightness is the end-to-end example already in the app.

1. Add an `EffectDefinition` in `core/.../Effects.kt`, including parameter ranges and neutral defaults. Keep stable IDs and units. Schema defaults are validated by the core tests.
2. Add the same ID to `EffectCompiler.factories` in `app/.../media/EffectCompiler.kt`. The factory receives an `EffectSpec` and returns a Media3 `Effect`. The registry checks that all schema IDs have renderers.
3. Single-parameter effects without text automatically appear under **Look**. Add a dedicated Compose control if the effect needs other input types. Do not put temporary UI state into the persisted domain model.
4. `Timeline.setEffect` handles replacement and history. `ProjectCodec` already serializes the typed ID/value envelope, so no repository changes are required.
5. Add boundary, invalid-value, and JSON round-trip tests. For custom shaders, add golden-frame or decoded-output tests on a device. Check preview/export parity.

The existing brightness feature is a working template:

```kotlin
// core: stable ID, normalized parameter and validation bounds.
EffectDefinition("brightness", "Brightness", listOf(
    EffectParameter("amount", "Brightness", -1f, 1f, 0f),
))
// app: the matching renderer entry, used by preview and export.
"brightness" to { spec -> Brightness(spec.values.getValue("amount")) }
// Editing flows through the same history and persistence paths as other controls.
Timeline.setEffect(clip, EffectSpec("brightness", mapOf("amount" to 0.2f)))
```

For a new feature choose a new ID, schema and renderer; do not duplicate an existing ID or silently change its units. The core test suite already validates every registered default and rejects invalid/missing parameters.

Unknown effects fail closed instead of silently disappearing. Opening a newer project with an older app therefore produces an error and leaves the file untouched. For incompatible model changes, increment `PROJECT_VERSION` and add explicit migrations with fixtures before supporting the new version.

## v0.2 transitions, music and cutting

- `VideoClip.transitionToNext` owns the boundary following that clip. `NONE`, `FADE_BLACK` and `FADE_WHITE` are typed transition kinds, not generic `EffectSpec` IDs. Unknown enum values fail decoding. A last clip's outgoing setting is dormant until it has a following neighbor.
- Each dip fades the outgoing clip to a solid colour, then the incoming clip back from that colour. It does not overlap footage, change film duration or fade source audio. Half-duration is capped at half the duration of each neighbor, so incoming/outgoing windows cannot overlap inside a short clip.
- Export applies `TransitionEffect` as a composition-level RGB matrix after speed mapping, including over captions. Selected-clip preview converts clipped source time to project output time using its clip offset and speed. Linear-light RGB is blended toward black/white. Seeking is stateless; no first-frame timestamp heuristics are used.
- `Timeline.split`, `duplicate` and interior `removeRange` keep the original outgoing transition on the last retained piece/copy and insert a plain cut internally. Reordering moves the outgoing setting with its clip. Deleting a middle range is a ripple delete: no gap or mutation of source files.
- `TimeInput` parses decimal seconds with up to three fractional digits into exact source milliseconds. Slider edits are drafts until a Keep/Delete/Trim button is pressed. Numeric precision does not imply frame-accurate decoding.
- `MusicTrack` stores source duration/trim, project start, loop mode, gain and fades. `MusicPlan` maps source ranges to offsets in the complete audible bed. `EnvelopeVolumeProcessor` evaluates gain per PCM frame at that whole-bed offset, preventing fades from restarting on each repeat. Fades are shortened to half the audible bed when necessary. PCM16 is supported; unsupported formats fail explicitly.
- Solo song audition is screen-owned, pauses on backgrounding, and releases during export. It plays only the trimmed song at its configured volume; full-project timing, fades and mixing are not simulated by two independent players.
- Project schema **2** additively migrates schema 1 in memory. Existing clip edits, captions, URIs and music volume remain intact; absent transitions become cuts. Legacy music duration remains unknown until `MediaRepository.resolveLegacyMusic` reads the actual local file. No saved JSON is rewritten merely by opening it.
- Extend transitions by updating the typed model, blend/render mapping, timing tests and UI. An overlapping cross-dissolve cannot be implemented by simply adding another colour-dip enum case.

## v0.3 local speech and timed subtitles

- Project schema **3** additively migrates schemas 1 and 2. `VideoClip.captions` stores typed `CaptionCue` source intervals and text; `captionStyle` and `captionsEnabled` control display. No generic effect ID is added: timed cues are a dedicated model, not a static `caption` effect parameter. Unknown persisted fields still fail closed.
- `SpeechResultParser` reads Vosk word timing; `CaptionBuilder` groups words by length, duration and silence. `Captions.validate` enforces sorted non-overlapping source intervals, text bounds and cue limits. A pre-write UTF-8 byte-size check prevents saving projects that cannot be reopened under the 2 MB limit.
- `VideoSpeechDecoder` selects the first audio track, seeks with decoder preroll and streams decoded PCM. `SpeechPcmAdapter` clips by sample PTS, drops overlaps, fills timestamp gaps with silence, downmixes channels, and uses Media3 Sonic resampling to 16 kHz. Native recognition receives bounded PCM chunks; no intermediate audio file is created.
- `OfflineSpeechModel` unpacks only bundled, checksum-pinned English weights into its own no-backup cache. `LocalCaptionTranscriber` runs on a worker dispatcher, checks cancellation/resource limits, and closes decoder, recognizer and model handles. Vosk/JNA are the only new runtime libraries; no network or microphone permission is added.
- The editor locks mutation and removes media previews while generating captions. Only a successful nonempty result is applied as one undoable snapshot. Failure/cancel/silence preserves old cues. Regeneration confirms replacement of manual corrections. These jobs survive rotation, not process death.
- `CaptionTimeline` intersects source cues with trims and maps them to project time at clip speed. Splits, duplication and ripple deletion preserve source cues; no manual retiming is necessary. Lookup is stateless for seeks and uses half-open intervals.
- `TimedCaptionOverlay` wraps text into a cached bitmap with contrast backing and size/position controls. Preview adapts clipped source time to project time; export applies the same subtitle timeline at composition level after speed mapping and before transitions. Captions are burned into exported pixels, not a separate subtitle stream.
- See [LOCAL_CAPTIONS.md](LOCAL_CAPTIONS.md) for model provenance, language/resource boundaries and engine extension contracts. Vosk's compiled/native presence does not establish recognition accuracy or runtime compatibility.

## Bigger feature additions

Not every future feature fits an effect:

- **Overlapping cross-dissolves / multiple video layers:** add track start times, overlap rules, composition/mixing logic and a whole-project preview adapter. Sequential clip order alone is insufficient.
- **Keyframes:** add typed curves, interpolation rules and source/project time mapping. Validate and evaluate curves in `:core`, translate to Media3 transformations in `:app`.
- **Advanced subtitles:** add SRT/VTT import/export, word highlighting, subtitle translation or multiple language models through the dedicated cue model. Keep each model's license/provenance and do not introduce a cloud fallback.
- **Voice-over / waveform:** add a recorded-media repository with explicit microphone permission requested only for recording.
- **ML:** define cancellable local jobs, version/model provenance, licenses, memory/thermal budgets, and a user-visible fallback. Do not silently introduce a cloud dependency.
- **Reliable background export:** move export ownership into a foreground service with a notification, journal active outputs, and add process-death cleanup/resume tests.

## Failure and lifecycle boundaries

- Original files are never modified. Missing/revoked URIs fail visibly on import, project open or export.
- `AtomicFile` protects project saves. Invalid JSON, newer versions, unknown effects and excessive file size are rejected. Listing leaves unreadable files untouched and reports their count.
- Transformer is used on the main looper; metadata, project I/O and output copying use IO dispatchers. Cancellation stops transformation and cleans this operation's temporary output/pending gallery entry.
- Preview pauses when the activity stops and releases when removed from composition. Video preview is removed during song audition and both are removed during export or transcription to avoid competing decoder resources. Audition ownership is outside the lazy music panel so scrolling does not restart playback.
- Export survives rotation through the ViewModel, not process termination. Abrupt process death may leave private cache files or an unpublished MediaStore entry; recovery/journaling is a production-hardening task.
- In-memory history is bounded to 50 snapshots and is not persisted. Save before leaving. Draft caption text is committed only by Apply caption or its size control.
