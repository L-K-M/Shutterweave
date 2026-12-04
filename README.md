# Shutterweave

Shutterweave is an in-progress offline Android camera. This initial build provides a rear-camera preview and preliminary still/repeating delivery probe only. No photographic mode, probe qualification, or export is implemented yet.

Requires JDK 21, Android SDK platform 36 and build tools, and network access for the pinned Gradle dependencies. Set `ANDROID_HOME` to the SDK directory.

```sh
./gradlew clean assembleDebug test lint :core:runFixtures
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Launch Shutterweave, grant camera access, and use Diagnostics for the preliminary inventory. For the handset protocol and planned acceptance gates see [device validation](docs/device-validation.md), [imaging pipeline](docs/imaging-pipeline.md), and [implementation plan](docs/implementation-plan.md). Current evidence and remaining work are in [validation](docs/validation-record.md).

See [LICENSE](LICENSE).

For a retained YUV diagnostic sample, read its `layout.json` and replay it on the host with explicitly selected geometry and an assumed BT.601 range:

```sh
./gradlew :core:replaySample --args='sample.zip 160 120 0 0 LIMITED output.ppm'
```

Replace the dimensions and crop origin with the sample's values. This diagnostic view is not a calibrated color or exposure result.
