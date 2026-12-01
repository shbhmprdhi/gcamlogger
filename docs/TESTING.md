# First device acceptance test (Xiaomi lisa)

1. Install a release APK signed with the permanent key. Keep the keystore offline.
2. Enable developer options and Wireless debugging. Use split screen to enter the pairing port and code in GCamLogger while the system pairing dialogue is open. Use the separate connection port and confirm shell UID 2000.
3. Grant camera and notification permissions. Disable battery restrictions if necessary.
4. Run hardware scan; export the archive and review collection_status.json and camera2.json. Check whether the main, ultrawide, macro and selfie IDs are exposed. Empty or restricted files are not proof of unsupported hardware.
5. Start guided logging and launch Mi Camera. Follow the notification instructions, marking steps manually or skipping unsupported modes. Stop after testing. Repeat with GCam manually opened.
6. Select the resulting test media and export ZIP. Media is stored separately from logs in this preview; correlate by timestamps manually. Inspect private information before sharing.
7. Confirm stop removes the ongoing notification and watch monitor. Disable Wireless debugging after testing.
8. Verify updates reject wrong package, signer, checksum and version.

Scientific calibration: measure RAW noise using repeated dark and evenly illuminated frames over ISO and brightness sweeps; validate on held-out captures. Color needs controlled illuminants and reference targets; lens distortion needs geometry targets. Stock JPEG and logs cannot replace RAW measurements.

Known limits: ADB library pairing/streams need real-device tests; camera watch depends on ROM. Snapshots can miss short-lived events and repeat log lines; redaction is best-effort. Android 15+ dataSync foreground service time limits apply; timeout handler retains partial data and stops the service. Android 16/API 36 is the primary test OS. Inspect the android16 object per camera in camera2.json; support is reported, not actively verified. Test local ADB pairing, edge-to-edge controls and package installer on the actual ROM. No root or privileged camera HAL access is assumed. Voice disabled as requested.
