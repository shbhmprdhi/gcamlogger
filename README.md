# GCamLogger

USB-first Android camera diagnostics for GCam tuning. v0.2.0 uses an authenticated laptop bridge, not Wireless ADB. Standard Camera2 and RAW tests work without the laptop.

## Quick start
1. Install the signed Android APK from Releases. Install Python 3 and official Android Platform Tools on the laptop; put adb on PATH or pass --adb with the executable path.
2. Enable USB debugging, connect a data cable and approve the laptop's RSA prompt. Verify with adb devices -l.
3. From this repository run python3 desktop/usb_bridge.py (Windows: py -3 desktop/usb_bridge.py or double-click desktop/Activate-GCamLogger.bat). If multiple phones, pass --serial.
4. Enter the printed session token in the app's Setup tab. Keep USB and the bridge window open for shell diagnostics. Ctrl+C stops the bridge and removes its reverse tunnel.
5. Scan hardware, probe each accessible lens, run guided stock/GCam logging, capture RAW frames, and optionally import original media. Export one JSON in Report.

## Security and evidence
- Host listener binds to 127.0.0.1 and uses a random session token; adb reverse maps the phone's localhost to the host. Only fixed diagnostic commands are allowlisted. No network ADB, arbitrary shell execution, root escalation or changes to vendor settings. Camera service watch may be enabled during recording and stopped afterwards.
- Native YUV probe records actual CaptureResult values, timestamped luma statistics and observed delivery FPS; not full preview video. External camera logs cannot guarantee access to another app's private frames or all vendor tags. Advertised camera modes are not verified by enumeration alone.
- Unified JSON embeds original media as base64 (large files), preserves old sessions, and includes SHA-256 of source files. Review sensitive metadata/logs before sharing. No automatic upload.
- No device-side privileged service; USB must remain connected during shell collection. Root is not required; shell permission restrictions remain.
- Calibration fitting and BSG-specific XML mapping require controlled RAW samples and the exact GCam configuration schema.

## Build and signing
GitHub Actions tests, lints and automatically publishes signed new beta versions. Existing releases are not overwritten. See docs/TESTING.md for prior preview tests.
