# FusionCam startup recovery baseline

- Known-good APK: `App-debug-35.apk`
- Exact matching GitHub Actions build: `#727`
- Baseline source commit: `cbea79332dcf16f845a64a02fdaefdbf2d3b1e47`
- Baseline APK SHA-256: `33e29bd02c3490a8de9bbd51c5dc23074c094d8d32fa4b5c98763658093873e9`

This branch starts from the exact source commit that produced the user's last-confirmed-working APK. It is intentionally isolated from `main`.

The branch workflow adds an Android API 36 emulator startup smoke test. The test checks that the app process survives launch and that no fatal exception is logged. Passing this emulator test is not a substitute for physical Galaxy A54 verification.

Changes after baseline will be advanced onto this branch in controlled steps so startup regressions can be narrowed down without discarding the current `main` history.
