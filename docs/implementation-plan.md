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

Render a 2×2-binned output by default and treat full resolution as a later option. The [imaging plan](imaging-pipeline.md) budgets memory and throughput from the handset's inventory, because a 40–50 MP RAW16 frame is about four times the size of the 12 MP frame the first estimates assumed.

Keep the standard Camera2 path as the default. The optional Huawei adapter is an isolated request and output configuration extension. Its prerequisites come from the device profile. Huawei's stock Pro mode and advertised camera characteristics provide leads for experiments, with actual pixels and timing deciding supported settings. Document the license and notices for dependencies before integrating them. Use published algorithms and independently written implementations to preserve the repository's Unlicense; evaluate separately licensed dependencies such as libultrahdr on their own terms.

## Build sequence and exit criteria

| Milestone | Work | Exit criteria |
| --- | --- | --- |
| 0. Installable probe | Scaffold Gradle, add permission handling and Camera2 inventory, and export a local report. | Clean debug build, lint, and unit tests. APK installs on the Huawei, and the report records its model, camera IDs, formats, and manual-control capabilities. Emulator verifies launch and permission flows. |
| 1. Validate capture | Run the [device protocol](device-validation.md) with standard repeating and single requests, beginning with a short gate of three single exposures and ten stream frames judged against a moving temporal reference. Capture light and dark samples. Compare measured exposure, timing gaps and thermal behavior. Explore the Huawei adapter only if it could change which mode is viable. | A profile in which every mode carries a per-mode status (RAW validated, RAW cadence validated, processed, or unsupported) defined in the [device protocol](device-validation.md), each status backed by a recorded measurement, with at least one repeatable capture path on the handset and a documented reason for every deferred mode. Every stop, recovery, and backpressure test has a recorded pass or fail. |
| 2. Reference pipeline | Use recorded sequences from the handset on a computer to build calibration, weighted stacks, bracket merge and the two creative render modes. | Deterministic tests pass on synthetic cases. On a real bracket, the measured exposure ratios agree with the requested ones within 0.1 EV, at least 95% of the pixels clipped in the long-only stack are recovered within 0.15 EV of the short frame, shadow noise falls by at least the square root of the exposure ratio, and a moving target leaves no double edges. Otherwise the run names the missing camera behavior. Save reference parameters and representative artifacts outside Git unless suitable for public release. |
| 3. On-device capture and merge | Connect the production camera path to a bounded processor. Add metering, mode controls, total exposure readout, progress, and clean stop conditions. Save SDR JPEG first. | A complete 60-second run on the Huawei with recorded accepted exposure, dropped frames and timing. Peak resident memory stays within the budget computed from the handset's inventory with 25% headroom, per-frame processing takes at most 70% of the frame interval, five consecutive runs finish without a low-memory kill, and a stop or interruption leaves the camera ready for the next shot within the bound the probe measured. |
| 4. HDR delivery | Add Ultra HDR gain-map encoding and compare actual output on SDR and compatible HDR displays. | A known-good Ultra HDR file opens on the Huawei in some viewer before encoder work begins. For a real bracketed scene, an independent reconstruction at 2×, 4×, and 8× display boost matches the intended renditions, the SDR base decodes identically in a second decoder, and the metadata read back from the file matches the intent. The same JPEG opens as SDR in the Huawei gallery and shows gain-map reconstruction in a compatible HDR viewer, or the report records that the handset has none. |
| 5. Device portability | Re-run the protocol and normal capture flow on at least one other Android phone when available. Fill gaps in support states and preview/session fallback. | The standard adapter selects the tested configuration without a vendor override. Record capture and export differences and publish a compatibility entry for each validated handset. |

Start with milestones 0 and 1. If manually controlled RAW works, use it for Night HDR. If verified manual control works only with processed frames, require a useful, stable response before enabling processed brackets, and document the lost shadow detail. If exposure levels cannot be reproduced, prioritize Long Exposure and Light Trails as permitted by cadence. If exposures are honored but the stream carries long dead time, Light Trails depends on gap handling, which is a later experiment. Treat true minute-long single shots as a research option.

### Earliest experiment that could invalidate each milestone

| Milestone | Experiment | Result that changes the plan |
| --- | --- | --- |
| 0. Installable probe | Install the APK on the Huawei with USB debugging. | No install path exists, so nothing else can be measured on this handset. |
| 1. Validate capture | Before the full ladder, three single exposures and ten stream frames with a moving temporal reference. | No standard RAW: Night HDR depends on the Huawei adapter or on processed brackets, so raise the adapter experiment's priority. Exposure stops near 1/15 second, the slowest frame rate the auto-exposure ranges must include: frames become read-noise limited in dark scenes, so narrow the scope to lit scenes. Stream dead time exceeds 2 ms: trails will break, so plan for gap handling or drop the continuous-trail claim. |
| 2. Reference pipeline | Run one real RAW burst from the handset through the pipeline. | The flat field shows hidden noise reduction or unstable black levels: drop noise-model weighting and treat the RAW as processed. |
| 3. On-device capture and merge | Process recorded frames on the phone at the intended resolution before writing the production path. | Per-frame time exceeds the frame interval: lower the output resolution, tile, or move to the GPU. Peak memory exceeds the budget: shrink the queue and accumulators. |
| 4. HDR delivery | Open a known-good Ultra HDR file on the Huawei. | No viewer shows the HDR rendition: validate reconstruction off-device and defer on-device HDR display. |
| 5. Device portability | Repeat the short gate on a second phone when one is available. | Results differ: keep vendor-specific profiles and the standard adapter's selection logic. |

### Deferred until the handset supplies evidence

- The Huawei adapter, until the standard path's measured ceilings show which mode it could rescue.
- Ultra HDR display on the handset, until a viewer exists there; encoding and off-device verification proceed regardless.
- A full-resolution output, until the binned output's throughput and memory are measured on the phone.
- GPU acceleration, until profiling shows the CPU path missing the frame interval.
- An intermediate Night HDR bracket, until the measured usable ranges of the short and long brackets show a gap.
- Dark and endurance passes, until the light ladder shows that exposures are honored at all.

## Release criteria on the Huawei

- Capture at least a steady city scene with bright signage, a dark stationary scene, and moving car lights or water. Compare against a short frame, a long frame, the unbracketed stack, and Huawei stock modes where applicable.
- For an HDR-capable profile, the final output retains a highlight clipped in the long-only stack, with at least 95% of the clipped pixels recovered within 0.15 EV of the short frame, and improves measurable shadow noise relative to the short frame at matched rendering by at least the square root of the exposure ratio. Inspect registration, color, moving subjects, hot pixels, and transition artifacts at full size.
- For creative modes, verify that trails remain continuous at the intended subject speed, with breaks no longer than two pixels, and that Long Exposure retains appropriate brightness, with static regions within 0.2 EV of a single frame. Record the timing and use a reproducible moving-light scene when comparing capture strategies.
- Test permission denial and revocation, backgrounding, repeated runs, low storage, high temperature, capture failure and stop during a long frame, recording a pass or fail against a time bound for each. The app should give an actionable status and recover cleanly once the camera is available again.
- Keep the first release offline and foreground-only. Keep the display awake during capture, release resources when leaving, and export diagnostic images or reports only with a user action.

## Later work

Add calibrated color and an editable scene-linear master after validating the RAW path. Evaluate a float TIFF reference before investing in a float DNG writer and reader interoperability. Evaluate separate sky and ground alignment only after testing real star fields. Multi-camera work starts with an isolated distant-scene experiment to measure field-of-view overlap, synchronization, exposure control and registration before any fusion enters the app.
