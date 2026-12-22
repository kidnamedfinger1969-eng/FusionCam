# FusionCam

FusionCam is a native Android camera app built with Kotlin, CameraX, and an isolated Camera2 still-RAW path.

## Current implementation
- Native Android camera preview (not a web page or PWA)
- Photo capture saved to the device gallery
- Video recording with audio, saved to the device gallery
- User-selectable internal storage or a user-authorized SD card/USB folder through Android's Storage Access Framework
- External-destination photos and videos are staged in persistent private app storage until the removable-storage copy is verified; failed copies can be retried from the Storage Capacity screen without deleting the internal recovery copy
- Front/back camera switching
- Flash/torch controls
- Pinch-to-zoom and zoom presets
- Tap-to-focus and exposure compensation
- Runtime capability-aware controls
- **Capability-aware Pro Camera controls (not yet verified on a physical device):** manual ISO/shutter pickers require Camera2 manual-sensor capability, valid sensor ranges, and all required request keys; manual focus and selectable white balance are checked independently against the active lens' focus characteristics, available modes, and request keys. The main EV slider remains automatic exposure compensation. Selected settings are applied through CameraX Camera2 interop, and the camera HAL may still reject unsupported combinations. The Galaxy A54 reports shared during development advertise selectable white balance but do not advertise manual ISO/shutter or manual focus on the reported logical rear cameras.
- **Genuine RAW/DNG still-capture implementation:** the app selects the rear Camera2 sensor with the largest advertised RAW output, offers up to five advertised DNG sizes, supports the sensor's advertised automatic-exposure compensation range, temporarily releases CameraX, opens a dedicated RAW_SENSOR session, matches the received RAW image to its CaptureResult timestamp, writes a DNG with Android's DngCreator, then restores the normal CameraX preview.

## Video recording
- MP4 recording through CameraX Recorder with microphone audio when permission is granted.
- Runtime-supported quality selection (UHD/FHD/HD/SD when reported by the active lens).
- Five-second (and other supported) start countdown.
- Pause and resume during an active recording.
- Live recording status showing bytes written and recorded duration; duration is based on CameraX recording statistics so paused time is not counted as captured footage.
- Selectable automatic, high, and maximum *target* video bitrate presets. These are encoder targets, not guaranteed fixed bitrates; CameraX/platform capability checks may adjust them.
- Video output is saved to Movies/FusionCam through MediaStore.

### Video format limits
- The current CameraX 1.4.1 Recorder path uses the codec/container selected by CameraX; this app version does not expose a selectable HEVC/ProRes codec setting.
- ProRes, ProRes RAW, and uncompressed RAW video are not implemented. They must not be inferred from a high-bitrate MP4 setting.
- The experimental RAW_SENSOR acquisition path now records a bounded subset of Camera2 capture metadata (sensor timestamp, exposure time, ISO, frame duration, rolling-shutter skew, lens aperture/focal length, and AE/AF/AWB states) and joins results to RAW images using exact sensor timestamps. If an image arrives first, its exact-timestamp metadata can be attached later while the frame remains queued; callback order is never used to guess a match. Frames already consumed or evicted cannot receive late metadata.
- Each staged RAW frame also carries a camera-static sensor descriptor: pixel-array and active-array bounds, CFA/color-filter arrangement, per-site black-level offsets, white level, and selected RAW output dimensions. Plane row/pixel strides are validated against frame geometry before large allocations.
- A stride-aware RAW mosaic reader now exposes unsigned 16-bit sensor samples, identifies the four Bayer CFA arrangements, and normalizes samples using per-frame dynamic black/white levels when available, falling back to camera-static calibration. A deterministic nearest-sample Bayer demosaicer reconstructs linear RGB, followed by independently tested Camera2 white-balance gain and 3×3 colour-correction stages using metadata joined to the exact sensor timestamp. An experimental still-frame processing utility now chains mosaic calibration, demosaicing, per-frame white balance, per-frame colour correction, exposure compensation, ACES-style highlight roll-off, and sRGB encoding into display ARGB pixels, with small-frame end-to-end unit coverage. This processing utility is not yet connected to the live still-capture/save workflow or RAW-video encoder.
- This metadata-aware staging layer is still not a recorder: there is no ProRes RAW encoder, ProRes RAW bitstream writer, audio muxer, finalized media container, or completed long-duration capture path.
- Actual supported resolution, frame rate, bitrate, audio behavior, thermal stability, and output quality still require physical Samsung Galaxy A54 testing.

## RAW/DNG limitations and validation
- RAW capture is offered only when Android advertises a rear camera with RAW_SENSOR output sizes.
- The RAW capture dialog lets the user select from up to five advertised RAW_SENSOR output sizes and choose supported AE exposure compensation. Focus and shutter/ISO remain automatic; full manual RAW exposure is not implemented.
- Pro Camera manual ISO/shutter controls are a separate processed-camera workflow, not a RAW/DNG control panel. Their compilation, runtime behavior, and Samsung camera-HAL compatibility have not yet been verified by a CI result or physical Galaxy A54 test.
- A device advertising RAW support does not guarantee that its vendor camera HAL will accept the RAW-only session. The app handles session/capture errors and attempts to restore the normal preview.
- **The RAW capture path has not yet been verified on a physical Samsung Galaxy A54.** A successful CI build proves compilation only, not that the camera HAL accepts the RAW session, the DNG opens in editing software, or image quality is correct.
- Pro Camera manual controls and RAW/DNG are separate features. The new metadata join is groundwork only; ProRes/ProRes RAW video is not implemented or claimed.

## Build
Pushes to `main` trigger the GitHub Actions Android build workflow. The workflow runs the JVM unit tests first, then builds the debug APK. It uploads the test reports and APK as separate workflow artifacts and publishes the APK as the `app-debug.apk` asset on the `dev-build` prerelease. This is a development/debug build, not a signed production release. A successful CI build verifies compilation and unit tests only; it does not verify camera HAL behavior, sustained performance, or image quality on a physical phone.

## Device
Target testing device: Samsung Galaxy A54. Camera capabilities are queried at runtime; actual resolutions, frame rates, RAW formats, and vendor extensions depend on the device firmware and active camera.
