# AI DJ Remix Studio

Native Android project built from scratch with Kotlin and Jetpack Compose.

## Current implemented features
- Dark premium dashboard with gold accents.
- Import and preview local audio.
- Live preview effects through Android audio effects where supported by the device.
- Basic manual tonal/bass processing export to WAV (not full genre conversion).
- Local SCNet ONNX model download with file-size and SHA-256 verification.
- Full-track SCNet separation into drums, bass, other instruments, and vocals (official model output order), chunked with overlap and crossfade.
- Automatic conversion of mono/stereo audio from supported sample rates (8–192 kHz) to the model's 44.1 kHz stereo input using windowed-sinc resampling.
- Export of four stereo PCM16 WAV stems inside a ZIP file.
- Persistent local copies of separated stems for the interactive mixer.
- Four-stem live preview mixer with independent volume, mute, solo, play/stop, and reset controls; changes are applied during playback.
- Offline WAV export of the current four-stem mix, respecting per-stem volume, mute, solo, master volume, and optional peak limiter.
- Live master output volume and optional digital peak limiter applied to mixer playback and WAV export.
- BPM ratio control for the four-stem mixer: user enters the original song BPM and selects target BPM; speed-resampling is applied to all stems during preview and WAV export.
- Procedural DJ Beat Engine with Basic, Funkot, Breakbeat, and House patterns; synthesized kick, snare, and hi-hat follow target BPM in live preview and WAV export.
- DJ Performance Effects: Beat Repeat, Stutter, and Beat Roll with adjustable depth; applied to the live four-stem mix and offline WAV export.
- DJ Filter & Transition Effects: Low-pass, high-pass, rhythmic filter sweep, fade-in, and fade-out with adjustable depth; applied to live playback and WAV export.
- DJ Echo, Delay & Reverb: BPM-synchronised quarter/half/whole-note echo plus room/hall algorithmic reverb; adjustable depth and included in live playback and WAV export.
- Cancellation checks during decoding and between model segments.

## Important limitations
- Auto Remix genre arrangement is not implemented yet. The DJ Beat Engine adds a basic synthesized drum layer; it does not rearrange the original song or provide full professional genre conversion.
- BPM is applied to the four-stem mix by linear speed-resampling. The generated drum layer is procedural and intentionally simple; these starter patterns are not a full drum sequencer or sampled drum library. Performance effects are rhythmic amplitude-gating effects; they do not capture and replay arbitrary audio loop buffers. Filter and transition effects use a lightweight first-order filter and BPM-based fades; they are starter DJ effects, not a full multi-band analog filter or beat-synced transition automation system. Echo uses a tempo-based feedback delay and Reverb Room/Hall use short feedback-comb networks; these are lightweight starter effects, not studio convolution reverb. This changes duration and pitch together; pitch-preserving time-stretch and automatic BPM detection are not yet implemented. The master limiter is a simple digital peak ceiling, not a full loudness-normalized mastering chain.
- The four-stem mixer becomes available after a successful full-track separation and ZIP export. Master volume, peak limiter, and selected source-to-target BPM ratio are applied to live playback and the exported mix. Its preview uses the locally cached PCM stems.
- Stem separation has an end-to-end synthetic-audio runtime check. Output ordering is aligned with the official SCNet source list (drums, bass, other, vocals); separation quality, long-track behavior, device speed, and memory use still require testing with real songs on Android hardware.
- The current Manual Remix export is a basic tonal/bass treatment, not a new arrangement with generated instruments.
- Audio processing runs locally; no paid API or subscription is required. Downloading the model requires an internet connection once.

## Build
Open this repository in Android Studio, or run the GitHub Actions workflow to build a debug APK.
