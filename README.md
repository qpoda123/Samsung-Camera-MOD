# Samsung Camera zoom mod (experimental, untested)

## Build
- PC: Android SDK 35 + JDK 17 + Gradle 8.11.1, then `gradle :app:assembleDebug`
- Or push this folder (including .github) to a GitHub repo and download the `apk` artifact from Actions.

## Use (Camera 14.1.01.17)
1. Install, enable in LSPosed, scope: Camera (com.sec.android.app.camera).
2. Force stop Camera, reopen, zoom to max, take a photo.
3. Check the LSPosed log for `ZoomProbe` lines.

FACTOR in Hook.java sets the multiplier.

## Undo
Disable the module and force stop Camera.
