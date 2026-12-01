# GCamLogger

Rootless, phone-only camera diagnostics and GCam tuning evidence collection. First target: Xiaomi 11 Lite NE 5G (lisa).

## 0.1.3 preview

Kotlin 2.1.20, Jetpack Compose Material 3, Android Gradle Plugin 8.9.2, Gradle 8.11.1, JDK 17, Android 11+ (target API 36). Embedded libadb-android 3.1.1 using localhost Wireless debugging.

- Guided setup supports optional ADB: localhost-only pairing and connection, local DNS-SD port discovery with manual fallback, Wi-Fi association guidance, and a standard mode for Camera2/RAW without shell access. Android must start Wireless debugging itself.
- Scan Camera2 characteristics, stream maps and selected shell/HAL diagnostics. On Android 16, report advertised hybrid AE modes, CCT range and request keys, night scene indicator and HEIC Ultra HDR output sizes.
- Record camera service snapshots and filtered recent logcat; optional camera tag monitor if the ROM supports it.
- Guided manual test progression in a foreground-service notification.
- Experimental foreground manual RAW lab: three timestamp-matched DNGs and metadata at one ISO/exposure per run.
- Import selected media, view saved sessions, share or save a diagnostic ZIP.
- Check GitHub Releases for updates; verify digest, package, version and signer before installation.

Device validation and CI build verification are pending. This preview does **not** yet fit noise models, automatically detect captures, associate imported media with test steps, or generate a BSG XML. See [acceptance test](docs/TESTING.md).

## Build / release

Use GitHub Actions > Android CI and release. Pushes to main/master and pull requests build debug APKs. On pushes to the default branch, CI automatically publishes a signed beta release when the app version is newer than all existing releases, after debug tests, lint and signing verification succeed. Manual Run workflow with publish enabled is a fallback. Add these repository Actions secrets:

- ANDROID_KEYSTORE_BASE64
- ANDROID_KEYSTORE_PASSWORD
- ANDROID_KEY_ALIAS
- ANDROID_KEY_PASSWORD

The workflow uses a temporary keystore, verifies APK signature and version and publishes a beta tag derived from versionName. Install the signed APK rather than a debug build if you want future release updates. Future versions require incrementing both versionCode and versionName and updating CHANGELOG.md; the workflow generates the release tag automatically. Existing releases are not overwritten.

Local build: install JDK 17, Android SDK 36 and Gradle 8.11.1, then run `gradle :app:assembleDebug`.

No telemetry. Logs may still contain sensitive details; review them and selected media before sharing. Keep keys outside this repository. Disable wireless debugging after use.

Third-party components: [libadb-android](https://github.com/MuntashirAkon/libadb-android), Conscrypt, Bouncy Castle, AndroidX and Kotlin. Upstream license obligations need review before broad redistribution.
