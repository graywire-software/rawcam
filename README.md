<img width="150" height="150" alt="icon-color-bg" src="https://github.com/user-attachments/assets/459cda05-3edb-44b3-92af-d51a5d90e807" />


# RawCam

**RawCam** is an open-source Android camera app built on the **Camera2 API** to capture unprocessed **14/16-bit RAW (`.dng`)** sensor data directly from your device's camera—without multi-frame computational sharpening, HDR tone-mapping, or heavy denoising.

RawCam is built with **Material 3** (including Android Dynamic Color) and is a derivative of [unprocess](https://github.com/reilandeubank/unprocess) by `@reilandeubank`, which itself was based on Google's [Camera2Basic](https://github.com/android/camera-samples/tree/main/Camera2Basic) sample.

---

## Features

- **True Camera2 RAW Capture (`RAW_SENSOR` → `.dng`)**
  - Uses `CameraManager`, `CameraDevice`, `CameraCaptureSession`, `ImageReader` (`ImageFormat.RAW_SENSOR`), and `DngCreator` to save full-resolution Adobe DNG files directly to `Pictures/RawCam` via `MediaStore`.
  - Automatically detects the primary back-facing camera advertising `REQUEST_AVAILABLE_CAPABILITIES_RAW` and `FLASH_INFO_AVAILABLE`.
  - Computes accurate EXIF orientation tags using `OrientationEventListener` and `SENSOR_ORIENTATION` across portrait and landscape orientations.
- **Camera2 Flash Support for RAW Output**
  - Supports **Off**, **Auto**, and **On** flash modes alongside `ImageFormat.RAW_SENSOR` capture.
  - Runs a `CONTROL_AE_PRECAPTURE_TRIGGER_START` pre-flash metering sequence on the repeating preview session before dispatching `TEMPLATE_STILL_CAPTURE` so the LED flash fires in sync with the RAW exposure.
  - Quick flash toggle button right on the viewfinder control rail, synchronized with Settings.
- **Pixel Camera-Style Horizon & Flat Level (`LevelView`)**
  - Uses `Sensor.TYPE_GRAVITY` (with `TYPE_ACCELEROMETER` fallback) and `Display.getRotation()` coordinate remapping for low-latency, magnetometer-free tilt tracking.
  - Displays a smooth low-pass filtered horizon bar with outer reference wings and degree readout when shooting upright, and transitions to a 2D bullseye level when pointing straight up or down.
  - Snaps green within `±1.2°` of level with optional one-shot haptic feedback.
- **Rule-of-Thirds Grid Overlay (`GridLinesView`)**
  - Hardware-accelerated 3×3 alignment grid constrained directly to the aspect-matched `AutoFitSurfaceView` bounds.
- **Portrait & Landscape Auto-Rotation (`Auto-rotate camera UI`)**
  - Supports both Portrait (3:4) and Landscape (4:3) camera layouts without tearing down or restarting the active Camera2 session.
  - Dynamically repositions the Material 3 control bar, rotates the `RAW • DNG` readout and action buttons, and remaps the horizon level to the active display rotation.
  - Enabled by default and configurable in Settings (when off, locks to sensor landscape).
- **Physical Volume Button Shutter**
  - Captures a RAW DNG photo when pressing Volume Up or Volume Down (consuming the key event so system volume does not change).
  - Enabled by default and configurable in Settings.
- **Quick Settings Tile (`RawCamTileService`)**
  - Launches RawCam directly from the Android Quick Settings shade (including from the lock screen via `unlockAndRun`), and provides a one-tap **Add to Quick Settings** shortcut inside Settings (`StatusBarManager.requestAddTileService`).
- **Material 3 Settings Page (`SettingsActivity`)**
  - Edge-to-edge Material 3 UI with `DynamicColors`, `MaterialToolbar`, grouped `MaterialCardView` preference sections, `MaterialSwitch` toggles for Grid Overlay, Horizon Level, Auto-rotate camera UI, Volume button shutter, and Haptic Feedback, a Material 3 segmented button (`MaterialButtonToggleGroup`) for Flash mode (`Off` / `Auto` / `On`), a Quick Settings tile shortcut row, and an active sensor/license info card.
  - All preferences persist across sessions via `SharedPreferences`.

---

## Project Structure

```text
android/RawCam/
├── build.gradle                  # Root Gradle config (AGP 9.4.1)
├── settings.gradle               # Project module setup
├── gradle.properties             # Gradle & AndroidX properties
└── app/
    ├── build.gradle              # App module config (minSdk 33, targetSdk 36)
    └── src/
        ├── main/java/com/graywire/rawcam/
        │   ├── RawCamApplication.kt   # Material 3 DynamicColors initialization
        │   ├── MainActivity.kt        # Camera2 viewfinder, responsive HUD, volume shutter & lifecycle
        │   ├── SettingsActivity.kt    # Material 3 settings screen & QS tile prompt
        │   ├── RawCamTileService.kt   # Android Quick Settings tile launcher
        │   ├── Camera2Controller.kt   # Camera2 session, AE flash precapture & DNG writer
        │   ├── CameraUtils.kt         # RAW sensor discovery, preview sizing & EXIF math
        │   ├── AutoFitSurfaceView.kt  # Aspect-ratio-matched SurfaceView
        │   ├── LevelView.kt           # Pixel-style horizon & flat-surface level + LevelMath
        │   ├── GridLinesView.kt       # Rule-of-thirds overlay
        │   └── SettingsStore.kt       # SharedPreferences persistence
        └── test/java/com/graywire/rawcam/
            └── RawCamMathTest.kt      # Unit tests for level, EXIF & flash math
```

---

## Requirements

- **Android 13+ (API 33+)** (`minSdk = 33`, `targetSdk = 36`)
- A device with a back-facing camera supporting `REQUEST_AVAILABLE_CAPABILITIES_RAW` and `ImageFormat.RAW_SENSOR` (tested on Google Pixel 9a)
- **JDK 17+** (or Android Studio's embedded JBR) & **Android SDK 36**

---

## Building & Running

### Android Studio
1. Open the `android/RawCam` directory in Android Studio.
2. Connect an Android 13+ device with USB or Wireless Debugging enabled.
3. Click **Run** (`app`).

### Command Line (Gradle)
From the repository root:

```bash
cd android/RawCam
./gradlew testDebugUnitTest assembleDebug
```

To install the debug APK onto a connected device via `adb`:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Captured RAW photos are saved under `Pictures/RawCam/` as `RAW_yyyyMMdd_HHmmss_SSS.dng`.

---

## License & Acknowledgments

RawCam is licensed under the **Apache License, Version 2.0**. See [LICENSE](LICENSE) and [NOTICE](NOTICE) for full terms and copyright notices.

- Based on [unprocess](https://github.com/reilandeubank/unprocess) by `@reilandeubank` (Apache-2.0)
- Built upon Google's [Camera2Basic](https://github.com/android/camera-samples/tree/main/Camera2Basic) sample (`Copyright 2020 The Android Open Source Project`, Apache-2.0)
- Published by [Graywire Software](https://github.com/graywire-software/)
