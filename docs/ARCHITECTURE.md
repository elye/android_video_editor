# Architecture and extension guide

## Modules and boundaries

```text
Compose UI → EditorViewModel → immutable Project / ProjectHistory (:core)
                         ├── ProjectRepository → atomic app-private JSON
                         ├── MediaRepository → document grants and metadata
                         ├── LocalCaptionTranscriber → MediaExtractor/MediaCodec → mono PCM16 → Vosk
                         └── ExportEngine → CompositionFactory → Media3 → MediaStore
FilmPreview (inline / immersive) → CompositionPlayer ← CompositionFactory (cuts / colour dips)
FilmPreview (dissolves) → local preview render → ExoPlayer ← same CompositionFactory
FilmClock → ReviewRuler / selected-clip playhead tools
```

- `:core` is Kotlin/JVM with no Android dependency: serializable project model, validation, timeline operations, effect schemas and bounded undo/redo.
- `:app` supplies Android storage, media access, preview, export and Compose controls.
- All user media stays local. The packaged app has no INTERNET, microphone, camera, or broad storage permission. The debug APK includes the normal ACCESS_NETWORK_STATE and WAKE_LOCK permissions; neither allows internet access. The system document picker/provider can itself be cloud-backed; choose local files for fully offline operation.
- UI edits create immutable snapshots. Rendering never mutates the project; export captures one snapshot and locks editing until complete/cancelled.
- Named projects are explicitly saved. The name field accepts an empty draft without putting an invalid name into the project. On save, an empty draft gets the first available `Untitled film` name. The repository checks trimmed names case-insensitively and writes under the same process-wide lock. A collision returns the persisted snapshot; overwrite must confirm that exact target again at write time. Ambiguous legacy names require another name unless the target is the current project's own ID. The editor checks the active ID before resolving the name draft. An existing save returns its action choices without writing. Save changes revalidates the reviewed ID and saved contents and keeps the original title. Save As allocates a fresh ID, writes the latest editor snapshot, and refuses collisions. Rename from Save writes that snapshot under the new title while retaining the ID. Open-list Rename on the active project does the same; renaming a different project revalidates its row and changes only its stored title, preserving legacy JSON. Library listing, rename, and delete use picker-local loading state, so they do not mark or refresh the editor unless their target is active. Browsing never discards edits; actually opening a save still prompts if the editor is dirty. This version does not autosave. JSON contains retained content URIs, not bundled source files. Uninstalling clears projects and grants; copying JSON to another device alone will not transfer footage.

- Project deletion is a two-step local operation. Under the repository lock, prepare and confirm verify the selected row and the regular JSON file’s identity and digest. A changed or missing file, or an incomplete atomic save, invalidates the confirmation. Only that JSON is unlinked; no media URIs are opened and no exports or grants are removed. Deleting the active save drops its saved baseline without clearing the editor or undo history. Its next explicit save uses a fresh ID.

## Time and rendering contracts

- Domain time is integer **milliseconds**. `trimStartMs` is inclusive; `trimEndMs` is exclusive in the source file.
- Clip output duration is `(trimEndMs - trimStartMs) / speed`. `FilmLayout` accumulates unrounded spans minus adjacent dissolve overlaps before rounding the project duration once. Transition windows use fractional milliseconds internally to avoid drift across many speed-adjusted clips. Export boundaries still vary by media sample/frame tolerances.
- The editor player uses project time. `FilmClock` maps a paused film tick into the selected clip only if the tick lies in that clip's half-open output interval: trim-relative source time is `(filmMs − clipStartInFilmMs) × speed`. During an overlap both neighbors have valid source positions; the displayed/seek-selected clip uses the layout's ownership convention. Split adds `trimStartMs` once. The historical single-item ExoPlayer adapter uses a different, clipped-source clock.
- Only the Media3 adapter converts milliseconds to microseconds.
- Visual order: rotation/mirror → fit to output canvas → color effects → static text → timed subtitles → boundary colour dip. Static edits share `EffectCompiler.videoEffects`; boundary timing shares `TransitionTimeline` and `TransitionEffect`.
- The film preview and export each build a fresh composition from the same factory. Media3 1.10.1's `EditedMediaItem.Builder.setSpeed` applies clip speed to both audio and video. The primary visual sequence declares audio and video; dissolves add a second alternating visual sequence. Zero, one or two further sequences declare music audio only. Every item has a known source duration. The serial film preview opts in to the experimental `CompositionPlayer` and writes no media. Dissolve films instead render a scoped local preview MP4 using the same factory, then play it with `ExoPlayer`. Seeking never mutates the project; explicit playhead edits use the checked `FilmClock` mapping. Device playback/parity tests remain necessary.
- A finite ordered visual timeline determines export duration. Without dissolves it uses one sequence; adjacent cross-dissolves use two alternating visual inputs (see v0.7 below). `MusicTimeline` places the ordered audio clips. The renderer reuses two audio-only sequences for overlapping inputs; serial cuts need only one. Silent gaps keep each lane seekable. There is a 1,000-segment budget for the entire playlist. The mix has no limiter; high input gains can clip.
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

