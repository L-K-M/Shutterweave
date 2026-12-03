# Implementation plan

## Product scope

Build a foreground, tripod-first Android camera that captures a user-selected interval of up to 60 seconds and produces a photograph on the device. Optimize for the owner's HarmonyOS 4 Huawei first. Keep capture, image processing, and export independent so other Android devices use the same app with their own measured limits.

The first release aims to offer three modes:

| Mode | User result | Required camera behavior |
| --- | --- | --- |
| Night HDR | One photo with detail in both lit signs and dark surroundings | At least two reproducible exposure levels. Prefer RAW, with processed HDR conditional on measured response. |
| Long Exposure | Smooth motion from water, clouds, or traffic | Repeated frames with measured timing. Show actual light-collection time. |
| Light Trails | Bright moving lights drawn across a stable scene | A stream with enough temporal coverage to avoid visible breaks in the target scene. |

Use one rear camera per shot. The baseline target is the rear wide camera. Optional lens selection can follow per-lens validation. Star-specific alignment, handheld motion compensation, multi-camera fusion, and native HarmonyOS NEXT are later projects. An editable merged RAW master is a later deliverable. A minute is a total capture target and may contain tens or hundreds of short frames.

## Architecture

| Component | Responsibility |
| --- | --- |
| Android UI | Preview, mode and duration controls, focus and metering, progress, stop/save, output preview, and a diagnostics entry point. |
| Camera2 capture | Discover camera and output combinations, own device/session lifecycle, submit metering and capture requests, match images to results, and expose measurements to a capture planner. |
| Device profile | Key verified settings by model, firmware fingerprint, camera ID, stream configuration, format and size. Store provenance, measured exposure levels, timing, response confidence, and the supported modes. |
| Imaging core | Decode or unpack frames, apply calibration, align, accumulate, merge, and render. Start with a deterministic CPU reference and use a portable C++ core for the on-device hot path when profiling warrants it. |
| Export | Write SDR JPEG and, once validated, Ultra HDR JPEG. Publish finished files via MediaStore and keep diagnostic exports separate. |

Start with Kotlin, Gradle Wrapper and Android API 29 as the provisional minimum. Confirm the actual handset ABI and API before locking the toolchain. Use locally available JDK and Android SDK versions that match the chosen Android Gradle Plugin, then pin the working versions in the repository. Keep the app and probe entry points thin and share the Camera2 module. A debug diagnostics screen is sufficient unless a separate probe APK makes testing easier.

Keep the standard Camera2 path as the default. The optional Huawei adapter is an isolated request and output configuration extension. Its prerequisites come from the device profile. Huawei's stock Pro mode and advertised camera characteristics provide leads for experiments, with actual pixels and timing deciding supported settings. Document the license and notices for dependencies before integrating them. Use published algorithms and independently written implementations to preserve the repository's Unlicense; evaluate separately licensed dependencies such as libultrahdr on their own terms.

## Build sequence and exit criteria

