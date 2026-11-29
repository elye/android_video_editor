# Dependency and provenance notes

PocketCut's application and domain implementation were written independently for this workspace. No CapCut code, assets, trademarks in the UI, templates, stock media, private APIs or extracted models are bundled.

Main direct dependencies:

| Component | Pinned version | Upstream license |
| --- | --- | --- |
| Kotlin and serialization compiler plugin | 2.1.21 | Apache-2.0 |
| kotlinx.serialization JSON | 1.8.1 | Apache-2.0 |
| kotlinx.coroutines | 1.10.2 | Apache-2.0 |
| Android Gradle Plugin | 8.10.1 | Apache-2.0 |
| Gradle wrapper/distribution | 8.14.2 | Apache-2.0 |
| AndroidX Compose BOM | 2025.05.01 | Apache-2.0 for the AndroidX libraries |
| AndroidX Activity | 1.10.1 | Apache-2.0 |
| AndroidX Lifecycle | 2.9.1 | Apache-2.0 |
| AndroidX Media3 | 1.10.1 | Apache-2.0 |
| Vosk Android | 0.3.75 | Apache-2.0 |
| Vosk small US English model | vosk-model-small-en-us-0.15 | Apache-2.0 |
| JNA (Vosk dependency) | 5.18.1 | Apache-2.0 option of dual Apache-2.0 / LGPL-2.1 |
| JUnit 4 (tests only) | 4.13.2 | EPL-1.0 |
| AndroidX Test (tests only) | Runner 1.6.2 / JUnit extension 1.2.1 | Apache-2.0 |

The speech model is downloaded from the official Alpha Cephei model catalog at build time, verified against a pinned SHA-256, and bundled without modifying its weights. Its original README is retained in generated APK assets. Speech attribution and the Apache license are included in `app/src/main/assets/licenses/`. See [Local captions](docs/LOCAL_CAPTIONS.md) for model provenance and exact checksum.

This inventory is not a complete transitive-license audit, including native libraries linked into Vosk/JNA. Before redistribution, generate the resolved dependency/license inventory, retain required upstream notices, and review licensing of any new fonts, media, models or codecs. A license for the user's newly created application source has not been selected here.

The icon is an original vector drawing in `app/src/main/res/drawable/ic_pocketcut.xml`. Text uses the Android system font. The app ships no sample footage.

PocketCut Originals consists of six independently scored and synthesized instrumentals. The scores for Paper Lanterns, Sidewalk Steps and Blue Hour Drift are in `scripts/render_sample_music.mjs`. The scores and instruments for Cedar Postcards (fingerstyle guitar), Intervals of Light (solo piano) and Corner Table Hop (swing quartet) are in `scripts/render_acoustic_music.mjs`. Neither renderer uses external compositions, recordings, samples, loops or soundfonts. FFmpeg encodes the audio locally as AAC and is not shipped in the app. The [bundled music license](app/src/main/assets/licenses/pocketcut-original-music.txt) covers all six compositions and recordings for royalty-free personal and commercial videos without attribution; it does not cover imported music or app source code.
