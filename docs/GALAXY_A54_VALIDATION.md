# Samsung Galaxy A54 validation checklist

Target device: Samsung Galaxy A54 5G (SM-A546E).

This checklist separates automated build verification from tests that require the physical phone. A successful CI run is not evidence that the Samsung camera HAL accepts a capture configuration or that output quality is correct.

## Before testing

- [ ] Install the latest debug APK from the successful GitHub Actions build.
- [ ] Record the Android version, Samsung One UI version, and FusionCam build/commit.
- [ ] Confirm camera and microphone permissions are requested only when their features need them.
- [ ] Confirm the app opens without a crash and the preview appears.

## Processed photo and camera controls

- [ ] Capture repeated photos at each available JPEG quality; verify files open and appear in Pictures/FusionCam.
- [ ] Test rear/front switching and confirm controls reflect the active lens.
- [ ] Test flash in photo mode and torch in video mode.
- [ ] Copy a saved flash-photo sensor report and inspect `CAM2 STILL`: record AE mode/state, flash mode/state, reported flash-strength level, still-frame AF state, lens focus distance, ISO, and shutter time. Compare AF STATE FOCUSED LOCKED versus NOT FOCUSED LOCKED for sharp and blurry results; treat unavailable result keys as NOT REPORTED, not as proof of focus success.
- [ ] In particular, confirm whether the Samsung HAL uses ON_AUTO_FLASH/ON_ALWAYS_FLASH, where manual strength is ignored; missing metadata must remain NOT REPORTED rather than inferred.
- [ ] Copy the rear-camera capability report and record `Single-flash strength`, `Torch strength`, and `Flash strength request key` for each rear camera. Only treat manual flash strength as advertised when Android API 35+ reports a flash unit, both maximum strength levels exceed 1, and the request key is present. This report is diagnostic only; verify a dedicated capture path before claiming the photo flash power is adjustable.
- [ ] In very low light, capture several rear flash portraits without tapping to focus; then repeat after tapping the subject. Confirm the shutter waits briefly for AF and never remains disabled after a timeout.
- [ ] In a fresh, dark/static rear flash scene, check whether the LED torch assist pulses briefly before autofocus and is off before the still-photo flash. Confirm it is skipped for bright or moving scenes, stale/missing scene data, front camera, video, and Pro mode; verify capture continues normally if torch enable fails. Compare focus sharpness over repeated matched shots rather than assuming the light pulse improved focus.
- [ ] In mixed indoor lighting, capture a Night Mode burst and compare colour across the five source frames. Confirm AWB lock is applied only when the active camera advertises both lock availability and the request key; when an advertised lock request fails, verify the centre JPEG is saved without multi-frame fusion and all camera locks are released.
- [ ] Confirm the AI Director reports FACE AF, FACE AE, or FACE AF+AE only when the corresponding Camera2 regions are advertised; verify face tracking is disabled in Pro mode and a user tap temporarily takes priority.
- [ ] Copy the rear-camera capability report and compare standard/high-resolution JPEG output sizes with the actual saved photo dimensions. Check the new `Night Mode AWB lock` field separately for each rear camera; do not infer lock support from selectable white-balance presets. Do not offer a 50 MP selector unless the camera advertises a usable output and the chosen capture path produces it.
- [ ] Test pinch zoom, zoom presets, tap-to-focus, and exposure compensation.
- [ ] Toggle the 3×3 composition grid on and off; verify it stays aligned over the preview and does not appear in saved photos or videos.
- [ ] Restart the app and verify the grid on/off preference is restored.
- [ ] Test 3, 5, and 10 second timers, including cancelling a countdown.
- [ ] Test capture while rotating the device and after returning from the background.
- [ ] Check that rapid shutter taps do not create overlapping captures or leave the shutter disabled.

## Video

