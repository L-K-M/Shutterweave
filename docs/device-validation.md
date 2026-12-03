# Huawei probe and device validation

The first goal is a report from the owner's HarmonyOS 4 phone. Published Huawei exposure limits, vendor-key behavior, and RAW quality vary by hardware and firmware. Treat the reported stock-camera shutter range, any third-party limit near one second, and any longer vendor mode as hypotheses.

## Inventory and capture

1. Verify APK install and identify model code, reported OS/API, SoC if exposed, build fingerprint and camera ID. Inventory public camera IDs and logical cameras' reported physical IDs. Record manual-sensor and RAW capabilities, exposure and ISO ranges, max frame duration, sync latency, request and result key names, output formats/sizes with minimum frame and stall durations, timestamp source, and focus and stabilization controls. Record the hardware level, the rolling-shutter skew, and the sensor pixel modes with their separate stream maps where the API exposes them (API 31). Record availability and actual session-configuration success separately. Select rear wide from facing, focal length and field of view, without assuming a particular numeric ID.
2. Try rear wide standard RAW_SENSOR single-output, then preview plus RAW if the combination works. Repeat with YUV_420_888 as the broadly usable fallback. If a capture output only works without preview, show the last accepted frame or running render during capture. Retain the tested format, size, template and output combination in each result.
3. Match image timestamps to capture result sensor timestamps within the supported time base. The API places the same timestamp on every output buffer of a capture and in its result, so match on exact equality against the completed TotalCaptureResult rather than partial results. Count `onCaptureBufferLost` and `onCaptureFailed` with `wasImageCaptured()` true as dropped frames, and treat a timestamp gap longer than the expected interval plus a tolerance as a drop even when no callback reports it. Bound the pending maps, record late or missing results, and copy only the needed planes or sample regions into owned buffers before closing each Image. Handle row/pixel strides, crops and Bayer origin. Never assume frames arrive in the same order as callbacks. Save a small set of RAW DNG files when the Android DngCreator accepts the format and metadata. Otherwise retain explicit local sample metadata and the original diagnostic buffer in a documented format, with user opt-in.
4. Run session operations off the UI thread. Scope events and timers to the active session so callbacks from a closed device cannot affect a new run. Use elapsed time for deadlines, with margins scaled to the verified frame duration. On user stop, call `stopRepeating()` and `abortCaptures()` together: `stopRepeating()` alone lets every in-flight request finish, which can be several frame durations, while `abortCaptures()` is the documented way to cancel a multi-second capture in progress. Accept only frames whose completed result arrives before a bounded deadline, and wait for `onReady` or `onClosed` with a timeout before closing or reopening. On hangs and errors, use bounded recovery by error code: `ERROR_CAMERA_IN_USE` and `ERROR_MAX_CAMERAS_IN_USE` mean another client holds the camera, so wait with backoff; `ERROR_CAMERA_DEVICE` means close and reopen the device; `ERROR_CAMERA_SERVICE` means release every camera object and start over, and may need the user to restart the phone. Ignore the callbacks that can still arrive after an error by checking the session token. Keep experimental shutter durations capped at 30 seconds and validate cancellation before raising the cap.

## What Camera2 guarantees on this class of device

Camera2 permits far more than it guarantees, and the guarantees shrink on a LIMITED device without the RAW and MANUAL_SENSOR capabilities. Published dumps of older Kirin Huawei cameras show exactly that combination, so treat it as the likely shape of this handset until its own report says otherwise. Use the right-hand column as the rule for the probe.

