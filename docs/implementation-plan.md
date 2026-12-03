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
| 0. Installable probe | Scaffold Gradle, add permission handling and Camera2 inventory, and export a local report. | Clean debug build, lint, and unit tests. APK installs on the Huawei, and the report records its model, camera IDs, formats, and manual-control capabilities. Emulator verifies launch and permission flows. |
| 1. Validate capture | Run the [device protocol](device-validation.md) with standard repeating and single requests. Capture light and dark samples. Compare measured exposure, timing gaps and thermal behavior. Explore the Huawei adapter only if it could change which mode is viable. | A validated profile with an explicit RAW, processed or unsupported status per mode. For each proposed mode, a reproducible pixel-level exposure or motion result in the exact stream configuration, a measured delivered-frame cadence, and explicit supported/unsupported/deferred state. Run the RAW/manual, stream, backpressure, and stop gates in the [device protocol](device-validation.md) before implementing that mode. |
| 2. Reference pipeline | Use recorded sequences on a computer to build calibration, weighted stacks, bracket merge and the two creative render modes. | Synthetic linear and motion fixtures pass with stated radiance, seam and ghost tolerances. On a real bracketed scene, retain preselected highlight structure clipped in the long-only frame and reduce noise in a stationary shadow patch at matched brightness relative to the short-only frame; inspect full-resolution edges and color. If the phone cannot provide valid brackets, mark HDR blocked at the capture gate rather than treating a preview as pipeline proof. Save reference parameters and representative artifacts outside Git unless suitable for public release. |
| 3. On-device capture and merge | Connect the production camera path to a bounded processor. Add metering, mode controls, total exposure readout, progress, and clean stop conditions. Save SDR JPEG first. | A complete 60-second run on the Huawei with image-paired accepted exposure, delivered-frame intervals, dropped-frame count and visible moving-light coverage. State a device-specific peak memory budget before the run; repeated runs stay below it. Inject stop, backpressure and timeout as specified in the [device protocol](device-validation.md); partial/discard status and next-shot recovery must pass. |
| 4. HDR delivery | Add Ultra HDR gain-map encoding and compare actual output on SDR and compatible HDR displays. | A real bracketed scene passes the independent merge and decoded SDR-base checks in the [imaging protocol](imaging-pipeline.md). The saved JPEG passes independent gain-map reconstruction at SDR and HDR headroom, then is inspected in the Huawei gallery and a confirmed HDR viewer; record viewer limitations rather than claiming HDR success from file parsing. |
| 5. Device portability | Re-run the protocol and normal capture flow on at least one other Android phone when available. Fill gaps in support states and preview/session fallback. | The standard adapter selects the tested configuration without a vendor override. Record capture and export differences and publish a compatibility entry for each validated handset. |

### Earliest invalidating experiment per milestone

| Milestone | Run this before expanding the work | Decision if it fails |
| --- | --- | --- |
| 0. Probe | Install the smallest Camera2 inventory APK and configure one rear-camera RAW or YUV output; capture and pair one image with its result. | Repair device access or stream selection before building UI and processing. |
| 1. Capture | At fixed gain, take a short/long/short ladder in the intended stream and verify distinct unsaturated pixel signal, then a timed moving-light run. | Mark unsupported brackets or cadence-dependent modes explicitly; test a smaller/processed stream only if the evidence warrants it. |
| 2. Pipeline | Process one real static bracket with preselected clipped highlight and noisy shadow patches, plus a moving subject, before optimizing the implementation. | Fix calibration, alignment or motion handling; if source frames lack overlap, return to capture validation. |
| 3. On-device | Run the full-size stream and processor together for a minute while measuring memory, queue depth and accepted coverage; inject stop and backpressure. | Tile, spill, reduce size/cadence or revise the mode rather than treating a saved but incomplete file as success. |
| 4. HDR delivery | Approve the decoded SDR base and HDR render separately, then reconstruct one encoded sample and inspect it on a confirmed HDR viewer. | Defer gain-map integration if the renders fail; fix encoding or record viewer incompatibility if reconstruction/display fails. |
| 5. Portability | Run the milestone 0 and 1 gates on the second phone before copying the first profile. | Keep a separate unsupported or reduced profile; do not add an unverified vendor assumption to the standard path. |

Start with milestones 0 and 1. If manually controlled RAW works, use it for Night HDR. If verified manual control works only with processed frames, require a useful, stable response before enabling processed brackets, and document the lost shadow detail. If exposure levels cannot be reproduced, prioritize Long Exposure and Light Trails as permitted by cadence. Treat true minute-long single shots as a research option.

## Release criteria on the Huawei

- Capture at least a steady city scene with bright signage, a dark stationary scene, and moving car lights or water. Compare against a short frame, a long frame, the unbracketed stack, and Huawei stock modes where applicable.
- For an HDR-capable profile, the final output retains a highlight clipped in the long-only stack and improves measurable shadow noise relative to the short frame at matched rendering. Inspect registration, color, moving subjects, hot pixels, and transition artifacts at full size.
- For creative modes, verify that trails remain visually continuous at the intended subject speed and that Long Exposure retains appropriate brightness. Record the timing and use a reproducible moving-light scene when comparing capture strategies.
- Test permission denial and revocation, backgrounding, repeated runs, low storage, high temperature, capture failure and stop during a long frame. The app should give an actionable status and recover cleanly once the camera is available again.
- Keep the first release offline and foreground-only. Keep the display awake during capture, release resources when leaving, and export diagnostic images or reports only with a user action.

## Later work

Add calibrated color and an editable scene-linear master after validating the RAW path. Evaluate a float TIFF reference before investing in a float DNG writer and reader interoperability. Evaluate separate sky and ground alignment only after testing real star fields. Multi-camera work starts with an isolated distant-scene experiment to measure field-of-view overlap, synchronization, exposure control and registration before any fusion enters the app.
