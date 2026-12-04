# Shutterweave

Shutterweave is an in-progress offline Android camera. This initial build provides a rear-camera preview and preliminary still/repeating delivery probe only. The diagnostic screen also offers unqualified creative YUV trials and test JPEG export. Release photographic modes and device qualification are not yet implemented.

Requires JDK 21, Android SDK platform 36, NDK 28.2.13676358, CMake 3.22.1, and network access for the pinned Gradle dependencies. Set `ANDROID_HOME` to the SDK directory.

```sh
./gradlew clean assembleDebug test lint :core:runFixtures
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Launch Shutterweave, grant camera access, and use Diagnostics for the preliminary inventory. For the handset protocol and planned acceptance gates see [device validation](docs/device-validation.md), [imaging pipeline](docs/imaging-pipeline.md), and [implementation plan](docs/implementation-plan.md). Current evidence and remaining work are in [validation](docs/validation-record.md); follow the [handset runbook](docs/handset-runbook.md) when a phone is available.

See [LICENSE](LICENSE).

For a retained YUV diagnostic sample, read its `layout.json` and replay it on the host with explicitly selected geometry and an assumed BT.601 range:

```sh
./gradlew :core:replaySample --args='sample.zip 160 120 0 0 LIMITED output.ppm'
```

Replace the dimensions and crop origin with the sample's values. This diagnostic view is not a calibrated color or exposure result.

The diagnostic trials use an assumed BT.601 limited-range transform and label integration unverified. To test an average or trails trial, select the corresponding checkbox, choose YUV repeating, set the window, run, then save the experimental result. These trials do not qualify a mode.

The optional host Ultra HDR smoke test requires CMake, Python, and libjpeg-turbo's `cjpeg`/`djpeg`. Check out libultrahdr v2.0.2 at the revision in the script, then run `tools/ultrahdr-smoke.sh /path/to/libultrahdr /path/to/output-dir`. It does not enable Ultra HDR in the app.

The processed HDR ladder trial is also experimental: enable manual exposure, select the HDR checkbox and YUV exposure ladder, and run. It uses reported settings and an assumed processed transfer, and may reject the sequence if it cannot register the brackets. It does not qualify HDR or verify physical shutter duration.

A retained RAW16 sample can be replayed using explicit, independently verified assumptions:

```sh
./gradlew :core:replayRawSample --args='sample.zip 160 120 0 0 RGGB 0.01 1.0 64 1023 LE output.pfm'
```

Replace every geometry, CFA, exposure, gain, dark level, white level, and byte-order value with the sample's validated values. The command emits a linear PFM and a validity mask; it does not qualify the calibration.

The APK packages pinned libultrahdr and libjpeg-turbo builds for arm64-v8a, armeabi-v7a, x86, and x86_64. See [third-party build notes](third_party/libultrahdr/README.md) and the bundled notices. This software is based in part on the work of the Independent JPEG Group. Ultra HDR remains experimental until independent file and display tests pass.

Diagnostics can compare the documented baseline stream size with larger advertised sizes, run a manual or AE-compensation ladder, and run a sequential short/long switch test. Use **Fast drain only** for a no-pixel-copy delivery baseline; disable it to collect center-half patch summaries (and a nine-region grid for up to 256 ladder frames), retain a single matched sample, or run an experimental processor. Cover the lens and repeat at the relevant exposure and gain to collect dark samples. The moving-light witness form records independently measured blur, speed, uncertainty and predicted first-row gap in the report. Debug loss and slow-consumer switches deliberately inject failures and do not represent camera behavior.
