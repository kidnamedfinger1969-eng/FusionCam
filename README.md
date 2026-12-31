# FusionCam

## What's new
- **Startup recovery build:** reverts the unverified rear-LED focus-assist capture refactor from the previous build and restores the previously built camera-capture flow. This is a stability rollback, not a fix to the underlying low-light flash-focus issue.
- **Validation note:** a successful CI build does not prove the app launches on the Galaxy A54. Device startup verification is still required.
- **Repeated chroma-texture preservation:** the 3×3 classifier now detects repeated colour patterns even when their luminance is nearly flat. JPEG finishing limits chroma smoothing in those patches, and HDR treats them as detail during exposure weighting. This is a deterministic local heuristic, not semantic segmentation; A54 photo-quality and performance checks remain open.

FusionCam is a native Android camera app built with Kotlin, CameraX, and an isolated Camera2 still-RAW path.

## Offline and privacy architecture
- The app intentionally omits Android's `INTERNET` permission. Photo capture, the existing custom three-frame HDR fusion, ordinary JPEG enhancement, the offline AI scene meter, and local media storage execute on-device; no cloud image-processing service is used.
- A Gradle verification task checks the merged debug manifest, not just the source manifest, and fails the normal `check` lifecycle if a dependency introduces the `INTERNET` permission. This guards the app's offline requirement against future manifest merging.
- Advanced Night Mode, portrait/depth processing, and stronger denoise/deblur/reconstruction remain development goals unless explicitly listed as implemented below; they must also be implemented locally.

## Specifically requested advanced image-processing system

This is a core product requirement, not an optional future polish item. The finished photo pipeline must analyze the captured colour image and distinguish at least:

1. **Landscapes and natural scenes:** sky, foliage, ground, water, buildings, and distant detail. Preserve natural colour gradients and fine structure; protect skies and bright clouds; avoid crunchy sharpening, halos, and oversaturated greens/blues.
2. **Human skin and faces:** identify skin regions separately from hair, eyes, lips, clothing, and background. Preserve natural skin hue and texture; avoid waxy/plastic smoothing, orange/pink shifts, fake pores, and over-bright flash faces.
3. **Fine textures and edges:** distinguish real detail (hair, fabric, foliage, text, architecture) from sensor noise and compression. Apply edge-aware denoising and restrained detail recovery without inventing texture or creating ringing/halos.

The processing system must use these scene/region classifications to adapt multi-frame alignment and fusion, denoising strength, sharpening, local tone mapping, colour rendering, and highlight/shadow recovery. It must combine global scene understanding with local region masks; a single whole-image preset is not sufficient. Masks should be confidence-aware and spatially/temporally stable so that adjacent regions do not show visible seams or frame-to-frame flicker.

**Implementation honesty:** the current live AI scene meter samples preview Y/luminance and can estimate brightness, clipping, motion, and backlighting. That luminance-only meter cannot reliably identify skin colour, foliage, sky, or material texture. The three-frame HDR engine is implemented, and initial colour-candidate, neighbourhood-confidence, luminance-texture, and chroma-texture cues now influence parts of JPEG finishing and HDR exposure weighting. These are deterministic local heuristics, not semantic segmentation: they do not yet reliably separate all landscape materials, skin from hair/eyes/lips/clothing, or real detail from every form of noise/compression. The complete region-adaptive pipeline is not implemented or device-validated. Do not describe this requirement as completed until broader classification, deterministic tests, and real Galaxy A54 photo comparisons exist.

**Required validation before calling this system complete:**
- Mixed scenes containing people, sky, foliage, buildings, and textured surfaces.
- Diverse skin tones under daylight, shade, indoor mixed lighting, and flash.
- Fine hair, fabric, foliage, brick, text, and low-light texture with noise.
- Motion and low-texture scenes where alignment confidence is poor.
- Before/after checks for colour accuracy, detail retention, noise, halos, ghosting, skin texture, and highlight clipping.
- A54 sustained-capture tests for latency, memory use, heat, and battery impact.

All classification and rendering must remain on-device and offline. No cloud inference, remote model download, or internet permission may be introduced.

