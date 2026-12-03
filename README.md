# Shutterweave

Shutterweave is an in-progress offline Android camera. This initial build provides a rear-camera preview and preliminary still/repeating delivery probe only. No photographic mode, probe qualification, or export is implemented yet.

Requires JDK 21, Android SDK platform 36 and build tools, and network access for the pinned Gradle dependencies. Set `ANDROID_HOME` to the SDK directory.

```sh
./gradlew clean assembleDebug test lint
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Launch Shutterweave, grant camera access, and use Diagnostics for the preliminary inventory. For the handset protocol and planned acceptance gates see [device validation](docs/device-validation.md), [imaging pipeline](docs/imaging-pipeline.md), and [implementation plan](docs/implementation-plan.md). Current evidence and remaining work are in [validation](docs/validation-record.md).

See [LICENSE](LICENSE).
