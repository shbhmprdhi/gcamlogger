# Changelog

## 0.1.2 — Guided setup and UI polish

- New logo, adaptive launcher icon and Material 3 dashboard.
- Progressive setup with permission detection, developer options, separate pairing/connection instructions, numeric inputs, saved ports and pairing progress, battery checks and reset.
- Separate home, recording, RAW, reports and updates screens; beta channel remembered by default.
- Local session history, cached ZIP sharing and Android document picker for saving reports.
- Connection status, copyable feedback and notification test controls. Device testing remains required.

## 0.1.1 — Android 16 adaptation

- Compile and target API 36, retaining Android 11 minimum.
- Report Android 16 hybrid exposure, color temperature/tint, night indicator and HEIC Ultra HDR capabilities where exposed.
- Handle Android foreground service timeout with partial-session retention.
- Explicit Android 16 SDK setup in CI. Active validation of new camera controls remains pending.

## 0.1.0 — diagnostic preview

- Local Wireless ADB pairing and shell verification.
- Camera2 metadata and stream inventory, device and sensor inventory, selected read-only shell dumps.
- Foreground passive recording using repeated logcat and camera service snapshots, optional camera tag monitor.
- Notification-based manual guided testing of common photo and video modes.
- Experimental manual ISO/exposure RAW acquisition with three timestamp-matched DNGs and result metadata per run.
- User-selected photo/video import and shareable ZIP reports.
- GitHub release update check with APK digest, package, version and signer verification.

Not included yet: general active stream testing, fitted scientific RAW calibration, automatic media/capture matching, XML editor, automatic progression, overlay, continuous lossless log streaming, comprehensive privacy filtering, HTML report, pause/resume. Device validation is pending.
