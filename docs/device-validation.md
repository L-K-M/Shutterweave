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
| Light ladder | On a tripod use a stable, non-flickering dim source and a static target with gray and bright patches. At fixed ISO, lock focus and white balance as supported. Use AE off for manual requests disable zero-shutter lag where supported, and request a compatible frame duration. Try increasing exposure on short repeated stills, then on repeating requests; choose steps within the advertised limits. Repeat usable steps enough to measure repeatability. | Requested versus reported versus pixel-inferred exposure, clipping, image arrival time, start-to-start intervals, dropped frames, and mode changes. |
| Auto-exposure baseline | Compare normal AE with Camera2 night scene mode if exposed, on the same dim target. | Reported exposure and cadence as a fallback benchmark. |
| Control changes | Alternate short and long requests in a bounded burst, then repeat in blocks of each exposure. | Whether per-frame control holds, and how many frames to discard after each change. Prefer blocks if switches are delayed or inconsistent. |
| Dark ladder | Cover the lens and repeat representative exposures, retaining at least two short darks at each ISO of interest and multiple darks at long settings. | Measured bias, dark signal growth, hot pixels, clipping at black, fixed pattern and temporal read-noise estimate. |
| Endurance | Run repeated 60-second captures, plus one bounded longer diagnostic run if thermals allow. Record stats at intervals, then test stop, backgrounding and reopening. | Coverage ratio, worst and typical gaps, queue depth, dropped frames, temperatures or thermal status where available, memory, finish time and recovery. |

For RAW, measure a fixed region per CFA plane. Subtract measured or reported black, reject saturated and near-floor samples, and fit a signal-versus-exposure slope across usable reference steps. Use darks taken at similar conditions when correcting dark signal. Report plateaus and discontinuities separately from failed captures. Use paired short dark frames and the standard deviation of their difference divided by √2 as an estimate of temporal noise in DN when read noise dominates. Treat bit depth, CFA and color calibration guesses as provisional. Intensity alone cannot establish an RYYB layout. Use a known color target before relying on the RAW color interpretation.

For YUV, use locked processing where possible and measure empirical response over the usable range. Handle full versus limited range and color metadata explicitly. ISP tone mapping, denoising and black clipping can prevent reliable inference even after an approximate inverse transfer transform. Report uncertain steps as unverified. Require a reproducible difference in pixel signal to qualify an exposure change.

A starting RAW acceptance threshold is a measured exposure ratio within 15% of the request ratio in an unsaturated region, with enough repeatability to distinguish adjacent settings. Fit within the configured mode and exposure range. Derive separate still and stream ceilings. Record start-to-start interval minus effective exposure as an approximate gap, qualifying it by timestamp and rolling shutter behavior. Check actual moving-light trails before claiming continuous coverage.

## Optional Huawei adapter

Run as an explicit probe experiment when the standard path is limiting. Enumerate supported vendor key names and expected value types. Historical Huawei experiments mention professional mode, sensor exposure and ISO keys, and vendor RAW stream configurations. Resolve exact keys, types, value ranges and behavior from this phone before applying them. Test one bounded change at a time with short requests that stay short under every plausible unit for that key. Use a standard control capture and require a reproducible difference in both timing and pixel response before inferring units or trying a longer request. An unrecognized key, ambiguous units or unusable buffer layout disables that experiment.

Keep any enabled behavior keyed to the tested firmware and camera/stream configuration. Revalidate it after firmware changes or repeated runtime failures. Keep the public Camera2 path usable without the adapter.

## Report and tests

Export a versioned JSON report with profile identity, stream configuration attempts, per-frame request and result values, exposure and timing estimates, thermal and drop summaries, reasons for unavailable modes, and references to optional samples. Save a partial report after interruptions. Exclude device serial, accounts, network identifiers, location, and unrestricted property dumps. Keep reports local until explicitly exported.

Unit-test synthetic RAW and YUV stride/crop handling, timestamp pairing and expiry, clamped and nonlinear response rejection, settling detection, and partial reports. Use the emulator for lifecycle smoke tests, schema validation, and checks for fatal exceptions and ANRs. Decode valid sample DNGs with an independent reader and verify dimensions, Bayer order, orientation and black/white levels against the captured metadata. Use the Huawei to validate all exposure, RAW, thermal and cadence claims.

References

- [CameraCharacteristics](https://developer.android.com/reference/android/hardware/camera2/CameraCharacteristics)
- [CaptureRequest](https://developer.android.com/reference/android/hardware/camera2/CaptureRequest)
- [CaptureResult](https://developer.android.com/reference/android/hardware/camera2/CaptureResult)
- [Camera FV-5 device reports](https://www.camerafv5.com/devices/)
