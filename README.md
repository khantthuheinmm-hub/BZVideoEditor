# BZ Video Logo Editor

Android app for batch exporting videos with logos, scrolling text, moving or fixed watermarks, and optional photo intros and outros. Processing runs locally using Media3 Transformer.

## Use

1. Select videos with the Android photo picker.
2. Configure the optional overlays and output resolution or frame rate.
3. Start batch export. The foreground service continues when the app is in the background. Open its notification to return to the editor or cancel the batch.
4. Completed videos appear in `Movies/BZVideoEditor`. Source videos are unchanged.

Notification permission is optional on Android 13 and later. On Android 9 and earlier, saving to the shared gallery requires storage permission. Device codec support and available storage can affect exports. Individual failures are reported while the remaining batch continues. Android may stop long-running work when its foreground-service time limit is reached.

## Build and test

Use JDK 17 and the Android SDK with platform 36 and build tools 35.0.0. Set `ANDROID_HOME` or configure `sdk.dir` in an untracked `local.properties` file.

```sh
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
```

On Windows use `gradlew.bat` instead. The debug APK is written to `app/build/outputs/apk/debug/`. The GitHub Actions workflow also builds an APK artifact.

The minimum supported Android version is API 23. Actual encoding speed depends on the device, input and selected effects. Media3 uses available device codecs and the exporter retries eligible decoder failures with software decoding.
