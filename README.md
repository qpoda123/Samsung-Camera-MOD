# Samsung Camera zoom mod (experimental)

LSPosed module that raises the digital zoom limit of Samsung Camera.

**Only for Camera 14.1.01.17** (developed on a Galaxy S23 Ultra, One UI 6.1). It hooks internal,
partly obfuscated names, so other versions may not work or may crash. Zoom beyond the stock limit
is crop and upscaling: bigger, not more detailed.

## Use
1. Install, enable in LSPosed with scope Camera (com.sec.android.app.camera).
2. Open "Samsung Camera Zoom" to pick the limits and buttons.
3. Force stop Camera after any change.

## Settings
- Limit multiplier, separately for limits of 100x or more and for lower ones
- Extra zoom button in the top and bottom rows
- Debug logging (`ZoomMod` lines in the LSPosed log)
- Super-resolution fix, off by default: Samsung's (ArcSoft) super-resolution fails above 100x, so the
  shot is processed as 100x and its centre is then upscaled to the chosen zoom. Saved photos only
  (not preview or video). Upscaling method and extra sharpening are the module's own processing,
  not Samsung settings, and add no detail beyond 100x.

- Camera setting overrides (experimental, stock by default): selectors for a few known camera request
  keys, plus a box of `key=value` lines for others, such as `samsung.android.control.adaptivePixelMode=1`. Changes are logged under `ZoomMod`.
  Which values do anything useful is untested.

- Debug log file: Start and Stop buttons in the settings app record a root logcat (needs root),
  keep the Camera app, camera service and crash lines, and save a `.txt` with device and settings
  info to Downloads.

- Horizon level control (very experimental, off by default): sets the camera service's
  `HorizonLevelControl` session key when Camera opens. Whether it does anything on this phone is unknown.

## Build
GitHub Actions builds the `apk` artifact on push. Locally: JDK 17, Android SDK 35, Gradle 8.11.1,
`gradle :app:assembleDebug`.

## Undo
Disable the module and force stop Camera. Use at your own risk.
