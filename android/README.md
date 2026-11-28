# Nexora Video — Android starter

This is the first native Android milestone for Nexora Video. It is a Kotlin Android application, not a website shortcut or WebView.

## Build the APK
1. Open the repository's **Actions** tab.
2. Select **Build Nexora Video Android APK**.
3. Tap **Run workflow** on the main branch.
4. Open the completed run and download the `nexora-video-debug-apk` artifact.
5. Extract the artifact ZIP and install `app-debug.apk` on your Android device.

The workflow also runs automatically when files under `android/` are changed.

## Current scope
The first APK opens a native Nexora Video interface with dark styling and JB branding. Feed cards are sample placeholders. A real backend, video playback, sign-in, uploads, likes, comments, subscriptions, and creator channels are not implemented yet; they are subsequent development stages.

This project lives in `android/` so the existing website files at the repository root remain separate.
