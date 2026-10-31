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
| AndroidX Media3 | 1.8.0 | Apache-2.0 |
| JUnit 4 (tests only) | 4.13.2 | EPL-1.0 |
| AndroidX Test (tests only) | Runner 1.6.2 / JUnit extension 1.2.1 | Apache-2.0 |

This inventory is not a complete transitive-license audit. Before redistribution, generate the resolved dependency/license inventory, retain required upstream notices, and review licensing of any new fonts, media, models or codecs. A license for the user's newly created application source has not been selected here.

The icon is an original vector drawing in `app/src/main/res/drawable/ic_pocketcut.xml`. Text uses the Android system font. The app ships no music or sample footage.
