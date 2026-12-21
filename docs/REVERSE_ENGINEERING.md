# Clean-room analysis: PocketCut

## Contract and provenance

- Request: an extensible Android editor inspired by CapCut for on-device video work.
- User selected clean-room implementation rather than supplying an APK or source.
- Evidence mode: public documentation plus independent product design, 2026-10-31.
- No CapCut binary, source, account, private API, proprietary asset, or live UI was inspected. No claim is made about its internals or exact version behavior. This is not a decompilation or a feature-complete clone.
- Platform: Android 10+ (API 29), Kotlin/Compose, Media3 1.10.1. Offline media processing; no account, analytics, backend, or INTERNET permission.
- Success: import local videos, edit a sequential timeline, save/reopen a project, export a real MP4, and add a new effect without rewriting timeline/persistence code.

## Evidence ledger

| Claim | Evidence | Class / confidence | Validation |
| --- | --- | --- | --- |
| CapCut advertises trim, split/merge, speed, keyframes, effects, captions, tracking and background removal | [Google Play listing](https://play.google.com/store/apps/details?id=com.lemon.lvoverseas&hl=en), search excerpt retrieved 2026-10-31 | Documented / medium; marketing, not tested behavior | Actual app/version inspection remains unperformed |
| Transformer edits media using clipping and effects and exports compositions | [Android editing guide](https://developer.android.google.cn/media/implement/editing-app?hl=en), indexed text retrieved 2026-10-31 | Documented / high | Compile against pinned dependency; device export still required |
| Multiple assets can form a Composition | [Multi-asset guide](https://developer.android.com/media/media3/transformer/multi-asset), search excerpt; direct retrieval unavailable | Documented / medium | Compile composition builder and exercise on device |
| Media3 offers overlays, scale/rotate, filters and ExoPlayer effect preview | Android editing guide above | Documented / high | Shared effect compiler, device visual comparison |
| Android SDK and Java 17 are available on the development machine | Local tooling inspection | Observed / high | Gradle build |
| A single video lane plus one music bed is a useful first slice | Independent design decision | Proposed | Acceptance checklist and user feedback |
| Media3 1.8.0 exposes composition effects, RGB matrices and audio-sequence gaps | Pinned source inspection: `VideoSampleExporter`, `RgbMatrix`, `EditedMediaItemSequence`, `ExoAssetLoaderVideoRenderer`, `PlaybackVideoGraphWrapper` | Observed API contract / high; not device verification | Build, matrix/PCM tests, pending device graph/export tests |
| Colour-dip boundaries and finite music segments provide a bounded next slice | Independent design in response to transition/music/cutting request | Proposed behavior, implemented | Core timing/migration tests and device checklist |
| A small English Vosk model is available for Android/RPi under Apache-2.0 | [Official model catalog](https://alphacephei.com/vosk/models), read 2026-10-31 | Documented / high | Official ZIP hashed; 14 weight/config/readme files packaged |
| Vosk 0.3.75 exposes local PCM recognition and word timestamps | Pinned Maven source inspection: `Model`, `Recognizer`, `LibVosk` | Observed API / high; not recognition validation | PCM/parser tests; native device smoke test compiled, not run |

Documentation can describe newer APIs. The implementation pins library versions and must compile against those versions rather than assuming snippets are compatible.

## Behavior specification

- Import through Android's document picker. Persist read grants; store content URIs, not copies of originals. Fail visibly on inaccessible or unsupported media. Originals are never modified.
- Timeline is an ordered list of videos and still photos. JPEG, PNG and static WebP photos use a 5-second default virtual source duration, editable without changing the file; unsupported/animated images fail visibly. Trim boundaries use source milliseconds (virtual time for photos); the film preview uses project time. Speed changes output duration, not trim boundaries. Adjacent cross-dissolves overlap clips and shorten the film.
- Split at an interior source position; preserve effects and speed on both halves, assign a new ID to the second half and retain the outgoing transition only on the second half. Moving clips changes concatenation order and moves their outgoing settings with them. Duplication assigns a new ID.
- Keep/delete exact source ranges, with a minimum 0.1-second retained piece. Interior deletion joins two retained pieces with a plain cut; deleting a whole clip leaves Undo available even if the timeline is empty.
- Boundary transitions are cuts, fade-through-black/white, or cross-dissolves, with a requested duration of 0.1–3 seconds, shortened for small neighbors. Colour dips do not overlap footage or alter duration. Cross-dissolves overlap both inputs for at most half each neighbor and shorten the film by that overlap. The main preview and export share the same timing and rendering graph. Dissolve films render a temporary local preview MP4 before playback because pinned Media3 live multi-input playback stalls at gap boundaries; ordinary cuts/colour fades remain live.
- Preview the entire film using the same composition as export, including edits, speed, captions, transitions and the music mix. The editor defaults to one whole-film player. Full screen resizes the same viewport and hides editor/system chrome; fit and fill do not affect export. Solo song audition is separate and suspends the film preview.
- Arrange up to 200 audio clips in order. Each has a source trim, volume/mute, lead-in or gap and independent 0–10-second fades. Adjacent clips can cut or crossfade for up to 10 seconds, capped at half each trim. Only the last clip can loop to film end. All music together is capped at 1,000 rendered segments.
- Generate English subtitles from the selected clip's original first audio track, inside the trim, with no cloud service. Bundle the model, show progress/cancel, and apply only a successful nonempty result. Existing subtitles survive cancellation/errors/silence; regeneration prompts before replacement.
- Store editable subtitle intervals in source milliseconds. Render their trim/speed-adjusted intervals in preview and MP4 export with configurable size/position. Reject overlapping or invalid cue times. Limit generation to 10 minutes and 500 cues per clip.
- Save versioned project JSON atomically in app-private storage. Schema 6 migrates schemas 1–5 in memory; old clips default to video media. An older song becomes the first audio clip with the same settings; missing legacy duration is read from its local source. Merely opening a project does not rewrite its file. Unknown versions/effects/transitions fail closed. Invalid projects must not replace the current edit session.
- Export a snapshot through Media3 to private temporary storage, then publish to Movies/PocketCut using a pending MediaStore entry. On error, remove only this operation's partial artifacts. No success message until publishing finishes.
- Encode H.264/AAC in MP4, use explicit 720p/1080p canvas dimensions, tone-map HDR to SDR, and fit content with letterboxing. Device codec limitations can cause failure; do not claim arbitrary input support.
- Export stays attached to the editor ViewModel (survives rotation, not process death). Keep the app visible. A foreground export service/resumable queue is future work.

## Feature matrix

The first-slice rows below are implemented in source and build-checked, not device-certified. See [VALIDATION.md](VALIDATION.md) for actual checks.

| Feature | Evidence | Current scope | Acceptance test |
| --- | --- | --- | --- |
| Local photo/video import and metadata | Requested | Mixed document picker; JPEG/PNG/static WebP photos with 5 s default, editable duration and existing pan/zoom presets; retained URI access, no source mutation | Pick photos and videos together; save/reopen; reject unreadable/animated images without losing edits |
| Media-first editor | Requested | Dark workspace with Media/Music/Animate/Transitions shortcuts; photo duration presets and exact time; context-aware tools | At phone width, add media, edit duration, animate, open a join and add music; undo each edit |
| Trim / split / reorder / duplicate / remove | Listing + proposed semantics | On-strip split, select, remove, trim to line, drag reorder or move to position; exact source-time range inspector retained | Confirm order/duration; delete final clip then Undo |
| Undo / redo | Proposed | Implemented; core tested, bounded in-memory history | Undo a split; redo it; a new edit clears redo |
| Speed | Listing | Implemented fixed 0.5x–2x | Check exported duration and A/V sync |
| Rotate / mirror | Documented Media3 capability | Implemented | Preview/export the same orientation |
| Canvas | Proposed | First imported clip selects 16:9, 9:16 or 1:1 using display orientation; explicit and saved canvases win. 720p/1080p | Inspect output dimensions; verify letterboxing |
| Text | Listing | Implemented static per-clip text | Text persists on reopen and appears in export |
| Offline voice subtitles | User request + Vosk/API evidence | Implemented English generation, editable timed cues, preview/export; core/PCM tests pass | Generate in airplane mode; review timing/text after trims, splits, speed changes and export |
| Filters | Listing + Media3 | Implemented brightness, contrast, saturation, monochrome | Compare the clip's appearance in film preview with export |
| Original audio | Proposed | Implemented; PCM gain tested | Export volume 0 and 1 variants |
| Whole-film preview | Requested; Media3 experimental `CompositionPlayer` | Inline player; full-screen match-video, portrait, landscape or follow-device orientation. Fill scales the active picture instead of its padded canvas; optional 1–4× zoom crops borders in the source. Fit retains export framing. API 35 verifies two-clip playback, same player and position through expand/collapse, paused pixels and Back. Physical-device parity unverified | Play two distinct clips across the join; seek, hear the mix and return to editing without export |
| Music library and audio clips | Requested; independent design | Six offline originals in a compact dropdown, solo preview or local import. Append, replace, trim, reorder and remove audio clips. Tap a 2.5, 5 or 7.5 s preset for either fade, or drag its 0–10 s slider for a custom duration. Each preset change or completed drag is one undoable edit to that clip. Set gaps, volume and cut/crossfade at each join. Only the last clip loops. | Verify migration and duplicate-source identity; compare independently identifiable tones during an overlap in final preview PCM and decoded MP4 audio |
| Projects | Requested | First save checks name collisions. Save on an existing ID offers Rename (save latest content under a new title), Save As (save latest content as a fresh copy), or Save changes (update original). Open-list Rename saves latest content only when the target is active; another target's title-only rename and delete leave the editor unchanged. Deleting the active save leaves an editable unsaved draft | Cancel without writing, refuse stale confirmations, preserve source media/exports and other saves even for duplicate titles; explicitly resave a deleted project under a fresh ID |
| MP4 export | Media3 docs | Implemented progress, cancellation and gallery publishing | Decode output on real Android hardware |
| Boundary transitions | Requested + Media3 API inspection | Join diamond or Transitions shortcut opens cut/black/white/cross-dissolve chooser; Apply edits that join, Cancel discards draft; inspector supports apply-all. Dissolves shorten the timeline and blend moving inputs; their preview is locally rendered after edits, with a preparation state rather than instant playback. | Compare rendered-preview/export pixels, duration, source trims/speeds, audio and cancellation across photo/video dissolves; see validation record |
| Timeline review | Requested | Independently pannable thumbnails and time ruler, tap-to-seek in either row, draggable ruler playhead, Follow playhead, Fit and 1×–8× zoom; music aligned with footage and source waveform in Audio | API 35: cross-clip seek and waveform; test audible AAC and no-track clips |
| Frame trim | Requested | Actual source presentation timestamps with accessible previous/next and apply-start/end controls | API 35 VFR/B-frame fixtures, exact thumbnail pixels, non-keyframe lookup, cancellation and nonseekable source |
| Clip motion | Requested | Two editable source-time keyframes; pan, zoom and easing; schema 4 | API 35 selected/film playback and decoded MP4 pixels across a trim, a preceding clip and a speed change |
| Manual subtitles / SRT | Requested | Add timed cues and import/export selected-clip SRT locally | API 35 picker round trip; caption visible in preview and MP4 with music and white dip |
| Arbitrary keyframe tracks / user-arranged multi-video layers | Product ambition | Planned; adjacent cross-dissolves are a bounded two-input implementation, not arbitrary layering | Separate timeline/rendering work |
| VTT / stickers / microphone voice-over | Product ambition | Planned | Dedicated adapters, permissions where required, and tests |
| Reverse / freeze / curves / LUT / chroma key / stabilization | Listing + product ambition | Planned | Dedicated decode/effect pipeline and performance work |
| Multilingual captions / tracking / segmentation / generative AI | Listing | Planned, optional on-device models | Model licensing, quality and thermal budgets required |
| Templates / third-party stock catalogs / cloud / accounts | Product ambition | Out of first scope | No proprietary catalogs or network integrations copied |

## Next milestones

1. Validate real-device export across H.264, HEVC, variable-frame-rate, silent, portrait and HDR sources; fix codec/lifecycle issues before calling this production-ready.
2. **Timeline review implemented in v0.4:** film preview, thumbnails, waveform, zoom and frame-based trim. Follow up on physical devices for TalkBack, decoder limits and parity across real camera files.
3. Extend adjacent cross-dissolves to arbitrary overlapping tracks and timed overlays; add contract tests before UI.
4. Extend the implemented two-keyframe pan/zoom model to arbitrary keyframe tracks and more animated properties, then consider optional licensed on-device ML features.
5. Validate offline speech accuracy, memory, codec timestamps and subtitle rendering on real devices; add additional models only with explicit language/resource support.
6. Add foreground export jobs, crash recovery, portable project/media bundles and performance benchmarks.