## v0.4 review, motion and subtitle files

- `ReviewRuler` maps a bounded, zoomable project-time scale through each clip's trim and speed to a source thumbnail; a tap selects that clip and seeks the main player using the original film tick, without applying an edit. Thumbnails are undecorated, decoded off the main thread, with one active thumbnail reader and a 4 MiB memory cache. The waveform shows 160 measured mono PCM peaks in the selected trim, not a stereo or mixed-film waveform. Up to 15 seconds loads automatically; longer ranges require a tap and are limited to 10 minutes.
- Frame trim builds a transient PTS index sorted by presentation time (including B-frames/VFR). Disabled choices cannot be distinguished on the domain's millisecond grid or would violate minimum trim length. The exact-frame image requires a matching decoder PTS, not a guessed FPS. Limits: one H.264/HEVC track, 512 MiB, 30 minutes and 100,000 samples; thumbnails additionally require supported SDR decoder output. A failed thumbnail does not prevent indexed trimming.
- Schema **4** adds optional `VideoClip.motion`; previous schemas open with motion off. Two source-time keyframes specify zoom and crop focus. Presets span the current trim. The motion matrix operates after fitting and before titles, subtitles and the transition. Film preview/export evaluate on project time; the clip player evaluates on its clipped source clock. This is not a general layered animation model.
- Subtitle file I/O is an explicit SAF action. A numbered UTF-8 SRT is validated in full before replacement (256 KiB, 500 cues, no overlaps, source timing). Its pending target is checked against the selected clip/project snapshot. Export refuses nonempty destinations. Burn-in and SRT export are separate actions.

## v0.4.2 main player and immersive review

- One `CompositionPlayer` and `PlayerView` live above the scrolling editor. Expanding changes layout and system-bar visibility, not playback ownership, playing/paused state or position. The render graph is rebuilt for clip/music/output changes, not clip selection, project naming, or viewport changes. Export, transcription and solo audition release the film player; backgrounding pauses it.
- The surface buffer is sized to the project's output canvas. Resizing its view fits or crops already-rendered pixels without clearing a paused frame. Full-screen crop is display-only, not an export effect. Back exits immersive mode before any unsaved-edits prompt; system-bar behavior is restored on exit.

## Portrait import and full-screen orientation

- Fresh edit sessions match the first valid imported video’s coded dimensions adjusted for its rotation tag. This chooses a supported canvas; Media3 handles the source rotation itself. The session flag participates in undo/redo but is not serialized. Selecting a canvas, even the current value, disables auto-selection. Loading a project never reinterprets its saved framing.
- Full screen requests an activity orientation scoped to the expanded viewport. Match video uses the shot at entry and stays stable through joins; square shots use the device policy. An override can follow Android auto-rotate or select a specific axis. The activity handles orientation/size configuration changes in place so Compose remeasures the existing player. On exit, the previous activity orientation request and system bars are restored. Non-square videos default to crop-to-fill, including after a rotation. Square videos default to fit. An explicit framing choice lasts for the full-screen session. Neither mode stretches or alters the export. If an orientation request results in an OS compatibility letterbox rather than full display coverage, the player restores device orientation policy. It does not attempt to escape deliberate split-screen or picture-in-picture bounds.
- Preview observes the post-rotation raster size at the existing `Presentation.configure` step. A GL callback reports aspect per clip, not just the most recently prepared item. Film time selects the active picture; its fitted rectangle determines the extra uniform scale on the video content frame alone. Motion-authored clips retain their pan/zoom instead of guessing a centered rectangle. The optional 1–4× preview zoom handles borders in the source pixels without trying to detect black scenes. Fit, inline editing, and MP4 export do not apply either crop.

