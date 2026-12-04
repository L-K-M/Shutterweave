# Shutterweave

Shutterweave is an in-progress offline Android camera. This initial build provides a rear-camera preview and preliminary still/repeating delivery probe only. The diagnostic screen also offers unqualified creative YUV trials and test JPEG export. Release photographic modes and device qualification are not yet implemented.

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

The diagnostic trials use an assumed BT.601 limited-range transform and label integration unverified. To test an average or trails trial, select the corresponding checkbox, choose YUV repeating, set the window, run, then save the experimental result. These trials do not qualify a mode.

The optional host Ultra HDR smoke test requires CMake, Python, and libjpeg-turbo's `cjpeg`/`djpeg`. Check out libultrahdr v2.0.2 at the revision in the script, then run `tools/ultrahdr-smoke.sh /path/to/libultrahdr /path/to/output-dir`. It does not enable Ultra HDR in the app.