| Topic | Guaranteed by the API | Only allowed, so measure it |
| --- | --- | --- |
| Manual exposure | With MANUAL_SENSOR, exposure time, sensitivity and frame duration are honored and the values applied by 3A are reported. A LIMITED device that lists only BACKWARD_COMPATIBLE "is only required to support full-automatic operation", and AE mode OFF is not required there. | Sending exposure with AE off on a device without MANUAL_SENSOR, or a value outside the advertised range. Try it, gate on neither the capability flags nor the key lists, and never read a missing result key as failure. |
| Exposure value | If the sensor cannot expose for the requested time, "it will shorten the duration exposed to the nearest possible value (rather than expose longer)". | Any request longer than the device honors. The result is capped, never extended, and behavior outside the advertised range is unspecified. |
| Stream combinations | The LEGACY and LIMITED tables, plus for RAW-capable devices RAW at maximum size alone or with a PRIV or YUV preview. On a LIMITED device, preview with YUV is guaranteed only up to the camcorder recording size; preview with maximum-size YUV is a FULL guarantee. | Every other size or mix, including any RAW stream on a camera without the RAW capability. Pre-check with `isSessionConfigurationSupported()` (API 29), then count a combination usable only when frames arrive. |
| Cadence | A repeating request runs at the largest minimum frame duration of its streams plus the largest stall. RAW16 "may always have a stall duration", a stalling request "will not have an exposure start until the stall has completed", and HIGH_QUALITY processing makes the stall indeterminate. | The duty cycle of a RAW stream. Keep every processing mode OFF or FAST and measure gaps from timestamp deltas minus pixel-inferred exposure. |
| Per-frame control | SYNC_MAX_LATENCY is PER_FRAME_CONTROL on every FULL device. | Any positive latency: new settings may arrive up to that many frames late. Classify every frame by its own response. |
| Reported exposure | With READ_SENSOR_SETTINGS, result exposure, sensitivity and focus distance are accurate even while 3A runs. | A result that echoes the request or omits the key. Pixel-inferred exposure is the arbiter. |
| Frame timing | `Image.getTimestamp()` equals the result SENSOR_TIMESTAMP, the start of the first row's exposure. With REALTIME it shares the `elapsedRealtimeNanos()` base; with UNKNOWN it is "not guaranteed to be comparable to any other time source". | Arrival order and arrival time, which reflect pipeline depth and queueing rather than exposure. |
| Lost frames | `onCaptureBufferLost` reports a buffer that was not delivered. `onCaptureFailed` with `wasImageCaptured()` true reports images that were delivered without a result. | Frames that vanish without a callback. Detect them from timestamp gaps. |
| Stopping | `stopRepeating()` completes in-flight captures. `abortCaptures()` discards them "as fast as possible" and is intended for "cancelling long in-progress requests". A closed session still completes in-flight requests, and session creation takes hundreds of milliseconds. | The depth of the in-flight pipeline, which sets the stop latency. |
| Zero-shutter lag | With ZSL, the result "reflects the source frames used", which may predate the request. | TEMPLATE_STILL_CAPTURE "may be true" for enableZsl when targeting Android 8 or newer. Set CONTROL_ENABLE_ZSL to false on every request. |
| Sensor mode | The default sensor mode is usually binned; the unbinned mode requires ULTRA_HIGH_RESOLUTION_SENSOR and has its own stream map (API 31). Default-mode and maximum-resolution streams cannot be mixed in one request. | Whether "full resolution" is binned or remosaiced, and how much noisier and slower it is. |
| Rolling shutter | SENSOR_ROLLING_SHUTTER_SKEW is the readout time, and must be scaled by output rows over active-array rows when binned or cropped. | The real inter-frame gap. The API caps the frame duration only at exposure plus an unspecified overhead. |

Metadata can agree with the request while pixels or cadence disagree. Record each case with the arbiter that settles it:

| Observation | Usual cause | Arbiter |
| --- | --- | --- |
| The result reports the requested exposure, but pixels show a shorter one | The stream mode caps exposure. A third-party manual reports that Huawei and Honor viewfinders cut 1 s to about 0.3 to 0.5 s; unverified on this handset. | Pixel-inferred exposure |
| The result omits exposure or ISO, or merely echoes the request | A LIMITED device without READ_SENSOR_SETTINGS. Older Huawei cameras omit these keys yet honor them to 1 s. | Pixel-inferred exposure |
| Pixels and result agree, but frames arrive farther apart than exposure plus readout | RAW stall, pipeline overhead, settling or thermal throttling | Timestamp deltas |
| The first frames after a change show the old response | Settings latency of up to SYNC_MAX_LATENCY frames | Discard frames until the response is stable |
| Frame-to-frame signal varies more than shot noise explains | Flicker, an unstable source, or AE not actually off | Variation at a fixed setting |
| Exposures scale, but the stack is brighter or blurrier than expected | Dark current, amp glow, OIS drift or hot pixels | Darks, per-frame registration, hot-pixel map |
| DNG tags match the metadata, but colors are wrong | Vendor metadata can mislabel the CFA, as on a Huawei P10 Lite | Red and blue target patches |
| Reported ISO is honored, but pixel gain is not ISO-linear | Digital gain folded into RAW above the analog maximum | Photon-transfer fit per ISO |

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
- [CameraMetadata](https://developer.android.com/reference/android/hardware/camera2/CameraMetadata) for hardware levels and capabilities
- [CameraDevice](https://developer.android.com/reference/android/hardware/camera2/CameraDevice) for the guaranteed stream tables and `isSessionConfigurationSupported`
- [CameraDevice.StateCallback](https://developer.android.com/reference/android/hardware/camera2/CameraDevice.StateCallback) for error codes
- [CameraCaptureSession](https://developer.android.com/reference/android/hardware/camera2/CameraCaptureSession) for repeating, stop and abort semantics
- [CameraCaptureSession.CaptureCallback](https://developer.android.com/reference/android/hardware/camera2/CameraCaptureSession.CaptureCallback) for lost buffers and partial results
- [StreamConfigurationMap](https://developer.android.com/reference/android/hardware/camera2/params/StreamConfigurationMap) for stall durations
- [ImageReader](https://developer.android.com/reference/android/media/ImageReader) for backpressure behavior
- [Camera FV-5 device reports](https://www.camerafv5.com/devices/)
