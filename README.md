# FusionCam

FusionCam is a native Android camera app built with Kotlin and CameraX.

## Current implementation
- Native Android camera preview (not a web page or PWA)
- Photo capture saved to the device gallery
- Video recording with audio, saved to the device gallery
- Front/back camera switching
- Flash/torch controls
- Pinch-to-zoom and zoom presets
- Tap-to-focus and exposure compensation
- Runtime capability-aware controls

Features such as RAW/DNG, vendor HDR/night extensions, and multi-frame computational fusion will only be exposed when implemented and verified on the target device. No ProRAW/ProRes claims are made.

## Build
Pushes to `main` trigger the GitHub Actions Android build workflow. The debug APK is uploaded as a workflow artifact.

## Device
Target testing device: Samsung Galaxy A54. Camera capabilities are queried at runtime; actual resolutions, frame rates, RAW formats, and vendor extensions depend on the device firmware and active camera.
