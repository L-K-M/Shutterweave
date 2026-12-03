# Implementation plan

## Product scope

Build a foreground, tripod-first Android camera that captures a user-selected interval of up to 60 seconds and produces a photograph on the device. Optimize for the owner's HarmonyOS 4 Huawei first. Keep capture, image processing, and export independent so other Android devices use the same app with their own measured limits.

The first release aims to offer three modes:

| Mode | User result | Required camera behavior |
| --- | --- | --- |
| Night HDR | One photo with detail in both lit signs and dark surroundings | At least two reproducible, pixel-verified exposure levels. Prefer RAW, with processed HDR conditional on measured response. |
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

Start with Kotlin, Gradle Wrapper and Android API 29 as the provisional minimum. API 29 is the floor because the public vendor-key constructors (`CaptureRequest.Key(String, Class)` and equivalents) were added in API 29. HarmonyOS 4.x is expected to report API 31; confirm the actual handset ABI and API before locking the toolchain. Below API 34 there is no platform `Gainmap` decode and below API 35 no ISO 21496-1 Bitmap encode/decode, so on the first handset Ultra HDR encoding *and* on-device verification must go through pinned libultrahdr (see [imaging pipeline](imaging-pipeline.md)). Use locally available JDK and Android SDK versions that match the chosen Android Gradle Plugin, then pin the working versions in the repository. Keep the app and probe entry points thin and share the Camera2 module. A debug diagnostics screen is sufficient unless a separate probe APK makes testing easier.

Keep the standard Camera2 path as the default. The optional Huawei adapter is an isolated request and output configuration extension. Its prerequisites come from the device profile. Huawei's stock Pro mode and advertised camera characteristics provide leads for experiments, with actual pixels and timing deciding supported settings. Document the license and notices for dependencies before integrating them. Use published algorithms and independently written implementations to preserve the repository's Unlicense; evaluate separately licensed dependencies such as libultrahdr on their own terms.

## Build sequence and exit criteria

| Milestone | Work | Exit criteria |
| --- | --- | --- |
| 0. Installable probe | Scaffold Gradle, add permission handling and Camera2 inventory, and export a local report. | Clean debug build, lint, and unit tests. APK installs on the Huawei, and the report records its model, camera IDs, formats, manual-control capabilities, and the hardware level of every camera. Emulator verifies launch and permission flows. Hardware-level gate: if the rear wide is LEGACY, standard Camera2 cannot do RAW or manual exposure at all, so Night HDR waits for the vendor probe or another device; if LIMITED, no exposure beyond 100 ms is API-guaranteed and every longer exposure needs pixel evidence (see [device validation](device-validation.md)). |
| 1. Validate capture | Run the [device protocol](device-validation.md) with standard repeating and single requests. Capture light and dark samples. Compare measured exposure, timing gaps and thermal behavior. Explore the Huawei adapter only if it could change which mode is viable. | A validated profile with an explicit RAW, processed or unsupported status per mode. At least one repeatable capture path on the handset and a documented reason for every deferred mode. |
| 2. Reference pipeline | Use recorded sequences on a computer to build calibration, weighted stacks, bracket merge and the two creative render modes. | Deterministic tests pass on synthetic cases. Real data yields an HDR preview with measurable highlight and shadow improvement, or identifies which missing camera behavior blocks it. Save reference parameters and representative artifacts outside Git unless suitable for public release. |
| 3. On-device capture and merge | Connect the production camera path to a bounded processor. Add metering, mode controls, total exposure readout, progress, and clean stop conditions. Save SDR JPEG first. | A complete 60-second run on the Huawei with recorded accepted exposure, dropped frames and timing. Repeated runs stay within the memory budget measured on the device, and a stop or interruption leaves the camera usable for the next shot. |
| 4. HDR delivery | Add Ultra HDR gain-map encoding and compare actual output on SDR and compatible HDR displays. | A real bracketed scene retains dark and bright details. The same JPEG opens as SDR in the Huawei gallery or another SDR viewer and shows gain-map reconstruction in a compatible HDR viewer. |
| 5. Device portability | Re-run the protocol and normal capture flow on at least one other Android phone when available. Fill gaps in support states and preview/session fallback. | The standard adapter selects the tested configuration without a vendor override. Record capture and export differences and publish a compatibility entry for each validated handset. |

Start with milestones 0 and 1. If manually controlled RAW works, use it for Night HDR. If verified manual control works only with processed frames, require a useful, stable response before enabling processed brackets, and document the lost shadow detail. If exposure levels cannot be reproduced, prioritize Long Exposure and Light Trails as permitted by cadence. Treat true minute-long single shots as a research option; treat single exposures beyond 30 seconds as out of scope for the first release unless the handset proves otherwise, since published stock Pro mode caps at 30 s on many Huawei models (unverified lead) and the probe already caps at 30 s.

Every mode claim must be backed by pixel-inferred evidence and a viewer check, not by metadata agreement alone: a capture can satisfy the request and result metadata while the pixels or cadence tell a different story (see [Camera2 guarantees section](device-validation.md)).

## Release criteria on the Huawei

- Capture at least a steady city scene with bright signage, a dark stationary scene, and moving car lights or water. Compare against a short frame, a long frame, the unbracketed stack, and Huawei stock modes where applicable.
- For an HDR-capable profile, the final output retains a highlight clipped in the long-only stack and improves measurable shadow noise relative to the short frame at matched rendering. Concretely: the merge preserves a preselected highlight edge that the long-only stack loses, and reduces repeat-to-repeat shadow noise by at least 20% versus the matched-budget short-only stack (initial threshold; metrics in [pipeline checks](imaging-pipeline.md#reference-fixtures-and-checks)), with tripod registration shift under 1 px at full size. Inspect registration, color, moving subjects, hot pixels, and transition artifacts at full size.
- For creative modes, trails pass only with no reproducible dark break wider than one output pixel at the declared subject speed, measured on rendered output against timestamp coverage (see [smallest decisive experiments](device-validation.md)); Long Exposure must retain appropriate brightness. Record the timing and use a reproducible moving-light scene when comparing capture strategies.
- Test permission denial and revocation, backgrounding, repeated runs, low storage, high temperature, capture failure and stop during a long frame. The app should give an actionable status and recover cleanly once the camera is available again.
- Keep the first release offline and foreground-only. Keep the display awake during capture, release resources when leaving, and export diagnostic images or reports only with a user action.

## Later work

Add calibrated color and an editable scene-linear master after validating the RAW path. Evaluate a float TIFF reference before investing in a float DNG writer and reader interoperability. Evaluate separate sky and ground alignment only after testing real star fields. Multi-camera work starts with an isolated distant-scene experiment to measure field-of-view overlap, synchronization, exposure control and registration before any fusion enters the app.
