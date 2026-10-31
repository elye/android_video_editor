# Architecture and extension guide

## Modules and boundaries

```text
Compose UI → EditorViewModel → immutable Project / ProjectHistory (:core)
                         ├── ProjectRepository → atomic app-private JSON
                         ├── MediaRepository → document grants and metadata
                         └── ExportEngine → CompositionFactory → Media3 → MediaStore
ClipPreview → EffectCompiler ← CompositionFactory
```

- `:core` is Kotlin/JVM with no Android dependency: serializable project model, validation, timeline operations, effect schemas and bounded undo/redo.
- `:app` supplies Android storage, media access, preview, export and Compose controls.
- All user media stays local. The packaged app has no INTERNET, microphone, camera, or broad storage permission. Media3 contributes the normal ACCESS_NETWORK_STATE permission, which does not allow internet access. The system document picker/provider can itself be cloud-backed; choose local files for fully offline operation.
- UI edits create immutable snapshots. Rendering never mutates the project; export captures one snapshot and locks editing until complete/cancelled.
- Named projects are explicitly saved. This version does not autosave. JSON contains retained content URIs, not bundled source files. Uninstalling clears projects and grants; copying JSON to another device alone will not transfer footage.

## Time and rendering contracts

- Domain time is integer **milliseconds**. `trimStartMs` is inclusive; `trimEndMs` is exclusive in the source file.
- Clip output duration is `(trimEndMs - trimStartMs) / speed`, rounded to the nearest millisecond. Export duration can vary by sample/frame boundaries. Summed rounding error is possible across many clips.
- ExoPlayer's clipped media position is relative to the trim start. Split converts it to source time by adding `trimStartMs`; do **not** multiply by playback speed.
- Only the Media3 adapter converts milliseconds to microseconds.
- Visual order: rotation/mirror → fit to output canvas → color effects → caption. Both preview and export call `EffectCompiler.videoEffects`.
- Export speed uses Media3's linked audio/video speed effect. The video sequence forces audio so silent-first/mixed-audio clips can share a sequence. This experimental API is pinned to Media3 1.8.0 and requires device tests.
- One finite video sequence determines export duration. An optional audio-only sequence loops to that duration. Input gain is per track, with no limiter; summed signals may clip.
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

## Bigger feature additions

Not every future feature fits an effect:

- **Transitions / multiple video layers:** add track start times, overlap rules, composition/mixing logic and a whole-project preview adapter. Sequential clip order alone is insufficient.
- **Keyframes:** add typed curves, interpolation rules and source/project time mapping. Validate and evaluate curves in `:core`, translate to Media3 transformations in `:app`.
- **Timed captions:** introduce overlay intervals and positioning, then render per presentation timestamp; do not overload the current static caption string.
- **Voice-over / waveform:** add a recorded-media repository with explicit microphone permission requested only for recording.
- **ML:** define cancellable local jobs, version/model provenance, licenses, memory/thermal budgets, and a user-visible fallback. Do not silently introduce a cloud dependency.
- **Reliable background export:** move export ownership into a foreground service with a notification, journal active outputs, and add process-death cleanup/resume tests.

## Failure and lifecycle boundaries

- Original files are never modified. Missing/revoked URIs fail visibly on import, project open or export.
- `AtomicFile` protects project saves. Invalid JSON, newer versions, unknown effects and excessive file size are rejected. Listing leaves unreadable files untouched and reports their count.
- Transformer is used on the main looper; metadata, project I/O and output copying use IO dispatchers. Cancellation stops transformation and cleans this operation's temporary output/pending gallery entry.
- Preview pauses when the activity stops and releases when removed from composition. Preview is removed during export to avoid competing decoder resources.
- Export survives rotation through the ViewModel, not process termination. Abrupt process death may leave private cache files or an unpublished MediaStore entry; recovery/journaling is a production-hardening task.
- In-memory history is bounded to 50 snapshots and is not persisted. Save before leaving. Draft caption text is committed only by Apply caption or its size control.