## Current implementation
- Native Android camera preview (not a web page or PWA)
- **Full-neighbourhood luminance and chroma texture cues:** ordinary JPEG finishing and three-frame HDR pass a 3×3 pixel neighbourhood into texture classification. Repeated A-B-A patterns are detected across rows, columns, and diagonals in both luminance and YCbCr chroma, so repeated colour structure can be preserved even when brightness is almost constant. The JPEG renderer caps chroma smoothing in those regions; HDR treats them as detail when weighting exposures. Irregular high-frequency patterns and isolated edges are not promoted to the highest detail level. The classifier uses scalar arithmetic without per-pixel array allocation; real-image and A54 performance validation remain required.
- **Confidence-aware colour-region gating:** skin-like, vegetation-like, and sky-like rendering cues require agreement from at least half of the four neighbouring pixels, plus a local YCbCr chroma-continuity check against the centre pixel. This reduces support from unrelated warm/green/blue boundary colours while allowing nearby skin-tone variation; regional strength still fades with agreement near boundaries. It remains a local colour heuristic rather than semantic segmentation.
- **Custom three-frame Fusion HDR:** the live scene meter recommends a conservative 1.0–1.33 EV bracket based on shadow/highlight fractions, subject to the active camera's advertised exposure range. Thumbnail alignment now rejects low-confidence or ambiguous shifts (common in flat/low-texture scenes) and falls back to zero translation rather than guessing; this reduces one source of fusion ghosting but does not replace physical image-quality testing.\n- **Offline AI Camera Director — live scene and face-aware exposure stage:** CameraX feeds a low-cost Y-plane sample grid to a local scene meter. It estimates overall brightness and clipped highlights, measures local frame-to-frame motion after compensating for frame-wide luminance shifts, and identifies backlit compositions from the centre-versus-edge luminance pattern. When the active camera advertises Camera2 face-statistics support, its on-device face metadata is used to select a confident face and apply a padded, sensor-bounded AE metering region. Small face-box jitter is filtered, the AE target is cleared after face loss, and tap-to-focus temporarily takes priority. The director gradually adjusts only the active camera's advertised automatic-exposure compensation range, pauses automatic EV changes after the user moves the EV slider, can be toggled locally, and requires no internet permission, cloud model, or downloaded model. Face detection and face-aware AE are capability-gated and still require physical-device validation; they are not guaranteed on every lens or firmware. Automatic AI focus/white-balance decisions and deeper scene understanding are not implemented yet.
- Photo capture saved to the device gallery
- Video recording with audio, saved to the device gallery
- User-selectable internal storage or a user-authorized SD card/USB folder through Android's Storage Access Framework
- External-destination photos and videos are staged in persistent private app storage until the removable-storage copy is verified; failed copies can be retried from the Storage Capacity screen without deleting the internal recovery copy
- Front/back camera switching
- Flash/torch controls
- Pinch-to-zoom and zoom presets
- Tap-to-focus and exposure compensation
- Optional 3×3 composition grid over the live preview; the setting is remembered locally and does not alter captured images or video
- Runtime capability-aware controls
- **Flash exposure diagnostics:** after a rear flash photo, the sensor strip shows the actual still JPEG's EXIF shutter time, ISO, and whether the flash fired, alongside live preview metering. The two most recent flash-photo results are retained in the strip for comparison; tap the strip to copy the report. This is diagnostic telemetry, not a flash correction by itself.
- **Capability-aware Pro Camera controls (not yet verified on a physical device):** manual ISO/shutter pickers require Camera2 manual-sensor capability, valid sensor ranges, and all required request keys; manual focus and selectable white balance are checked independently against the active lens' focus characteristics, available modes, and request keys. The main EV slider remains automatic exposure compensation. Selected settings are applied through CameraX Camera2 interop, and the camera HAL may still reject unsupported combinations. The Galaxy A54 reports shared during development advertise selectable white balance but do not advertise manual ISO/shutter or manual focus on the reported logical rear cameras.
- **Genuine RAW/DNG still-capture implementation:** the app selects the rear Camera2 sensor with the largest advertised RAW output, offers up to five advertised DNG sizes, supports the sensor's advertised automatic-exposure compensation range, temporarily releases CameraX, opens a dedicated RAW_SENSOR session, matches the received RAW image to its CaptureResult timestamp, writes a DNG with Android's DngCreator, then restores the normal CameraX preview.

