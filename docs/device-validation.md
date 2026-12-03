# Huawei probe and device validation

The first goal is a report from the owner's HarmonyOS 4 phone. Published Huawei exposure limits, vendor-key behavior, and RAW quality vary by hardware and firmware. Treat the reported stock-camera shutter range, any third-party limit near one second, and any longer vendor mode as hypotheses.

## Inventory and capture

1. Verify APK install and identify model code, reported OS/API, SoC if exposed, build fingerprint and camera ID. Inventory public camera IDs and logical cameras' reported physical IDs. Record manual-sensor and RAW capabilities, exposure and ISO ranges, max frame duration, sync latency, request and result key names, output formats/sizes with minimum frame and stall durations, timestamp source, and focus and stabilization controls. Record availability and actual session-configuration success separately. Select rear wide from facing, focal length and field of view, without assuming a particular numeric ID.
2. Try rear wide standard RAW_SENSOR single-output, then preview plus RAW if the combination works. Repeat with YUV_420_888 as the broadly usable fallback. If a capture output only works without preview, show the last accepted frame or running render during capture. Retain the tested format, size, template and output combination in each result.
3. Match image timestamps to capture result sensor timestamps within the supported time base. Bound the pending maps, record late or missing results, and copy only the needed planes or sample regions into owned buffers before closing each Image. Handle row/pixel strides, crops and Bayer origin. Never assume frames arrive in the same order as callbacks. Save a small set of RAW DNG files when the Android DngCreator accepts the format and metadata. Otherwise retain explicit local sample metadata and the original diagnostic buffer in a documented format, with user opt-in.
4. Run session operations off the UI thread. Scope events and timers to the active session so callbacks from a closed device cannot affect a new run. Use elapsed time for deadlines, with margins scaled to the verified frame duration. On user stop, stop scheduling and drain the current bounded exposure if possible. On hangs, use bounded recovery to close and reopen after the service releases the device. Keep experimental shutter durations capped at 30 seconds and validate cancellation before raising the cap.

## Capture protocol

| Pass | Procedure | Measurements |
| --- | --- | --- |
| Quick scan | Open the main rear camera and take a reference still on each usable format. | Advertised capabilities, configuration failures, metadata, timestamp pairing and sample export. |
| Light ladder | On a tripod use a battery-powered DC source, not a dimmed screen or a mains LED, and a static target with gray and bright patches. Qualify the source first: at a fixed setting, the coefficient of variation of the mean across at least six frames must be at most 5%, otherwise the source or the device is unstable and no step is interpretable. At fixed ISO, lock focus and white balance as supported. Use AE off for manual requests, set zero-shutter lag to false, and request a compatible frame duration. Use exposures that are whole multiples of 10 ms against 100 Hz ripple and of 50 ms to cover both 100 Hz and 120 Hz; the antibanding control has no effect in manual exposure, so record STATISTICS_SCENE_FLICKER from the results. Try increasing exposure on short repeated stills, then on repeating requests; choose steps within the advertised limits. Repeat usable steps enough to measure repeatability. | Requested versus reported versus pixel-inferred exposure, clipping, image arrival time, start-to-start intervals, dropped frames, mode changes, frame-to-frame variation at fixed settings, scene flicker estimate and rolling-shutter skew. |
| Flicker check | Point at a mains-powered lamp or LED signage at the same fixed ISO, six frames each at 8.3 ms, 10 ms, 12.5 ms, 50 ms and 100 ms, and also with the long-bracket and short-bracket exposures planned for Night HDR. | Variation of the mean per exposure. Steps whose variation exceeds the qualified 5% are flicker-sensitive; brackets that mix a sensitive step with an insensitive one will not match in brightness. |
| Auto-exposure baseline | Compare normal AE with Camera2 night scene mode if exposed, on the same dim target. | Reported exposure and cadence as a fallback benchmark. |
| Control changes | Alternate short and long requests in a bounded burst, then repeat in blocks of each exposure. | Whether per-frame control holds, and how many frames to discard after each change. Prefer blocks if switches are delayed or inconsistent. |
| Dark ladder | Cover the lens and repeat representative exposures, retaining at least two short darks at each ISO of interest and multiple darks at long settings. | Measured bias, dark signal growth, hot pixels, clipping at black, fixed pattern and temporal read-noise estimate. |
| Endurance | Run repeated 60-second captures, plus one bounded longer diagnostic run if thermals allow. Record stats at intervals, then run the stop-latency, backpressure and recovery tests below. | Coverage ratio, worst and typical gaps, queue depth, dropped frames, temperatures or thermal status where available, memory, finish time and recovery. |

