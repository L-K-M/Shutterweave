# Shutterweave

> [!IMPORTANT]
> LLM disclosure: This codebase was written with substantial help from large language models: AI coding agents working from the [`AGENTS.md`](AGENTS.md) brief in this repo.

**Latest release:** v<!-- version -->0.1.0<!-- /version --> · [Download](https://github.com/L-K-M/Shutterweave/releases/latest)

Shutterweave is an offline, foreground Android camera for tripod use. Choose Night HDR, Long Exposure, or Light Trails and a capture window up to 60 seconds. Unverified devices can take trial photographs and export diagnostic evidence. Modes become qualified per configuration after device and scene acceptance.

Build with JDK 21, Android SDK platform 36, NDK 28.2.13676358, CMake 3.22.1, and the pinned Gradle Wrapper. Set `ANDROID_HOME` to the SDK directory.

```sh
scripts/build.sh --clean --install
```

The build script assembles the debug APK, runs unit tests and lint, and replays generated fixtures. Omit `--clean` for an incremental build or `--install` to skip ADB. When more than one device is connected, set `ANDROID_SERIAL` to the serial shown by `adb devices`.

Use `scripts/build.sh --handset --install` to install the standalone **Shutterweave Handset Test** alongside a release-signed copy. It has the same capture workflows. **Run handset test** saves two 60-second Long Exposure runs, a Night HDR trial, a 60-second Light Trails run, a stop-and-reopen check, exposure reports, and the available photos in one ZIP.

To prepare a local signed release, also install Android Build-Tools 36.0.0. Set `JAVA_HOME` to JDK 21 and use an existing release key. Provide the key password and store password through your environment or secret manager.

```sh
export SHUTTERWEAVE_KEYSTORE=/path/to/release.p12
export SHUTTERWEAVE_KEY_ALIAS=release
# Export SHUTTERWEAVE_STORE_PASSWORD and SHUTTERWEAVE_KEY_PASSWORD with your secret manager.
tools/release.sh
```

The script verifies the signed APK and Android App Bundle and writes them and their checksums to `app/build/outputs/shutterweave-release/`. For a Huawei install use the APK. See the [Android signing reference](https://developer.android.com/build/building-cmdline#sign_cmdline) for the APK and AAB formats.

CI releases use the same key through repository secrets: `SHUTTERWEAVE_KEYSTORE_BASE64`, `SHUTTERWEAVE_KEYSTORE_PASSWORD`, `SHUTTERWEAVE_KEY_ALIAS` and `SHUTTERWEAVE_KEY_PASSWORD`. The release workflow fails before building when they are absent rather than publishing an unusable debug-signed artifact.

To test an installed emulator, run `tools/smoke-emulator.py emulator-PORT` with the serial from `adb devices`. It exercises capture, early stop, SDR save, and reopening. Add `--endurance` for two 60-second runs. Run the independent report and imaging tool tests with `python3 -m unittest discover -s tools -p 'test_*.py'`.

Launch Shutterweave and grant Camera access. Tap the preview to focus and meter. Choose a mode and window, then open its capture screen. Press **Start capture**, **Stop capture** if you want a partial shot, and **Save SDR JPEG** when its result appears. Look in `Pictures/Shutterweave` or tap **View saved photo**.

Use **Diagnostics and experimental trials** for camera inventory, stream tests and codec controls. Follow the [handset runbook](docs/handset-runbook.md), then package measured results using the [acceptance instructions](docs/acceptance-records.md). See the [validation record](docs/validation-record.md) for passed checks and pending physical tests.

For a retained YUV diagnostic sample, read its `layout.json` and replay it on the host with explicitly selected geometry and an assumed BT.601 range:

```sh
./gradlew :core:replaySample --args='sample.zip 160 120 0 0 LIMITED output.ppm'
```

Replace the dimensions and crop origin with the sample's values. This diagnostic view is not a calibrated color or exposure result.

The diagnostic trials use an assumed BT.601 limited-range transform and label integration unverified. To test an average or trails trial, choose the mode on the launcher and open the capture trial. The separate diagnostics processor can compare the no-copy and owned-copy paths. These trials do not qualify a mode.

The optional host Ultra HDR smoke test requires CMake, Python, and libjpeg-turbo's `cjpeg`/`djpeg`. Check out libultrahdr v2.0.2 at the revision in the script, then run `tools/ultrahdr-smoke.sh /path/to/libultrahdr /path/to/output-dir`. Use it before running viewer tests on the actual app output.

The processed HDR ladder trial is also experimental: enable manual exposure, select the HDR checkbox and YUV exposure ladder, and run. It uses reported settings and an assumed processed transfer, and may reject the sequence if it cannot register the brackets. It does not qualify HDR or verify physical shutter duration.

A retained RAW16 sample can be replayed using explicit, independently verified assumptions:

```sh
./gradlew :core:replayRawSample --args='sample.zip 160 120 0 0 RGGB 0.01 1.0 64 1023 LE output.pfm'
```

Replace every geometry, CFA, exposure, gain, dark level, white level, and byte-order value with the sample's validated values. The command emits a linear PFM and a validity mask; it does not qualify the calibration.

The APK packages pinned libultrahdr and libjpeg-turbo builds for arm64-v8a, armeabi-v7a, x86, and x86_64. See [third-party build notes](third_party/libultrahdr/README.md) and the bundled notices. This software is based in part on the work of the Independent JPEG Group. Ultra HDR remains experimental until independent file and display tests pass.

Diagnostics can compare the documented baseline stream size with larger advertised sizes, run a manual or AE-compensation ladder, and compare sequential and bounded burst exposure switches. Select a repeating ladder to measure switching while a real repeating request is active. Use **Fast drain only** for a no-pixel-copy delivery baseline; disable it to collect center-half patch summaries (and a nine-region grid for up to 256 ladder frames), retain a single matched sample, or run an experimental processor. Cover the lens and repeat at the relevant exposure and gain to collect dark samples. Compare the paired reports with `tools/analyze-ladder.py light.json dark.json`. The moving-light witness form records independently measured blur, speed, uncertainty and predicted first-row gap in the report. Debug loss and slow-consumer switches deliberately inject failures and do not represent camera behavior.

## License

Shutterweave's own code is released under the [Unlicense](LICENSE). The Android app bundles libultrahdr, libjpeg-turbo and image-io components, which keep their own licenses. Their notices ship inside the APK under `assets/notices/`.
