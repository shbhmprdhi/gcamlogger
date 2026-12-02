# GCamLogger

USB-first Android camera diagnostics for GCam tuning. v0.2.6 uses an authenticated laptop bridge, not Wireless ADB. Standard Camera2 and RAW tests work without the laptop.

## Quick start
1. Install the signed Android APK from Releases. Install Python 3 and official Android Platform Tools on the laptop; put adb on PATH, extract platform-tools beside the bridge, or pass --adb with the executable path.
2. Enable USB debugging, connect a data cable and approve the laptop's RSA prompt. Verify with adb devices -l.
3. From this repository run python3 desktop/usb_bridge.py (Windows: python desktop/usb_bridge.py or double-click desktop/Activate-GCamLogger.bat). If multiple phones, pass --serial.
4. The launcher automatically provisions the session credential through a shell-only Android provider, verifies the USB bridge and opens GCamLogger. No manual token entry. Use the matching APK and launcher (v0.2.2 or newer). Keep USB and the bridge window open for shell diagnostics. Ctrl+C stops the bridge and removes its reverse tunnel. The launcher prints five activation stages and sanitized provisioning failure details; the app also shows verification errors.
5. Open the default Guided collection screen and tap Start / Next. The continuous USB logger runs across the whole session; pause/resume saves segments, and notification-guided camera tests reuse it. USB validation starts automatically, then dark/flat exposure ladders and gray-card shots, separate notification-guided stock/BSG tests, labeled media imports, and preliminary analysis. Finish and analyze to check outstanding/skipped tasks, then export the current run as one JSON in Report. Historical sessions can also be exported separately. Keep the app foreground during native RAW capture. The viewfinder is for positioning; Next releases it and runs the selected lens/target ladder automatically. Menu contains manual tools and a confirmed reset of app-owned evidence. The launcher restarts the shared ADB server at startup and waits for authorization; use --no-adb-restart to preserve other ADB sessions. Default wizard stores statistics rather than full DNGs; enable retention for selected reference sets.

## Security and evidence
- Host listener binds to 127.0.0.1 and uses a random in-memory session token. The provisioning provider requires DUMP permission and checks Binder UID 2000 (shell) or 0 (root); no token is printed or placed in the launcher activity intent; adb reverse maps the phone's localhost to the host. Only fixed diagnostic commands are allowlisted. No network ADB, arbitrary shell execution, root escalation or changes to vendor settings. Camera service watch may be enabled during recording and stopped afterwards.
- Native YUV probe records actual CaptureResult values, timestamped luma statistics and observed delivery FPS; not full preview video. External camera logs cannot guarantee access to another app's private frames or all vendor tags. Advertised camera modes are not verified by enumeration alone.
- Unified JSON embeds original media as base64 (large files), preserves old sessions, and includes SHA-256 of source files. Review sensitive metadata/logs before sharing. No automatic upload.
- No device-side privileged service; USB must remain connected during shell collection. Root is not required; shell permission restrictions remain.
- Preliminary per-ISO noise fitting and gray-card gain estimates are available; independent validation, EIS motion comparison and exact BSG XML mapping remain required.

## Build and signing
GitHub Actions tests, lints and automatically publishes signed new beta versions. Existing releases are not overwritten. See docs/TESTING.md for prior preview tests.
