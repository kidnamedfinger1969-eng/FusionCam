# FusionCam

FusionCam is a native Android camera app built with Kotlin, CameraX, and an isolated Camera2 still-RAW path.

## Current implementation
- Native Android camera preview (not a web page or PWA)
- Photo capture saved to the device gallery
- Video recording with audio, saved to the device gallery
- Front/back camera switching
- Flash/torch controls
- Pinch-to-zoom and zoom presets
- Tap-to-focus and exposure compensation
- Runtime capability-aware controls
- **Experimental genuine RAW/DNG still capture:** the app checks rear-camera RAW_SENSOR capability, temporarily releases CameraX, opens a dedicated Camera2 RAW_SENSOR session, matches the received RAW image to its CaptureResult timestamp, writes a DNG with Android's DngCreator, then returns to the normal CameraX preview.

## RAW/DNG limitations and validation
- RAW capture is offered only when Android advertises a rear camera with RAW_SENSOR output sizes.
- The current implementation uses the largest advertised RAW_SENSOR output size and automatic exposure/focus. It is not yet a manual RAW exposure workflow.
- A device advertising RAW support does not guarantee that its vendor camera HAL will accept the RAW-only session. The app handles session/capture errors and attempts to restore the normal preview.
- **The new RAW capture path has not yet been verified on a physical Samsung Galaxy A54.** A successful CI build would prove compilation only, not device compatibility or DNG image quality.
- Pro Camera manual controls and RAW/DNG are separate features. ProRes/ProRes RAW video is not implemented or claimed.

## Build
Pushes to `main` trigger the GitHub Actions Android build workflow. The debug APK is uploaded as a workflow artifact.

## Device
Target testing device: Samsung Galaxy A54. Camera capabilities are queried at runtime; actual resolutions, frame rates, RAW formats, and vendor extensions depend on the device firmware and active camera.