## v0.5 direct timeline editing

- `EditWindow` maps horizontal fractions to project milliseconds. The time ruler and thumbnail strip have separate bounded viewports at the same zoom. While following, each tracks the player clock. Browsing captures the two centers as project-scoped, saveable UI state; horizontal swipes change only the touched center and never seek or select. Taps resolve through the touched row's window; the ruler's playhead handle still scrubs. Each row projects the single film playhead independently, omitting it if offscreen. Follow playhead clears both centers. Joins, reorder hit testing, and the music band all use the footage viewport. It never measures a view as wide as the film, including for a 24-hour source. Samples are anchored to a film-time grid and read from the trimmed, speed-adjusted source point. The main player's clock drives the line during playback; scrubbing pauses and seeks that same player. Drag updates are throttled, with a final seek on release. A newer seek supersedes an older one while waiting for the decoder; a short non-looping music lane gets a silent tail to allow seeks across the rest of the film. Seeking does not enter history.
- `SegmentEditor` maps the cut line through `FilmClock`, checks minimum retained lengths, and delegates to existing `Timeline` operations. One split, trim, removal, or completed reorder is one undo snapshot. A split selects the right piece; moving selects the moved piece; deleting selects a surviving neighbor. Hitting Undo remains possible after deleting the last clip. The UI offers direct destinations as an alternative to drag-and-drop. Join diamonds act on an adjacent pair without changing clip selection.
- The music lane uses `MusicPlan` to show the audible interval, including offset, trimming, looping and the end-of-film cap. Its picker, start-at-line, replace and remove actions edit the existing music bed; there is no separate preview-only track model. This change keeps schema 4 and the existing composition/export graph. A second overlapping video track still requires real compositing.

## v0.5.2 bundled music

`SampleMusic` defines stable slugs, titles and recording durations. A non-exported, read-only provider resolves only those exact URIs to uncompressed `res/raw` M4A slices in the APK. Projects persist the ordinary `MusicTrack` and a stable `content://…/tracks/<slug>` reference, never a build-specific resource ID, filesystem cache path or picker grant. Preserve existing slugs and recordings in future releases. Imported files still use the system picker and retained read grants.

The library releases the film player while open and owns at most one solo audition. Preview does not mutate history. Use/Replace commits one normal undoable music edit; thereafter trimming, looping, mixing, reopening and export use the existing paths with no special render logic. Packaged audio is generated ahead of time; no synthesis, download or extra permission is needed at runtime.

## v0.6 ordered audio clips

Schema 5 persists `musicTracks`, an ordered list of up to 200 clips. A clip ID identifies an edit, not a recording: the same URI can appear several times with independent trims and mix settings. Schemas 1–4 migrate their optional `music` to zero or one entry with a deterministic ID, preserving the original trim, gain, start, loop and fades. Opening never rewrites the file. The editor checks all sources on open and export. Add appends; Replace changes only the target clip’s source and trim, preserving its identity, order, gain and joins.

The first `startAtMs` is a lead-in from film start; later values are gaps from the preceding trim’s end. A positive gap disables that join’s overlap. A zero-gap join uses the outgoing clip’s `crossfadeToNextMs`, capped at half each trimmed span to prevent triple overlaps. Only the last clip can loop to film end. Source trims, gaps and crossfades determine clip positions, independently of film duration; rendering crops the playlist rather than shifting its joins when footage is shortened.

`MusicGain` multiplies each clip’s own volume and fade envelope by its linear transition ramp. A manual fade ends at the audible source or film cut, spans all repeats, and is capped at half the audible clip, as in older projects. Crossfade ramps span the trim-defined overlap, even when the film ends halfway through it. The same planner drives timeline intervals, preview and export. No project-time automation is simulated by solo audition.

## v0.7 photos and media-first editing