For RAW, measure a fixed region per CFA plane. Subtract measured or reported black, reject saturated and near-floor samples, and fit a signal-versus-exposure slope across usable reference steps. Use darks taken at similar conditions when correcting dark signal. Report plateaus and discontinuities separately from failed captures. Use paired short dark frames and the standard deviation of their difference divided by √2 as an estimate of temporal noise in DN when read noise dominates. Treat bit depth, CFA and color calibration guesses as provisional. Intensity alone cannot establish an RYYB layout. Use a known color target before relying on the RAW color interpretation.

For YUV, use locked processing where possible and measure empirical response over the usable range. Handle full versus limited range and color metadata explicitly. ISP tone mapping, denoising and black clipping can prevent reliable inference even after an approximate inverse transfer transform. Report uncertain steps as unverified. Require a reproducible difference in pixel signal to qualify an exposure change. Run the ladder in both directions and reject a step whose response depends on direction. On a static scene, correlate the noise residuals of consecutive frames; a correlation above 0.2 as a starting threshold means temporal noise reduction is active and stacking gains less than the square root of the frame count. Record the post-RAW sensitivity boost with the ISO, because YUV brightness follows the product of both while RAW follows the ISO alone. In the darkest region of interest, the per-frame noise must span at least one output code; an 8-bit linear output has only 2.55 codes per 1% of white, so a gamma-encoded output with a verified inverse is preferable to a linear contrast curve for faint shadows.

A starting RAW acceptance threshold is a measured exposure ratio within 15% of the request ratio in an unsaturated region, with enough repeatability to distinguish adjacent settings. Repeatability means the coefficient of variation of pixel-inferred exposure at a fixed setting is at most 5% after discarding settle frames, and adjacent steps differ by at least three times that variation; otherwise the step is unverified, not clamped. Fit within the configured mode and exposure range. Derive separate still and stream ceilings. Record start-to-start interval minus effective exposure as an approximate gap, qualifying it by timestamp and rolling shutter behavior. Check actual moving-light trails before claiming continuous coverage. With a sync latency of N frames, every block switch discards up to N frames: at 1 s frames and two switches that is about 17% of a 60-second window, so the planner carries that cost and prefers few, long blocks.

## Telling a clamp from overhead, settling, flicker and processing

A plateau in pixel signal is not by itself an exposure limit. Read the ladder with this table before recording a ceiling:

| Observation | Interpretation | Consequence |
| --- | --- | --- |
| Signal stops growing while the start-to-start interval keeps growing with the request | Exposure clamp at the plateau | The plateau is the ceiling for this mode; longer requests only add dead time |
| Signal scales with the request, but intervals exceed exposure by more than the readout skew | Readout, RAW stall or pipeline overhead | Light per frame is intact; the mode loses coverage, not exposure |
| Signal is correct only after the first N frames of a block | Settings latency of N frames | Discard N frames after each switch and budget the loss |
| Signal varies frame to frame beyond shot noise at a fixed setting | Flicker or an unstable source | Use whole-cycle exposures or change the light; never fit a slope across such steps |
| The up and down ladders disagree at the same step | AE is not off, or the ISP adapts (YUV) | The mode is unverified for brackets |
| Consecutive YUV frames are noise-correlated on a static scene | Temporal noise reduction in the ISP | Derate the expected noise improvement by the measured correlation |
| The response ratio falls below the request ratio only at the darkest steps | Black clipping or a zero black level | Use longer or higher-gain frames for shadows and fit the slope on brighter steps |
| Long exposures grow a fixed pattern or a glow near a corner | Dark current or amplifier glow | Interleave darks and cap the single-frame exposure |
| The result reports a different exposure from the pixels | Metadata is unreliable | Use pixel-inferred exposure only |

## Stop, timeout, backpressure and recovery

These behaviors are testable before the handset with a fake session that replays scripted callbacks on a virtual clock, and on the handset with measurable outcomes. Each test has a pass condition, and a failure blocks the mode that depends on it.

