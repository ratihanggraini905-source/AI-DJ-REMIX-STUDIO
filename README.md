# AI DJ Remix Studio

Native Android project built from scratch with Kotlin and Jetpack Compose.

## Product goals
- Dark premium dashboard with gold accents, matching the agreed visual reference.
- Import a user's own audio file and preview playback.
- Auto Remix and Manual Remix workspaces.
- Genre conversion while preserving the original vocal and lyrics.
- Offline-first processing; no paid API, subscription, or credit dependency.

## Important implementation note
The first milestone establishes the Android project, dashboard, and local audio import/preview. True genre transformation with vocal preservation requires a compatible on-device stem-separation and arrangement/DSP pipeline. It must not be represented as complete until the engine is integrated and tested on-device.

## Build
Open this repository in Android Studio, or run the GitHub Actions workflow to build a debug APK.