- Schema **6** adds `VideoClip.mediaKind` (`VIDEO` or `IMAGE`). Schemas 1–5 migrate in memory; existing clips remain videos. The historical class name is retained for compatibility, but the ordered visual lane accepts both kinds.
- Local JPEG/PNG/static WebP import uses bounded, orientation-aware image decoding and retained document read grants. Unsupported/animated images are rejected. `ImageSource` supplies metadata and thumbnails without `MediaMetadataRetriever` or video-frame decoding. No original is rewritten or converted in storage.
- A photo starts with a 5,000 ms virtual source duration. `Timeline.setPhotoDuration` accepts an output duration, resets trim/speed and retimes motion/caption anchors into the new interval. This is one undoable edit. Ordinary trim/split operations continue to use source coordinates, with photos using virtual time.
- Media3 image items have an explicit image duration and frame rate and no source audio. Existing pan/zoom, look, titles, music and transitions apply to both input types. Photo tools omit video-only source frames, waveform and voice transcription; platform jobs also guard against accidental photo input.
- The dark workspace exposes Media, Music, Animate and Transitions shortcuts. Media opens a mixed/photo/video picker sheet. Photo duration offers 3/5/10-second presets and exact seconds; motion presets are available there as well as in the detailed Motion inspector. The transition shortcut edits the outgoing selected join, or the final incoming join if the last clip is selected.
- Cross-dissolves overlap adjacent inputs, shorten film duration, and are capped at half each neighboring output span to prevent triple overlaps. Later visuals move earlier; music retains project-time placement and is clipped to the new film end. Colour-dip semantics remain non-overlapping. Preview and export use the same graph; device codec/GL support still requires validation.
- A pinned Media3 1.10.1 limitation prevents reliable live preview when a secondary visual sequence switches from a gap to video: compositor lookahead waits for a new frame while the image renderer waits for its final gap frame to be consumed. This was reproduced in both ImageReader tests and the actual PlayerView; gap-free two-input playback and multi-input export work. The user explicitly chose local render-before-preview for films containing dissolves. The UI shows preparation progress, an error/retry state, then an ExoPlayer backed by the rendered private MP4 rather than advancing a fake live clock. Snapshot identity includes rendering inputs, not clip selection, project title or viewport size; these UI changes keep the current player and cache. Media edits invalidate the result. Cancellation/disposal removes only that operation's partial/completed cache file; export uses its own output. Reopening the preview rerenders at the selected output resolution and needs corresponding local time/storage. Ordinary cuts and colour fades keep their existing immediate preview path.

## Bigger feature additions

Not every future feature fits an effect:

- **Arbitrary multiple video layers:** extend the bounded adjacent-dissolve layout into explicit track start times and layering rules; extend whole-project playback tests. Adjacent cross-dissolves are not a general multi-layer editor.
- **General keyframes:** extend the two-keyframe camera model with arbitrary key counts and other animated properties. Validate and evaluate curves in `:core`, translate to Media3 transformations in `:app`.
- **Advanced subtitles:** add VTT import/export, word highlighting, subtitle translation or multiple language models through the dedicated cue model. Keep each model's license/provenance and do not introduce a cloud fallback.
- **Microphone voice-over:** add a recorded-media repository with explicit microphone permission requested only for recording.
- **ML:** define cancellable local jobs, version/model provenance, licenses, memory/thermal budgets, and a user-visible fallback. Do not silently introduce a cloud dependency.
- **Reliable background export:** move export ownership into a foreground service with a notification, journal active outputs, and add process-death cleanup/resume tests.

## Failure and lifecycle boundaries

- Original files are never modified. Missing/revoked URIs fail visibly on import, project open or export.
- `AtomicFile` protects project saves. Invalid JSON, newer versions, unknown effects and excessive file size are rejected. Listing leaves unreadable files untouched and reports their count.
- Transformer is used on the main looper; metadata, project I/O and output copying use IO dispatchers. Cancellation stops transformation and cleans this operation's temporary output/pending gallery entry.
- Preview pauses when the activity stops and releases when removed from composition. Video preview is removed during song audition and both are removed during export or transcription to avoid competing decoder resources. Audition ownership is outside the lazy music panel so scrolling does not restart playback.
- Export survives rotation through the ViewModel, not process termination. Abrupt process death may leave private cache files or an unpublished MediaStore entry; recovery/journaling is a production-hardening task.
- In-memory history is bounded to 50 snapshots and is not persisted. Save before leaving. Draft caption text is committed only by Apply caption or its size control.