| Milestone | Work | Exit criteria |
| --- | --- | --- |
| 0. Installable probe | Scaffold Gradle, add permission handling and Camera2 inventory, and export a local report. | Clean debug build, lint, and unit tests. APK installs on the Huawei, with any settings needed to allow it recorded. The report records its model, reported API level, camera IDs, hardware level, capabilities, available request and result keys, formats, and manual-control capabilities, and states whether `adb shell dumpsys media.camera` agrees with what Camera2 reports. Emulator verifies launch and permission flows. |
| 1. Validate capture | Run the [device protocol](device-validation.md) with standard repeating and single requests. Capture light and dark samples. Compare measured exposure, timing gaps and thermal behavior. Explore the Huawei adapter only if it could change which mode is viable. | A validated profile with an explicit RAW, processed or unsupported status per mode, each backed by pixel and timing-target evidence rather than result metadata. A supported Night HDR status needs two exposure levels at least 2 stops apart (a starting value), whose pixel ratios meet the probe threshold and whose settle count is known. A supported Long Exposure or Light Trails status needs a configuration whose gaps, measured with a moving light, are short enough to avoid visible breaks at the target subject speed. At least one repeatable capture path on the handset, and a documented reason and deciding measurement for every deferred mode. |
| 2. Reference pipeline | Use recorded sequences on a computer to build calibration, weighted stacks, bracket merge and the two creative render modes. | Deterministic tests pass on synthetic cases with stated tolerances, including a bracket whose actual ratio differs from the request. Real data yields an HDR preview that keeps a highlight the equal-time long-only stack clips and has lower shadow noise than the equal-time short-only stack, or identifies which missing camera behavior blocks it. Save reference parameters and representative artifacts outside Git unless suitable for public release. |
| 3. On-device capture and merge | Connect the production camera path to a bounded processor. Add metering, mode controls, total exposure readout, progress, and clean stop conditions. Save SDR JPEG first. | A complete 60-second run on the Huawei with recorded accepted exposure, dropped frames and timing. Accepted integration time and the worst gap meet limits declared for the mode before the run; a run below them is partial, not complete. Ten consecutive runs stay below a memory budget fixed before the runs, starting at half of `availMem` measured with the camera open, with no low-memory kill or ANR. Every started frame is accounted for, and a stop or interruption leaves the camera reopenable within the measured bound. |
| 4. HDR delivery | Add Ultra HDR gain-map encoding and compare actual output on SDR and compatible HDR displays. | A real bracketed scene retains dark and bright details. The SDR base passes its own checks, such as sign texture without fully clipped areas and no banding or halos, before any gain map is considered. A checker written independently of the encoder reconstructs HDR at 1×, 2× and the target headroom within tolerance of the intended rendition, and the map boosts highlights rather than the whole frame. The same JPEG opens as SDR in the Huawei gallery and shows HDR in a compatible HDR viewer, in a session where a known-good positive control shows HDR and a stripped negative control does not. If row 7 below shows that the gallery mishandles valid Ultra HDR files, the milestone passes with plain SDR JPEG as the default and Ultra HDR as a validated option. |
| 5. Device portability | Re-run the protocol and normal capture flow on at least one other Android phone when available. Fill gaps in support states and preview/session fallback. | The standard adapter selects the tested configuration without a vendor override. Record capture and export differences and publish a compatibility entry for each validated handset. |

