# Changelog

## 0.2.6 — Guided collection redesign

- Default to a single guided flow; move manual tools and report/update screens into Menu.
- Camera2 framing viewfinder, lens/target prompts, automatic per-lens RAW ladders and optional advanced capture options. Preview releases before acquisition.
- Flat-first new runs use preview-derived reference exposure where available, retain matched reference for dark frames. Existing plans remain resumable.
- Chime/toast and notification instructions for external camera steps; open Mi Camera or a recognized single GCam package when available.
- Confirmed reset stops collection and removes all app-owned sessions and cached reports; does not remove external originals.
- Launcher refreshes ADB server at startup (opt-out --no-adb-restart), polls for a phone and prompts for authorization/cable issues.

## 0.2.5 — USB activation troubleshooting

- Windows launcher uses `python` only and validates Python and the extracted script before running.
- ADB discovery includes adjacent platform-tools and Android SDK environment paths.
- Print explicit activation stages and sanitized Android provisioning errors instead of a generic failure.
- Bypass configured HTTP proxies for the loopback USB tunnel; show bridge verification errors in the setup screen.
- Keep automatic shell-only provisioning and authenticated allowlisted USB diagnostics; no token entry.

## 0.2.4 — Comprehensive session reliability

- Wait for continuous logger readiness before capture; start hardware validation automatically on a new run or retry it when incomplete.
- Pause at native capture boundaries, drain and close log segments, and flag truncated diagnostic output in the completeness report.
- Reserve manual Scan/RAW controls for use outside a comprehensive run. Preserve all prior evidence and signing identity.


## 0.2.3 — Comprehensive calibration runs

- Start one continuous USB log service across validation, RAW, external camera tests and media collection; external notification guide reuses the same service.
- Run-specific persistent task plan, evidence links, progress and substeps, pause/resume with log segments, retry and final missing-evidence review.
- Finish calculates preliminary calibration and opens Report. Export current run or all historical sessions separately. Previous data remains on disk.
- Log interruptions and limits are explicit; USB reconnect, foreground service time limits and physical target changes require user action.

## 0.2.2 — One-click USB activation

- Remove manual token entry. The laptop generates an in-memory credential, provisions it over authenticated USB ADB through a permission- and UID-restricted provider, verifies shell access, and opens the app.
- Start the HTTP bridge before provisioning and remove forwarding on exit or activation failure. Prefer adb beside the launcher when available.
- Preserve the calibration wizard, recording, RAW analysis and unified JSON. Use matching APK and USB bridge ZIP. No Wi-Fi or root required.

## 0.2.1 — Guided calibration wizard

- Persistent per-camera validation, dark/flat ISO and exposure ladders, gray-card lighting tasks, labeled media and external camera test checklist. Failed/partial/skipped/confirmed outcomes distinguished.
- Five RAW frames per wizard point; sampled Bayer-position statistics and temporal pair variance, optional original DNG retention, preliminary matched-exposure noise fits and neutral gain candidates.
- Separate notification-guided Mi Camera and BSG test plans with step numbers, Done/Skip/Stop and EIS comparison prompts.
- MP4 track metadata, sample timing and estimated video payload bitrate; no unsupported claims about visually duplicate frames or automatic EIS effectiveness.
- Single JSON retains progress, analysis, original selected media and prior sessions; on-device validation required.

## 0.2.0 — USB diagnostics and unified evidence

- Replace Wireless ADB setup with an authenticated USB reverse bridge; laptop remains connected. No root or Wi-Fi required.
- Native per-camera YUV feed probes: capture-result metadata, timestamps, physical results, sampled luma statistics and measured delivery rate.
- Continuous camera-related laptop logcat plus camera service snapshots and guided external camera tests.
- Single JSON report with structured metadata, logs, session groups, SHA-256 and base64 media; retains previous local sessions.
- Correct Rational and complex Camera2 JSON serialization and include advertised high-resolution streams.
- Device verification pending; no claim to capture private external-app frames or automatically fit calibration.

## 0.1.3 — Local ADB and standard mode

- Make the existing localhost-only ADB transport explicit; discover this phone's advertised pairing and connection ports using Android DNS-SD, with manual fallback.
- Detect Wi-Fi association and offer Wi-Fi settings; no claim to bypass Android's Wireless debugging activation requirements.
- Continue without ADB for Camera2 hardware scans, RAW samples, reports and updates; explicitly mark shell-only diagnostics skipped.
- Report build type, build tags and diagnostic access level. Root is not required or enabled.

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