Unit tests with a scripted fake camera:

- Stop during a long frame. With six requests in flight at 4 s each, issue stop at 1 s. Pass when `stopRepeating()` and `abortCaptures()` are both called in the same turn, only frames whose completed result arrives before the deadline enter the ledger, frames reported by `onCaptureFailed` do not, and the session is closed after the bounded wait.
- Timeout. A result that never arrives. Pass when the pending image is released after the deadline and counted as result-missing, the pending maps never exceed the ImageReader depth, and every acquired Image is closed exactly once.
- Backpressure. The producer delivers frames three times faster than the consumer for ten periods. Pass when the dropped count equals produced minus consumed minus in-flight, no acquire exceeds `maxImages`, and accepted integration time uses only consumed frames.
- Recovery. Inject `onError` for each error code and `onDisconnected` once. Pass when the wait, reopen or full teardown matches the code, callbacks carrying the previous session token are ignored, and the next run's first accepted timestamp is later than the previous run's last.
- Request hygiene. Pass when no request can be built with zero-shutter lag true or any processing mode above FAST.

Handset tests, recorded in the profile:

| Test | Procedure | Pass | A failure means |
| --- | --- | --- | --- |
| Stop latency | During a repeating stream at the longest honored exposure, press stop at a random offset, five times. | Camera idle within 2 s plus one frame interval, no partial frame accepted, next capture started within 3 s. | Record the device's release delay as the recovery budget; warn the user above 10 s. |
| Timeout | Request one exposure beyond the honored maximum with the cap in force. | The capture is abandoned within its deadline, the device reopens within budget, and the partial report is saved. | The HAL hangs on that request; cap the mode below it and close the device instead of waiting. |
| Backpressure | Delay the consumer by three frame intervals per frame for 30 s. | Dropped frames equal the timestamp gap count and full cadence resumes within two frames after the delay; record whether the device stalls or drops. | A stall that never recovers caps the stream below the consumer's measured rate. |
| Recovery | Background the app mid-capture and return; then open the stock camera during a capture. | The capture ends with a partial result and the camera is usable for the next shot within 5 s. | Background or interrupted capture is unsupported; the app pauses and restarts the window. |

## Optional Huawei adapter

Run as an explicit probe experiment when the standard path is limiting. Enumerate supported vendor key names and expected value types. Historical Huawei experiments mention professional mode, sensor exposure and ISO keys, and vendor RAW stream configurations. Resolve exact keys, types, value ranges and behavior from this phone before applying them. Test one bounded change at a time with short requests that stay short under every plausible unit for that key. Use a standard control capture and require a reproducible difference in both timing and pixel response before inferring units or trying a longer request. An unrecognized key, ambiguous units or unusable buffer layout disables that experiment.

Keep any enabled behavior keyed to the tested firmware and camera/stream configuration. Revalidate it after firmware changes or repeated runtime failures. Keep the public Camera2 path usable without the adapter.

## Report and tests

Export a versioned JSON report with profile identity, stream configuration attempts, per-frame request and result values, exposure and timing estimates, thermal and drop summaries, reasons for unavailable modes, and references to optional samples. Save a partial report after interruptions. Exclude device serial, accounts, network identifiers, location, and unrestricted property dumps. Keep reports local until explicitly exported.

Unit-test synthetic RAW and YUV stride/crop handling, timestamp pairing and expiry, clamped and nonlinear response rejection, settling detection, partial reports, and the stop, timeout, backpressure and recovery state machine against a scripted fake camera with a virtual clock. Use the emulator for lifecycle smoke tests, schema validation, and checks for fatal exceptions and ANRs. Decode valid sample DNGs with an independent reader and verify dimensions, Bayer order, orientation and black/white levels against the captured metadata. Use the Huawei to validate all exposure, RAW, thermal and cadence claims.

References

- [CameraCharacteristics](https://developer.android.com/reference/android/hardware/camera2/CameraCharacteristics)
- [CaptureRequest](https://developer.android.com/reference/android/hardware/camera2/CaptureRequest)
- [CaptureResult](https://developer.android.com/reference/android/hardware/camera2/CaptureResult)
- [Camera FV-5 device reports](https://www.camerafv5.com/devices/)
