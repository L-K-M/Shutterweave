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

Keep the standard Camera2 path as the default. A LIMITED device without MANUAL_SENSOR guarantees neither manual exposure nor reported exposure, so the standard path is validated like any adapter and capability flags are never used as gates. The optional Huawei adapter is an isolated request and output configuration extension. Its prerequisites come from the device profile. Huawei's stock Pro mode and advertised camera characteristics provide leads for experiments, with actual pixels and timing deciding supported settings. Document the license and notices for dependencies before integrating them. Use published algorithms and independently written implementations to preserve the repository's Unlicense; evaluate separately licensed dependencies such as libultrahdr on their own terms.

## Build sequence and exit criteria

| Milestone | Work | Exit criteria |
| --- | --- | --- |
| 0. Installable probe | Scaffold Gradle, add permission handling and Camera2 inventory, and export a local report. | Clean debug build, lint, and unit tests. APK installs on the Huawei, and the report records its model, camera IDs, formats, and manual-control capabilities. Emulator verifies launch and permission flows. A reference Ultra HDR JPEG and its plain base have been viewed in the stock Gallery and the result recorded. |
| 1. Validate capture | Run the [device protocol](device-validation.md) with standard repeating and single requests. Capture light and dark samples. Compare measured exposure, timing gaps and thermal behavior. Explore the Huawei adapter only if it could change which mode is viable. | A validated profile with an explicit RAW, processed or unsupported status per mode. For each candidate stream configuration: the pixel-inferred exposure ladder for single and repeating requests, settle frames after a change, median and worst gaps, stop latency, whether a full queue stalls or drops, and the reopen delay. The accumulate benchmark at each candidate size with consumed frames, drops, milliseconds per frame and peak memory. A documented reason for every deferred mode. |
| 2. Reference pipeline | Use recorded sequences on a computer to build calibration, weighted stacks, bracket merge and the two creative render modes. | Deterministic tests pass on synthetic cases. On a recorded handset sequence the merge recovers a highlight patch clipped in the long-only stack to within 10% of the short-frame value, lowers shadow noise to at most 0.8× a single long frame with at least four long frames merged, and shows no ghosting outside the motion-mask border, or the shortfall is attributed to a named camera behavior. Save reference parameters and representative artifacts outside Git unless suitable for public release. |
| 3. On-device capture and merge | Connect the production camera path to a bounded processor. Add metering, mode controls, total exposure readout, progress, and clean stop conditions. Save SDR JPEG first. | A complete 60-second run on the Huawei with recorded accepted exposure, dropped frames and timing. Ten consecutive 60-second runs without a low-memory kill or thermal shutdown, with peak memory under the budget recorded in the profile from milestone 1 (about 0.5 GB for a binned two-bracket capture at 12.5 MP, 1.9 GB at 50 MP), and stop latency within the budget measured in milestone 1. |
| 4. HDR delivery | Add Ultra HDR gain-map encoding and compare actual output on SDR and compatible HDR displays. | Three independent results: the SDR JPEG is approved on the handset; the gain map reconstructs the intended HDR rendition at display boosts 1, 2, 4 and 8, with the metadata read back from the file; and a viewer the owner uses shows an HDR difference on a real bracketed scene. If no viewer applies the gain map, the release ships the SDR JPEG with the linear result as the HDR master and Ultra HDR stays deferred. |
| 5. Device portability | Re-run the protocol and normal capture flow on at least one other Android phone when available. Fill gaps in support states and preview/session fallback. | The standard adapter selects the tested configuration without a vendor override. Record capture and export differences and publish a compatibility entry for each validated handset. |

Start with milestones 0 and 1. If manually controlled RAW works, use it for Night HDR. If verified manual control works only with processed frames, require a useful, stable response before enabling processed brackets, and document the lost shadow detail. If exposure levels cannot be reproduced, prioritize Long Exposure and Light Trails as permitted by cadence. Treat true minute-long single shots as a research option. If AE-off exposure is ignored on the standard path, every mode depends on the adapter or on auto-exposure capture, and the adapter stops being optional. If the repeating stream honors less exposure than a single capture, the planner takes shadow frames as single captures and keeps the stream only where cadence matters.

## Earliest experiment that can invalidate each milestone

Run these in order. Each takes minutes on the handset and can end or redirect a milestone before its main work starts.

