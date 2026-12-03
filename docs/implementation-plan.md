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

| Milestone | Earliest experiment and decision | Exit criteria |
| --- | --- | --- |
| 0. Installable probe | Install the smallest APK, grant permission and open a public rear camera on the Huawei before building capture UI. If install or open fails, settle API, ABI, permissions and camera availability before locking the toolchain. | Clean debug build, lint and unit tests. The Huawei report identifies model, API/ABI, camera IDs, formats and manual capabilities. Emulator verifies launch and permissions only. |
| 1. Validate capture | In the [device protocol](device-validation.md), try one matched still and a short steady sequence, followed by two clearly separated exposures and a timed moving light on each promising configuration. If RAW pairing fails, try a standard processed stream. If exposure or cadence fails, change the profile or defer the affected mode before pursuing a vendor path. | Profile records RAW, processed or unsupported per mode, with identified still and repeating limits, usable samples and repeatable stop/reopen. Claim mode viability only for the tested size and scene limits. |
| 2. Reference pipeline | Replay the smallest recorded chart plus moving-edge sequence on a desktop. Compare the linear result to single-frame and same-budget controls under the same render. If the reference cannot show photographic improvement, defer that mode or simplify the recipe before porting the algorithm. | Synthetic fixtures pass and real artifacts meet the [pipeline checks](imaging-pipeline.md#reference-fixtures-and-checks) for each proposed mode. Document disabled recipes and retain reference parameters and artifacts outside Git unless suitable for public release. |
| 3. On-device capture and merge | Before production UI or acceleration, compare fast drain, owned copies and the smallest real accumulator at candidate capture size on the phone. If memory, cadence or finish latency fails, bound intermediates or choose a lower-cost verified profile and recheck the photo. | Repeated 60-second runs on the Huawei meet recorded memory, finish-latency and mode-specific acceptance limits. Test stop and interruption, check that the next shot succeeds and publish an approved SDR JPEG in the normal capture flow. |
| 4. HDR delivery | Before native codec integration, try a known-good Ultra HDR fixture and its plain base in the Huawei gallery and a compatible HDR viewer. Run a tiny pinned codec encode on the handset ABI before implementing production export. Keep SDR delivery viable if either compatibility test fails. | Approve the linear merge and the SDR base independently. Check gain-map reconstruction at multiple headroom values, confirm real display behavior against the plain control on a compatible path and document the Huawei gallery and share outcomes. Enable Ultra HDR only where the encoding and decoded file pass validation. |
| 5. Device portability | Try the minimal standard adapter probe on a second Android phone before claiming portability. If its tested combination differs, record a separate profile and fallback and rerun the relevant mode checks. | At least one other phone selects a tested configuration without a vendor override. Record capture, SDR export and any optional HDR support in the compatibility entry. |

Defer vendor keys, interleaved brackets, GPU/native processing for capture and larger streams until measurements identify a specific failed gate they could address. Treat the second-phone probe and known-good Ultra HDR viewing test as independent early checks when those devices are available.

Start with milestones 0 and 1. If manually controlled RAW works, use it for Night HDR. If verified manual control works only with processed frames, require a useful, stable response before enabling processed brackets, and document the lost shadow detail. If exposure levels cannot be reproduced, prioritize Long Exposure and Light Trails as permitted by cadence. Treat true minute-long single shots as a research option.

## Release criteria on the Huawei

- Capture at least a steady city scene with bright signage, a dark stationary scene, and moving car lights or water. Compare against a short frame, a long frame, the unbracketed stack, and Huawei stock modes where applicable.
- For an HDR-capable profile, the final output retains a highlight clipped in the long-only stack and improves measurable shadow noise relative to the short frame at matched rendering. Inspect registration, color, moving subjects, hot pixels, and transition artifacts at full size.
- For creative modes, verify that trails remain visually continuous at the intended subject speed and that Long Exposure retains appropriate brightness. Record the timing and use a reproducible moving-light scene when comparing capture strategies.
- Test permission denial and revocation, backgrounding, repeated runs, low storage, high temperature, capture failure and stop during a long frame. The app should give an actionable status and recover cleanly once the camera is available again.
- Keep the first release offline and foreground-only. Keep the display awake during capture, release resources when leaving, and export diagnostic images or reports only with a user action.

## Later work

Add calibrated color and an editable scene-linear master after validating the RAW path. Evaluate a float TIFF reference before investing in a float DNG writer and reader interoperability. Evaluate separate sky and ground alignment only after testing real star fields. Multi-camera work starts with an isolated distant-scene experiment to measure field-of-view overlap, synchronization, exposure control and registration before any fusion enters the app.