Start with milestones 0 and 1. If manually controlled RAW works, use it for Night HDR. Do not gate the attempt on advertised capabilities alone: Camera2 does not guarantee manual control without `MANUAL_SENSOR`, but it does not forbid it either, so attempt it and let pixels decide. If manual exposure does not hold, test exposure-compensation brackets under AE lock before dropping Night HDR. Camera2 documents that compensation changes still take effect while AE is locked ([CONTROL_AE_LOCK](https://developer.android.com/reference/android/hardware/camera2/CaptureRequest#CONTROL_AE_LOCK)), and `LIMITED` devices that support compensation must cover at least ±2 EV ([CONTROL_AE_COMPENSATION_RANGE](https://developer.android.com/reference/android/hardware/camera2/CameraCharacteristics#CONTROL_AE_COMPENSATION_RANGE)). Measure the resulting exposure from pixels as for manual brackets, because AE may change sensitivity instead of exposure time. If verified manual control works only with processed frames, require a useful, stable response before enabling processed brackets, and document the lost shadow detail. If exposure levels cannot be reproduced, prioritize Long Exposure and Light Trails as permitted by cadence. Treat true minute-long single shots as a research option.

### Earliest falsifying experiments

Each row is the cheapest handset experiment that can invalidate a milestone or settle a question only the phone can answer. Run them in this order, except row 7, which needs no camera code and can run during milestone 0. Row 1 needs only a minimal APK.

| # | Milestone | Question | Smallest decisive experiment | Measure | Outcome and plan change |
| --- | --- | --- | --- | --- | --- |
| 1 | 0 | Does the phone install APKs and expose usable Camera2 metadata? | `adb install` a minimal APK. Run `adb shell getprop` for the SDK level, model, build and board platform, and `adb shell dumpsys media.camera`. | Install result and required settings; API level; per camera: hardware level, capabilities, RAW streams, exposure range, request and result keys. | An install failure is first a deployment problem: read the error and check the install settings. Only if the phone turns out to run HarmonyOS NEXT, which cannot install APKs, is Camera2 unavailable and a native HarmonyOS track needed. No dump means the probe inventory is the only source. API 31 or later adds maximum-resolution modes to the inventory. |
| 2 | 1 | Does manual exposure collect the requested light? | One RAW ladder segment at M/8, M/4, M/2 and M for the advertised maximum exposure M, as single captures and as a repeating request, with dark pairs and a moving timing light. | Pixel ratio per step, trail length and breaks, photon-transfer slope. | Pass enables the RAW Night HDR path. A plateau sets the real ceiling, and longer captures become stacks. Once a mode switch and the light source are ruled out, correct ratios with broken trails or a changed slope mean the HAL synthesizes the exposure, so treat it as a stack. No RAW stream moves the plan to YUV and row 4. |
| 3 | 1 | Does per-frame control hold? | A 20-frame burst alternating two exposures 2 stops apart on an unsaturated patch well above black, then blocks of each. | Settle count from pixels and from metadata. | Zero allows interleaved brackets. A count of k means blocks with k discards. No change within a session means one exposure per session, or AE-lock compensation brackets. |
| 4 | 1 | Is the processed YUV response global? | Same patches at fixed settings, with and without a bright light elsewhere in the frame. | Patch change against frame-to-frame noise. | A scene-dependent response rules out processed Night HDR. YUV then serves only the creative modes. |
| 5 | 1, 3 | Can a long frame be stopped? | Stop at 10%, 50% and 90% of 4 s and 10 s frames, once draining and once with `abortCaptures()`. | Time to `onReady` or `onClosed`, and to the next capture. | If abort interrupts the exposure, raise the 30 s cap only after the stop tests pass. If it does not, the stop latency the UI promises caps the frame length and the number of long requests in flight. |
| 6 | 3 | Can the phone process frames at the needed cadence within the memory budget? | 60 s repeating capture at the chosen RAW size, copying each frame into native memory and updating two accumulators. | Processing time per frame, peak PSS, Java heap, drops, thermal status. | Too slow means a binned mode, a lower cadence or a GPU path. Over budget means tiles or a binned mode. |
| 7 | 4 | Do the Huawei gallery and sharing path handle Ultra HDR? | Open a known-good Ultra HDR file and the same file with its gain map removed, then share both through the intended apps. | Display, errors, and whether the gain map survives export. | If valid files are mishandled, plain SDR JPEG becomes the default and Ultra HDR an option. |
| 8 | 3 | Does a 60 s capture survive thermal and power management? | Three consecutive 60 s runs in the foreground with the screen on, logging thermal status and kills. | Thermal status, frame-interval drift, process or camera kills. | Throttling means longer frames or a lower cadence. Kills mean more frequent checkpoints and a shorter default duration. |

### Deferred until the phone supplies evidence

- Huawei vendor adapter: only after row 2 measures the standard ceiling, and only if a vendor mode would change which mode is viable.
- Processed YUV response modeling: only if no RAW path qualifies, and only after row 4 passes.
- Ultra HDR encoder integration: after row 7.
- GPU path: after row 6 shows the native CPU path misses the frame interval.
- Lens shading and color calibration: after flat-field and color-target captures in the chosen RAW mode.
- Maximum-resolution capture, other lenses, and trail interpolation: after the main-camera profile and real captures show a need.

## Release criteria on the Huawei

- Capture at least a steady city scene with bright signage, a dark stationary scene, and moving car lights or water. Compare against a short frame, a long frame, the unbracketed stack, and Huawei stock modes where applicable.
- For an HDR-capable profile, the final output retains a highlight clipped in the long-only stack and improves measurable shadow noise relative to the short frame at matched rendering. Inspect registration, color, moving subjects, hot pixels, and transition artifacts at full size.
- For creative modes, verify that trails remain visually continuous at the intended subject speed and that Long Exposure retains appropriate brightness. Record the timing and use a reproducible moving-light scene when comparing capture strategies.
- Test permission denial and revocation, backgrounding, repeated runs, low storage, high temperature, capture failure and stop during a long frame. The app should give an actionable status and recover cleanly once the camera is available again.
- Keep the first release offline and foreground-only. Keep the display awake during capture, release resources when leaving, and export diagnostic images or reports only with a user action.

## Later work

Add calibrated color and an editable scene-linear master after validating the RAW path. Evaluate a float TIFF reference before investing in a float DNG writer and reader interoperability. Evaluate separate sky and ground alignment only after testing real star fields. Multi-camera work starts with an isolated distant-scene experiment to measure field-of-view overlap, synchronization, exposure control and registration before any fusion enters the app.