- [ ] Test every quality actually advertised by the active rear lens (UHD/FHD/HD/SD where available).
- [ ] Confirm the finished MP4 dimensions from encoded metadata, not the selector label. UHD must be 3840×2160 (rotation-equivalent dimensions are acceptable); a lower output must be reported as a mismatch and never described as 4K.
- [ ] Check the encoded MP4 presentation timestamps for regular video and compare the measured average FPS with the fixed rate requested in FusionCam. In Auto mode, record the measured rate without assuming 30 FPS. Treat missing or unreadable timestamps as FPS UNVERIFIED.
- [ ] Confirm selecting a quality never silently falls back to a lower resolution; if the selected mode cannot bind, show an error and let the user explicitly select a supported quality.
- [ ] If an exact video session is rejected, confirm FusionCam keeps the preview running, disables recording, marks the selected quality unavailable, and allows recovery after choosing a different quality.
- [ ] Record for at least 10 minutes at FHD, then check playback, audio/video sync, file duration, and thermal behavior.
- [ ] Observe the live FRAME CADENCE readout in Photo and Video modes; compare it across cool and warm device states. Treat it as Camera2 capture-result cadence only, then separately inspect actual encoded video timestamps for recorded FPS and dropped frames.
- [ ] Test pause/resume and confirm paused time is excluded from recorded duration.
- [ ] Test stopping a recording after repeated pause/resume cycles.
- [ ] Verify microphone-denied behavior is clear and does not leave the UI stuck.
- [ ] Verify the resulting MP4 plays in Samsung Gallery and another Android player.
- [ ] On UHD/FHD, test High and Maximum bitrate presets. If the encoder fails before the first recording frame, confirm FusionCam retries once with Auto, saves a playable MP4, and remembers Auto for the next attempt.
- [ ] Confirm a failure after recording has begun, a user stop, and an insufficient-storage error do not trigger a bitrate retry.

## High-speed video (120 FPS)
- [ ] Run VIDEO → 120 FPS · CHECK / RECORD and save the full rear-camera report with the Android/One UI version.
- [ ] Confirm whether each rear Camera2 ID advertises constrained-high-speed sizes and ranges that include 120 FPS.
- [ ] Confirm whether the AVC encoder reports the same size/rate combination as supported.
- [ ] A dedicated Camera2 constrained-high-speed recorder is now implemented for the matching rear-camera/AVC size and FPS mode. Verify that it actually starts and writes a playable 720p/120 FPS MP4 on this A54.
- [ ] Validate actual encoded frame timestamps, dropped frames, audio synchronization, playback speed, and sustained thermal stability; an advertised mode or successful file write alone is not proof of correct 120 FPS output.
- [ ] Compare the live SENSOR FPS displayed during 120 FPS recording with Samsung Gallery's reported FPS for the saved clip. The live figure is Camera2 sensor timestamp cadence, not encoded MP4 track FPS. If sensor cadence is near 120 but Gallery reports less, inspect encoder output timestamps; if both are low, investigate camera capture cadence or HAL delivery.
- [ ] Repeat indoor-light tests with the 50 Hz anti-banding preference enabled where advertised, then compare against an outdoor daylight clip. This is best-effort only; high-speed exposure timing can still allow flicker.

## RAW/DNG

- [x] Historical Android API 36 survey: both reported rear logical cameras lacked RAW capability and RAW_SENSOR output sizes.
- [x] Latest Android 17 / API 37 report: active rear logical camera 0 reports RAW/DNG unavailable; retain the runtime gate and do not offer DNG.
- [ ] Re-run the capability survey after any Samsung firmware update that may change Camera2 metadata.
- [ ] Only if a rear camera later advertises both RAW capability and output sizes: capture at each offered size and verify CameraX preview recovery after capture, cancellation, backgrounding, and session errors.
- [ ] Only if genuine DNG capture becomes available: open each DNG in a trusted RAW editor and inspect orientation, dimensions, colour, black levels, highlights, corruption, stale frames, and metadata matching.
- [ ] Record any Samsung camera-HAL errors. Do not treat a successful DNG file write alone as proof of correct image quality.

## Storage and recovery

- [ ] Verify internal photo and video destinations.
- [ ] Select a writable SD-card or USB folder through Android's folder picker.
- [ ] Capture to external storage and verify the copied file opens.
- [ ] Test removal/disconnection during a copy; verify the private recovery copy remains available.
- [ ] Retry a failed external copy and verify no duplicate or truncated file is presented as successful.
- [ ] Confirm changing the destination does not expose existing private app files.