## Video recording
- Rear-camera 120 FPS video recording uses a dedicated Camera2 constrained-high-speed session, a matching AVC encoder, and a 720p output mode when the active rear camera advertises the size/rate combination. The normal CameraX recorder remains independent. Actual A54 capture stability, file timestamps, dropped frames and thermal behavior still require physical-device validation.

### Galaxy A54 120 FPS field observations
- Initial SM-A546E testing confirms that the 720p high-speed recording path can produce playable MP4 video. User-observed frame-rate measurements have varied by lighting: approximately 118–119 FPS outdoors and approximately 114 FPS indoors under artificial lighting.
- These measurements are evidence of near-120-FPS capture, not proof of a locked 120. The camera advertises a broad constrained-high-speed AE range (including 120 FPS), while the encoder is configured for a 120 FPS target. Auto-exposure and the camera HAL may deliver a variable cadence inside that range; artificial-light flicker/exposure behavior is a hypothesis to investigate, not a confirmed cause.
- Keep the three measurements separate during diagnosis: Camera2 `SENSOR_TIMESTAMP` cadence, MP4 encoded presentation-timestamp average, and the encoder track's nominal frame-rate metadata. Do not label the nominal metadata as the actual rate. Compare repeated indoor/outdoor clips at the same resolution, duration and thermal state before changing exposure or antibanding behavior.
- MP4 recording through CameraX Recorder with microphone audio when permission is granted.
- Runtime-supported quality selection (UHD/FHD/HD/SD when reported by the active lens).
- Live Camera2 capture-cadence estimate derived from sensor timestamps, alongside read-only ISO/shutter data. The estimate describes camera capture-result cadence, not the encoded MP4 frame rate or screen presentation rate.
- Five-second (and other supported) start countdown.
- Pause and resume during an active recording.
- Live recording status showing bytes written and recorded duration; duration is based on CameraX recording statistics so paused time is not counted as captured footage.
- Selectable automatic, high, and maximum *target* video bitrate presets. These are encoder targets, not guaranteed fixed bitrates; CameraX/platform capability checks may adjust them.
- If a high/maximum bitrate attempt fails with an encoder-related error before the recording starts, FusionCam removes the invalid output, switches the saved preset to Auto, and retries once with a freshly bound Recorder. It does not retry after frames begin, after a user/lifecycle stop, or for storage/output errors.
- Video output is saved to Movies/FusionCam through MediaStore.

### Video format limits
- The current CameraX 1.6.2 Recorder path uses the codec/container selected by CameraX; this app version does not expose a selectable HEVC/ProRes codec setting.
- ProRes, ProRes RAW, and uncompressed RAW video are not implemented. They must not be inferred from a high-bitrate MP4 setting.
- The experimental RAW_SENSOR acquisition path now records a bounded subset of Camera2 capture metadata (sensor timestamp, exposure time, ISO, frame duration, rolling-shutter skew, lens aperture/focal length, and AE/AF/AWB states) and joins results to RAW images using exact sensor timestamps. If an image arrives first, its exact-timestamp metadata can be attached later while the frame remains queued; callback order is never used to guess a match. Frames already consumed or evicted cannot receive late metadata.
- Each staged RAW frame also carries a camera-static sensor descriptor: pixel-array and active-array bounds, CFA/color-filter arrangement, per-site black-level offsets, white level, and selected RAW output dimensions. Plane row/pixel strides are validated against frame geometry before large allocations.
- A stride-aware RAW mosaic reader now exposes unsigned 16-bit sensor samples, identifies the four Bayer CFA arrangements, and normalizes samples using per-frame dynamic black/white levels when available, falling back to camera-static calibration. A deterministic nearest-sample Bayer demosaicer reconstructs linear RGB, followed by independently tested Camera2 white-balance gain and 3×3 colour-correction stages using metadata joined to the exact sensor timestamp. An experimental still-frame processing utility now chains mosaic calibration, demosaicing, per-frame white balance, per-frame colour correction, exposure compensation, ACES-style highlight roll-off, and sRGB encoding into display ARGB pixels, with small-frame end-to-end unit coverage. This processing utility is not yet connected to the live still-capture/save workflow or RAW-video encoder.
- This metadata-aware staging layer is still not a recorder: there is no ProRes RAW encoder, ProRes RAW bitstream writer, audio muxer, finalized media container, or completed long-duration capture path.
- Actual supported resolution, frame rate, bitrate, audio behavior, thermal stability, and output quality still require physical Samsung Galaxy A54 testing.

