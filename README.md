# AI DJ Remix Studio

Native Android project built from scratch with Kotlin and Jetpack Compose.

## Current implemented features
- Dark premium dashboard with gold accents.
- Import and preview local audio.
- Live preview effects through Android audio effects where supported by the device.
- Basic manual tonal/bass processing export to WAV (not full genre conversion).
- Local SCNet ONNX model download with file-size and SHA-256 verification.
- Full-track vocal/drums/bass/other separation pipeline, chunked with overlap and crossfade.
- Automatic conversion of mono/stereo audio from supported sample rates (8–192 kHz) to the model's 44.1 kHz stereo input using windowed-sinc resampling.
- Export of four stereo PCM16 WAV stems inside a ZIP file.
- Cancellation checks during decoding and between model segments.

## Important limitations
- Auto Remix genre arrangement is not implemented yet.
- BPM selection is not yet applied to rendered audio.
- Stem separation has an end-to-end synthetic-audio runtime check, but separation quality, source ordering, long-track behavior, device speed, and memory use still require testing with real songs on Android hardware.
- The current Manual Remix export is a basic tonal/bass treatment, not a new arrangement with generated instruments.
- Audio processing runs locally; no paid API or subscription is required. Downloading the model requires an internet connection once.

## Build
Open this repository in Android Studio, or run the GitHub Actions workflow to build a debug APK.
