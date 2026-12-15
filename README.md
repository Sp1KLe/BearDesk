# BearDesk

Android companion app for consent-based remote support over a local Wi-Fi network.

## Current status
Version 0.1.0 is the first Android UI prototype. It includes a warm dark Material 3 interface, device ID placeholder, connection form, and explicit-consent messaging. Network pairing, screen streaming, and remote input are not implemented yet.

## Build
GitHub Actions builds a debug APK on pushes and pull requests to `main`, and can also be started manually from the Actions tab.

The APK is published as the `BearDesk-debug-apk` workflow artifact.

## Safety model
Remote sessions must be visible and explicitly approved on the device being accessed. No stealth access, hidden persistence, or bypass of Android permission prompts.


Build workflow: `.github/workflows/android.yml`.