## RAW/DNG limitations and validation
- RAW capture is strictly rear-camera-only. FusionCam selects the highest-resolution rear Camera2 camera that explicitly advertises both the RAW capability flag and at least one valid RAW_SENSOR output size; front-camera RAW is never selected. In front-camera mode, the control displays `RAW · BACK ONLY` and the capture action refuses to open a rear sensor behind the user's back. If no rear camera qualifies, DNG capture remains unavailable.
- The RAW capture dialog lets the user select from every distinct, valid RAW_SENSOR output size advertised by the selected rear camera and choose supported AE exposure compensation. FusionCam selects the rear camera with the largest advertised RAW output; front cameras are never candidates. Focus and shutter/ISO remain automatic; full manual RAW exposure is not implemented.
- Pro Camera manual ISO/shutter controls are a separate processed-camera workflow, not a RAW/DNG control panel. The supplied Galaxy A54 Android API 36 report does not expose the required Camera2 `MANUAL_SENSOR` capability or ISO/shutter request keys. Samsung's built-in Camera app has a separate native Pro mode; its controls are not thereby available to third-party Camera2 apps.
- A device advertising RAW support does not guarantee that its vendor camera HAL will accept the RAW-only session. The app handles session/capture errors and attempts to restore the normal preview.
- **Current Galaxy A54 result: RAW/DNG is unavailable through Camera2 on the supplied SM-A546E Android API 36 report.** Both rear logical cameras lack the RAW capability flag and advertise zero RAW_SENSOR output sizes, so FusionCam correctly blocks DNG capture instead of creating a false RAW file. Re-run capability discovery only if a Samsung firmware update changes the reported camera metadata.
- Pro Camera manual controls and RAW/DNG are separate features. The new metadata join is groundwork only; ProRes/ProRes RAW video is not implemented or claimed.

## Build
Pushes to `main` trigger the GitHub Actions Android build workflow. The workflow runs the JVM unit tests and the offline merged-manifest verification first, then builds the debug APK. It uploads the test reports and APK as separate workflow artifacts and publishes the APK as the `app-debug.apk` asset on the `dev-build` prerelease. This is a development/debug build, not a signed production release. A successful CI build verifies compilation and unit tests only; it does not verify camera HAL behavior, sustained performance, or image quality on a physical phone.

## Device
Target testing device: Samsung Galaxy A54. Camera capabilities are queried at runtime; actual resolutions, frame rates, RAW formats, and vendor extensions depend on the device firmware and active camera.


## Samsung Galaxy A54 Camera2 validation report (2026-12-22)
The supplied Android API 36 report for the SM-A546E identifies logical rear camera 0 as the active preview camera and also reports logical rear camera 2. Both report LIMITED hardware level and do not advertise MANUAL_SENSOR or RAW_SENSOR. Consequently, manual ISO/shutter requests and DNG capture must remain unavailable on these reported logical cameras; the ISO and exposure ranges are not evidence of manual control. SENSOR_SENSITIVITY readback on its own is diagnostic only.

Both reported cameras advertise white-balance modes AUTO, INCANDESCENT, FLUORESCENT, DAYLIGHT, and CLOUDY_DAYLIGHT. This is sufficient to expose selectable white balance as a candidate feature, but the actual request must be applied and runtime-validated on the active camera; gracefully fall back to automatic white balance if the camera HAL rejects it. The report lists exposure compensation from -2.0 EV to +2.0 EV in 0.1 EV steps, so the automatic-exposure EV control should use the reported range and step rather than assuming a fixed device-wide range.

Logical camera 0 reports a 4080x3060 pixel array and 5.54 mm focal length; logical camera 2 reports 4000x3000 and 1.74 mm. The report does not expose physical sensor IDs, so FusionCam must not claim that these logical IDs identify independently addressable physical sensors. Camera 0 remains the active preview selection in this report.

These findings are specific to this firmware, API level, and reported logical cameras. Re-query Camera2 characteristics at runtime and validate every optional request against the active camera. No manual exposure or RAW/DNG capability should be inferred from numeric ranges or readback keys alone. Physical-device testing remains necessary after each implementation change.