## Performance, thermal, and privacy

- [ ] Use the camera continuously for 15 minutes; note preview smoothness, dropped frames, heat, and memory behavior.
- [ ] Repeat photo capture and video recording after the phone warms up.
- [ ] Check that camera use remains responsive after returning from another app.
- [ ] Confirm photos and videos remain on-device unless the user explicitly exports them.
- [ ] Confirm there are no unexpected network requests or analytics disclosures.
- [ ] Confirm permission denial and revocation are handled without crashes.

## Results record

For each test, record: PASS / FAIL / NOT AVAILABLE, the exact camera/lens and selected settings, observed behavior, and any relevant logcat error. Attach sample outputs only after removing personal or location metadata if sharing them.


## Latest capability snapshot — Android 17 / API 37 (2026-12-25)

The latest supplied SM-A546E diagnostic identifies rear logical camera 0 as the active preview camera:

- Hardware level: LIMITED.
- Advertised capability flags: BACKWARD_COMPATIBLE and BURST_CAPTURE.
- Sensor orientation: 90 degrees.
- Pixel array / active array: 4080x3060.
- Focal length: 5.54 mm.
- MANUAL_SENSOR: not advertised; manual ISO/shutter are unavailable through this reported Camera2 interface.
- Manual focus: unavailable through the reported interface.
- Selectable white-balance modes: advertised; capture-path acceptance and visible colour changes still need on-device verification.
- RAW/DNG: unavailable; do not create or label JPEG output as RAW.
- Physical sensor IDs: not exposed; do not claim that logical IDs represent independently addressable physical sensors.

This update covers the active camera 0 snapshot only. The detailed camera 2 observations below in the older API 36 baseline are historical and are not a refreshed API 37 camera 2 report. Re-run the camera survey for both rear logical cameras on the current firmware before making claims about camera 2. A LIMITED hardware level, exposure compensation range, or ISO result readback does not imply manual exposure or RAW support.

## Historical capability snapshot — Android API 36 (2026-12-22)

The following two-camera details are retained as the earlier report, not as a substitute for the API 37 survey:


The supplied Android API 36 report identifies logical rear camera 0 as the active preview camera. Both reported rear cameras advertise the LIMITED hardware level and do not advertise MANUAL_SENSOR or RAW_SENSOR.

- Camera 0: 4080x3060 pixel array; autofocus modes include AUTO and CONTINUOUS_PICTURE; selectable AWB modes are advertised; manual ISO/shutter and RAW/DNG are unavailable.
- Camera 2: 4000x3000 pixel array; AF mode is OFF only and minimum focus distance is 0.0 diopters; selectable AWB modes are advertised; manual ISO/shutter and RAW/DNG are unavailable.
- Both report exposure compensation range -20..20 in 1/10 EV steps. Keep this as automatic AE compensation; it is not manual shutter control.
- The report advertises ISO result readback on both cameras, but not SENSOR_SENSITIVITY as a request key. Readback does not grant manual ISO control.

Regression tests in `GalaxyA54CapabilityProfileTest` lock these advertised-metadata decisions into the JVM test suite. White balance remains an advertised capability only: successful CI tests cannot prove that the Samsung HAL accepts each AWB setting. Confirm each preset through the actual capture path on the phone before describing it as device-validated.

## Current known limitations

- RAW/DNG is currently NOT AVAILABLE through Camera2 on the latest supplied API 37 report for active rear camera 0. Manual ISO/shutter and manual focus are also not exposed through that reported interface. The earlier API 36 survey likewise found no RAW on either reported rear camera. Re-check after firmware changes; do not synthesize DNG files from JPEGs.
- White-balance presets are advertised by both reported rear cameras, but they still need visual validation using test photos after applying each preset. A request accepted by CameraX does not prove the saved photo's colour changed as intended.
- The experimental metadata-aware RAW processing utility is not yet connected to the normal still-photo save workflow.
- ProRes, ProRes RAW, and uncompressed RAW video are not implemented.
- CI compilation and unit tests do not establish real-device compatibility, sustained performance, or image quality.
