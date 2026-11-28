# Batch Video Editor — Android starter project

Professional Dark UI starter for an Android batch video overlay editor.

## Current starter scope
- Kotlin + Jetpack Compose dark interface
- Logo image selection
- Logo placement and relative size controls
- Scrolling text settings
- Moving/fixed watermark settings
- Multi-select video picker capped at 100 selections
- Android system document picker; no broad storage permission requested
- Media3 Transformer dependencies included for the next implementation stage

## Important status
This is a source project scaffold, **not a finished APK**. The export button currently validates selection and displays a status message. It does not yet render overlays or export edited videos. The next engineering stage must implement Media3 `OverlayEffect` / `TextureOverlay` rendering, timed ticker/watermark motion, sequential batch processing, progress reporting, cancellation, and export destination handling.

## Open in Android Studio
1. Open the `BatchVideoEditor` folder in Android Studio.
2. Use JDK 17.
3. Allow Gradle sync.
4. Connect an Android device or start an emulator.
5. Run the `app` configuration.

## Technical notes
- Minimum Android version: Android 6.0 (API 23), matching Media3 Transformer compatibility.
- The system picker grants access only to user-selected media. The app does not request broad storage access.
- Media3 Transformer is included as the intended local video export engine.
- Build configuration versions may need updating to match the Android Studio/Gradle installation.

## Official references
- Media3 editing guide: https://developer.android.com/media/implement/editing-app
- Storage Access Framework: https://developer.android.com/training/data-storage/shared/documents-files