| Milestone | Smallest decisive experiment | Measure | Outcome and change to the plan |
| --- | --- | --- | --- |
| 0, install | Install the debug APK and open the first rear camera ID. | The APK installs and a session configures. | No install or no camera: resolve signing, Pure mode or the OS version before anything else. |
| 4, viewer | View a reference Ultra HDR JPEG and its plain base in the stock Gallery at maximum brightness. | A visible difference in the highlights. | No difference: defer Ultra HDR encoding and ship SDR plus a linear master. |
| 1, manual exposure | One AE-off request at 10 ms and one at 1 s on the rear wide camera with YUV output. | Ratio of black-subtracted pixel means. | Near 100 within 15%: the manual path works. Near 1: AE off is ignored, the adapter becomes required, and auto-exposure capture is the only standard fallback. |
| 1, stream cap | A repeating request at 1 s for ten frames. | Pixel-inferred exposure and timestamp deltas. | At least 0.85 s with intervals at most 1.2 s: streaming serves all modes. About 0.3 to 0.5 s: shadows come from single captures or the adapter, because such frames are 1.3 to 1.7 times noisier in city-sky shadows than 1 s frames. |
| 1, trails | Timestamp deltas minus exposure at the planned stream, then a moving light. | Worst gap in ms and in pixels at the output scale. | A car at 50 km/h seen from 30 m moves about 1600 px/s across a 4000 px frame, so each millisecond of dead time is a 1.6 px break. A gap above 2 ms leaves breaks wider than 3 px and limits Light Trails to slow subjects or interpolation. |
| 1, per-frame control | A burst alternating 10 ms and 1 s, eight requests. | Whether pixel-inferred exposures alternate within 15%. | Alternates: interleaved brackets are allowed. Not: blocks only, discarding SYNC_MAX_LATENCY frames after each switch, about 17% of a 60 s window at 1 s frames with two switches. |
| 1, RAW | Read the RAW_SENSOR output sizes in each pixel mode and capture one frame. | Sizes, and whether a frame arrives. | No standard RAW on the rear wide camera: RAW depends on the adapter, and the YUV fallback carries its 8-bit limits. |
| 1, throughput | Stream each candidate size into a trivial accumulator for 60 s. | Consumed and dropped frames, milliseconds per frame, peak memory. | A size that drops frames or exceeds the budget is excluded; full resolution becomes a daytime option and the binned size is the default. |
| 2, merge | One recorded handset sequence through the reference merge. | Highlight, shadow and motion metrics. | A failure on real data, such as drift, hot pixels or black clipping, is diagnosed before any on-device merge is built. |
| 3, endurance | Ten consecutive 60-second runs. | Kills, thermal status, peak memory, stop latency. | A kill or shutdown lowers resolution or frame rate, or adds checkpointing, before features are added. |

Defer until the handset answers: Ultra HDR encoding until the viewer check, full-resolution output until the size benchmark, GPU acceleration until the throughput benchmark, the Huawei adapter until the standard-path results, and the editable master, float TIFF and multi-camera work until the RAW path is validated.

## Release criteria on the Huawei

- Capture at least a steady city scene with bright signage, a dark stationary scene, and moving car lights or water. Compare against a short frame, a long frame, the unbracketed stack, and Huawei stock modes where applicable.
- For an HDR-capable profile, the final output recovers a highlight clipped in the long-only stack to within 10% of the short-frame value, and lowers the standard deviation in a dark patch to at least five times below the short frame's while staying within 20% of the long-only stack's deviation and 5% of its mean, all at matched rendering. Inspect registration, color, moving subjects, hot pixels, and transition artifacts at full size.
- For creative modes, state the subject speed in pixels per second at the output scale (a car at 50 km/h from 30 m is about 1600 px/s across a 4000 px frame) and require the longest visible break in a trail to be at most 2 px for subjects up to 30 px/s and no longer than the trail's own width for faster subjects; otherwise record the mode as gapped. A Long Exposure result keeps the mean linear brightness of the static scene within 0.3 EV of a single normalized frame, with the noise in a flat patch at most 1.2 divided by the square root of the accepted frame count of a single frame. Record the timing and use a reproducible moving-light scene when comparing capture strategies.
- Test permission denial and revocation, backgrounding, repeated runs, low storage, high temperature, capture failure and stop during a long frame. The app should give an actionable status and recover cleanly once the camera is available again. Pass means the camera is idle within 2 s plus one frame interval of a stop, the next capture starts within 3 s, and a partial result is saved; anything slower becomes the device's recorded recovery budget.
- Keep the first release offline and foreground-only. Keep the display awake during capture, release resources when leaving, and export diagnostic images or reports only with a user action.

## Later work

Add calibrated color and an editable scene-linear master after validating the RAW path. Evaluate a float TIFF reference before investing in a float DNG writer and reader interoperability. Evaluate separate sky and ground alignment only after testing real star fields. Multi-camera work starts with an isolated distant-scene experiment to measure field-of-view overlap, synchronization, exposure control and registration before any fusion enters the app.
