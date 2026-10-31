# Clean-room analysis: PocketCut

## Contract and provenance

- Request: an extensible Android editor inspired by CapCut for on-device video work.
- User selected clean-room implementation rather than supplying an APK or source.
- Evidence mode: public documentation plus independent product design, 2026-10-31.
- No CapCut binary, source, account, private API, proprietary asset, or live UI was inspected. No claim is made about its internals or exact version behavior. This is not a decompilation or a feature-complete clone.
- Platform: Android 10+ (API 29), Kotlin/Compose, Media3 1.8.0. Offline media processing; no account, analytics, backend, or INTERNET permission.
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

Documentation can describe newer APIs. The implementation pins library versions and must compile against those versions rather than assuming snippets are compatible.

## Behavior specification

- Import through Android's document picker. Persist read grants; store content URIs, not copies of originals. Fail visibly on inaccessible or unsupported media. Originals are never modified.
- Timeline is a sequential list of video clips. Trim boundaries use source milliseconds; preview positions are relative to the trimmed clip. Speed changes output duration, not trim boundaries.
- Split at an interior source position; preserve effects and speed on both halves, and assign a new ID to the second half. Moving clips changes concatenation order. Duplication assigns a new ID.
- Preview only the selected clip, including its visual edits, speed and original-audio volume. The project music bed is export-only in v0.1 and must be labelled as such.
- Save versioned project JSON atomically in app-private storage. Unknown schema versions/effects fail closed with a useful error. Invalid projects must not replace the current edit session.
- Export a snapshot through Media3 to private temporary storage, then publish to Movies/PocketCut using a pending MediaStore entry. On error, remove only this operation's partial artifacts. No success message until publishing finishes.
- Encode H.264/AAC in MP4, use explicit 720p/1080p canvas dimensions, tone-map HDR to SDR, and fit content with letterboxing. Device codec limitations can cause failure; do not claim arbitrary input support.
- Export stays attached to the editor ViewModel (survives rotation, not process death). Keep the app visible. A foreground export service/resumable queue is future work.

## Feature matrix

The first-slice rows below are implemented in source and build-checked, not device-certified. See [VALIDATION.md](VALIDATION.md) for actual checks.

| Feature | Evidence | v0.1 scope | Acceptance test |
| --- | --- | --- | --- |
| Local video import and metadata | Proposed | Implemented | Pick two videos; reject an unreadable URI without losing edits |
| Trim / split / reorder / duplicate / remove | Listing + proposed semantics | Implemented; core tested | Confirm order and durations in exported file |
| Undo / redo | Proposed | Implemented; core tested, bounded in-memory history | Undo a split; redo it; a new edit clears redo |
| Speed | Listing | Implemented fixed 0.5x–2x | Check exported duration and A/V sync |
| Rotate / mirror | Documented Media3 capability | Implemented | Preview/export the same orientation |
| Canvas | Proposed | Implemented 16:9, 9:16, 1:1; 720p/1080p | Inspect output dimensions; verify letterboxing |
| Text | Listing | Implemented static per-clip caption | Text persists on reopen and appears in export |
| Filters | Listing + Media3 | Implemented brightness, contrast, saturation, monochrome | Compare selected-clip preview with export |
| Original audio | Proposed | Implemented; PCM gain tested | Export volume 0 and 1 variants |
| Music bed | Proposed | Implemented one looped audio file, adjustable volume, export-only | Music starts at project time zero and stops at video end |
| Projects | Proposed | Implemented local named saves and reopen | Reopen after process restart; fail clearly on revoked grants |
| MP4 export | Media3 docs | Implemented progress, cancellation and gallery publishing | Decode output on real Android hardware |
| Keyframes / transitions / multi-video layers | Listing + product ambition | Planned | Separate timeline/rendering work |
| Timed subtitles / stickers / voice-over / waveform | Product ambition | Planned | Extend model and UI with tested timing semantics |
| Reverse / freeze / curves / LUT / chroma key / stabilization | Listing + product ambition | Planned | Dedicated decode/effect pipeline and performance work |
| Captions / tracking / segmentation / generative AI | Listing | Planned, optional on-device models | Model licensing, quality and thermal budgets required |
| Templates / stock media / cloud / accounts | Product ambition | Out of first scope | No proprietary catalogs or network integrations copied |

## Next milestones

1. Validate real-device export across H.264, HEVC, variable-frame-rate, silent, portrait and HDR sources; fix codec/lifecycle issues before calling this production-ready.
2. Add whole-composition preview, thumbnails, waveform, timeline zoom and accessible frame-accurate trim controls.
3. Version the model for overlapping tracks, transitions and timed overlays; add contract tests before UI.
4. Introduce keyframe curves and render adapters, then optional licensed on-device ML features.
5. Add foreground export jobs, crash recovery, portable project/media bundles and performance benchmarks.
