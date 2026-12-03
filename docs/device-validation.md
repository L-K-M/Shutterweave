# Huawei probe and device validation

The first goal is a report from the owner's HarmonyOS 4 phone. Published Huawei exposure limits, vendor-key behavior, and RAW quality vary by hardware and firmware. Treat the reported stock-camera shutter range, any third-party limit near one second, and any longer vendor mode as hypotheses.

## What Camera2 guarantees, and what it does not

Camera2 ties its guarantees to the hardware level and the advertised capabilities. A HarmonyOS 4 Huawei is likely to report a LIMITED camera without MANUAL_SENSOR, so treat the right-hand column as the planning case and anything stronger as a bonus.

| Topic | Guaranteed when the capability is advertised | Not guaranteed on a LIMITED camera |
| --- | --- | --- |
| Manual exposure | MANUAL_SENSOR, which all FULL cameras have: exposure, sensitivity, and frame duration can be controlled directly, and FULL cameras support per-frame control. | `SENSOR_EXPOSURE_TIME`, `SENSOR_FRAME_DURATION`, the exposure range, and the maximum frame duration are optional keys that may be absent. A longer exposure is "shorten[ed] ... to the nearest possible value", and a frame duration beyond the maximum is clipped. |
| Reported settings | READ_SENSOR_SETTINGS: accurate result values while the automatic routines run. MANUAL_SENSOR: accurate values under manual control. | A result may omit the exposure or repeat the request. The documentation allows using part of an unsupported capability, so a missing key in the request or result key lists does not show that the camera ignores it. |
| RAW | RAW: `RAW_SENSOR` output with the metadata to interpret it, the lens shading flag, and lens shading map output. | Unprocessed samples: `NOISE_REDUCTION_MODE` MINIMAL applies "sensor raw domain basic noise reduction", and `SENSOR_INFO_LENS_SHADING_APPLIED` says whether shading was already applied. That the CFA and color metadata describe the pixels. |
| Stream combinations | Single `RAW`, `JPEG`, or `YUV` at maximum size, and PREVIEW plus `RAW` at maximum size. | PREVIEW plus `YUV` at maximum size, and `RAW` plus `YUV` both at maximum size. A session that configures may still miss "the frame rate guarantees". |
| Frame rate | BURST_CAPTURE: 20 fps YUV at the sizes in `getOutputSizes`, and at least 10 fps for its high-resolution sizes under 24 MP, excluding stalls. | Any rate at any size. `getOutputMinFrameDuration` may return 0 up to Android 11 without MANUAL_SENSOR. `RAW_SENSOR` "may always have a stall duration", and HIGH_QUALITY processing adds an "indeterminate stall duration". |
| Repeating requests | Frames repeat "at the maximum rate possible". In-flight work finishes before a replacement request takes effect. | A period equal to the exposure: "a stalling request will not have an exposure start until the stall has completed". |
| Settings latency | `SYNC_MAX_LATENCY` and `REQUEST_PIPELINE_MAX_DEPTH` (normally 8 or less) bound the frames that may precede a settings change. | That the first frames after an exposure change are usable: an exposure change may reset black-level compensation, after which "pixel values may not be consistent across captures". |
| Timestamps | `SENSOR_TIMESTAMP` is the start of exposure of the first row and is "identical on all the outputs", including image buffers. Timestamps are monotonic within a camera. | Comparison with an app clock when `SENSOR_INFO_TIMESTAMP_SOURCE` is UNKNOWN. Arrival order with `CONTROL_ENABLE_ZSL`, which may return "images captured in the past". The result time base on an ImageReader created with the `USAGE_VIDEO_ENCODE` usage flag. |
| Stopping | `stopRepeating()` finishes in-flight captures and signals `onReady()`. `abortCaptures()` discards them and signals `onReady()` or `onClosed()`. | That `CameraCaptureSession.close()` cancels a long exposure: in-progress captures "will be completed as normal". `CameraDevice.close()` discards pending requests and sends no further callbacks. |

Metadata can agree with a request while the pixels or cadence do not:

- A still-capture request can return a buffered frame that is older than its submission and exposed differently. `TEMPLATE_STILL_CAPTURE` may default to zero-shutter lag on.
- The reported exposure can match the request while the gain changed instead. The sensitivity is "reduce[d] ... to the nearest supported value" when the exact value is unavailable, and `CONTROL_POST_RAW_SENSITIVITY_BOOST` changes processed brightness without touching RAW.
- An exposure change can succeed while black-level compensation resets for one or more frames.
- A repeating request can honor the exposure and still miss its cadence because of readout overhead, a stall, a slow consumer, or heat.
- A processed stream can report a linear `TONEMAP_CURVE` while local tone mapping, denoising, or black clamping still changes the pixels. With FAST or HIGH_QUALITY the reported curve is only "as close as possible to the actually used nonlinear/nonglobal transforms".
- `onCaptureFailed` can arrive with `wasImageCaptured()` true, and `onCaptureBufferLost` can remove one output of an otherwise successful capture, so images and results legitimately fail to pair.

## Inventory and capture

1. Verify APK install and identify model code, reported OS/API, SoC if exposed, build fingerprint and camera ID. Inventory public camera IDs and logical cameras' reported physical IDs. Record the hardware level; the manual-sensor, manual-post-processing, RAW, read-sensor-settings and burst capabilities; exposure and ISO ranges; maximum frame duration; sync latency; pipeline depth; request and result key names; output formats and sizes with minimum frame and stall durations; timestamp source; antibanding modes; focus and stabilization controls; and the available noise-reduction, edge, hot-pixel and tonemap modes. Record availability and actual session-configuration success separately. Select rear wide from facing, focal length and field of view, without assuming a particular numeric ID. Do not skip an experiment because a capability or key is missing: send the request and judge the result by pixels and timing.
2. Try rear wide standard RAW_SENSOR single-output, then preview plus RAW, which is a guaranteed combination on RAW-capable cameras. Repeat with YUV_420_888 as the broadly usable fallback, with and without preview. If a capture output only works without preview, show the last accepted frame or running render during capture. Retain the tested format, size, template and output combination in each result, and measure the delivered rate against the advertised minimum frame and stall durations.
3. Build requests from `TEMPLATE_MANUAL` only when MANUAL_SENSOR is advertised; otherwise the template is not guaranteed and `createCaptureRequest` throws for an unsupported template. Use `TEMPLATE_STILL_CAPTURE` for singles and `TEMPLATE_PREVIEW` for streams and override the exposure keys. Disable zero-shutter lag where supported, and where the keys are advertised lock the black level, request noise reduction, edge enhancement, and stabilization OFF, and turn lens shading map output on for DNG frames. Avoid HIGH_QUALITY processing in streams. Record the values the results report, not only the requests.
4. Match image timestamps to capture result sensor timestamps within the supported time base. Bound the pending maps, record late or missing results, count buffer-lost callbacks and failures that still captured an image, and copy only the needed planes or sample regions into owned buffers before closing each Image. Handle row/pixel strides, crops and Bayer origin. Never assume frames arrive in the same order as callbacks. Treat a duplicate or non-increasing timestamp as a defect and fall back to pairing by arrival within the bounded window. Save a small set of RAW DNG files when the Android DngCreator accepts the format and metadata. Otherwise retain explicit local sample metadata and the original diagnostic buffer in a documented format, with user opt-in.
5. Run session operations off the UI thread. Scope events and timers to the active session so callbacks from a closed device cannot affect a new run. Use elapsed time for deadlines. Bound a single-capture timeout by the exposure plus the pipeline depth times the frame duration plus a processing margin, and a stream step by its frame count times that period. On user stop, stop scheduling and drain the current bounded exposure if possible. On hangs, use bounded recovery: abort, wait for `onReady()`, close the device, wait for `onClosed()`, and reopen. Keep experimental shutter durations capped at 30 seconds and validate cancellation before raising the cap.

## Capture protocol

Run the rows in order. The decisive gate takes a few minutes and decides which later rows are worth running.

| Pass | Procedure | Measurements |
| --- | --- | --- |
| Decisive gate | Inventory, then three single frames at 1/8, 1, and 4 seconds on the light-ladder target, or one step beyond the advertised maximum when that is shorter, with a temporal reference in view. Then ten repeating frames at the longest exposure that the singles honored, capped at 4 seconds. | RAW, processed, or no output; integration time from the marker; honored exposure; stream period and dead time. |
| Quick scan | Open the main rear camera and take a reference still on each usable format. | Advertised capabilities, configuration failures, metadata, timestamp pairing and sample export. |
| Temporal reference | Point at a self-luminous marker that rotates at a known rate, such as a line on another phone screen, and choose a period long enough that the longest exposure smears less than half a revolution: about one revolution per second for sub-second exposures and a clock second hand, 60 seconds per revolution, for longer ones. Let the marker span at least 500 pixels. Capture one short and one long setting on each output. | The fraction of a revolution covered by the smear, times the revolution period, gives the integration time, independent of gain and processing. |
| Light ladder | On a tripod use a stable, non-flickering dim source and a static target with gray and bright patches. At fixed ISO, lock focus and white balance as supported. Use AE off for manual requests, disable zero-shutter lag where supported, and request a compatible frame duration. Try increasing exposure on short repeated stills, then on repeating requests; choose steps within the advertised limits. Repeat usable steps enough to measure repeatability. | Requested versus reported versus pixel-inferred exposure, integration time from the marker, clipping, image arrival time, start-to-start intervals, dropped frames, and mode changes. |
| Flicker check | Under the mains lamp that will light real scenes, hold one setting that is not a whole number of flicker cycles, such as 1/60 second on 50 Hz, and one that is, such as 1/100 second, for twenty frames each. | Frame-to-frame variation of the mean, row-wise banding, and `STATISTICS_SCENE_FLICKER`. |
| Auto-exposure baseline | Compare normal AE with Camera2 night scene mode if exposed, on the same dim target. | Reported exposure and cadence as a fallback benchmark. |
| Control changes | Switch once from short to long inside a repeating request and record every frame until the signal plateaus, then long to short. Alternate short and long requests in a bounded burst only when the single switch settles within one frame. | Frames to discard after each change, frames whose black-level lock reports false, and whether per-frame control holds. Prefer blocks if switches are delayed or inconsistent. |
| Flat field | On a dim, evenly lit surface, capture a series of exposures at fixed ISO from dark to near saturation, several frames each. | Signal-versus-variance curve for gain and linearity, evidence of hidden spatial or temporal noise reduction, and black-level stability. |
| Registration stability | On the tripod with the light-ladder target, capture twenty frames at one setting with stabilization off if the camera allows it, and again with its default. | Frame-to-frame translation at full resolution, to detect drift from stabilization or focus hunting. |
| Dark ladder | Cover the lens and repeat representative exposures, retaining at least two short darks at each ISO of interest and multiple darks at long settings. | Measured bias, dark signal growth, hot pixels, clipping at black, fixed pattern and temporal read-noise estimate. |
| Backpressure | Hold acquired images for three frame periods, then stop acquiring until the queue fills, then resume. | Whether the stream stalls or drops, which callbacks report the loss, and how many frames recovery takes. |
| Endurance | Run repeated 60-second captures, plus one bounded longer diagnostic run if thermals allow. Record stats at intervals, then test stop, backgrounding and reopening. | Coverage ratio, worst and typical gaps, queue depth, dropped frames, temperatures or thermal status where available, memory, finish time and recovery. |

## Reading the evidence

A signal that does not follow the request has several causes with different consequences. Separate them before recording a ceiling.

| Observation | Likely cause | Decision |
| --- | --- | --- |
| The marker arc and the signal both stop growing with the request, and the frame period stops growing too. | The sensor or HAL clamps the integration time. | Record the plateau as the exposure ceiling for that path. |
| The frame period and the marker arc follow the request, but the signal does not scale. | The gain changed: automatic exposure still active, ISO reduced to a supported value, or a post-RAW boost. | Time is honored. Lock the remaining automatic routine or normalize by the measured gain. |
| The first frames after a change show the old signal and later frames the new one. | Settings latency. | Discard that many frames after every change and prefer blocks over alternation. |
| The signal follows the request, but the period between exposures exceeds it. | Readout overhead, a stream stall, a slow consumer, or a minimum frame duration. | Record the dead time per configuration and use it for coverage. |
| The signal varies frame to frame at a fixed setting, or bands run across the frame. | Flicker at a period that does not divide the exposure. | Snap exposures to the flicker period. |
| YUV signal is not proportional to exposure above black, sits on a floor, or the response measured on one scene fails to predict another. | Tone mapping, denoising, black clamping, or a local operator. | The response is not invertible; processed brackets stay unverified. |
| RAW variance grows more slowly than the mean, or noise correlates between consecutive frames. | Hidden spatial or temporal noise reduction. | Treat the RAW as processed; weights from a noise model are invalid. |

For RAW, measure a fixed region per CFA plane. Subtract measured or reported black, preferring pixels from the optical black regions when the buffer contains them, then the dynamic black level, then the static pattern. Reject saturated and near-floor samples and fit a signal-versus-exposure slope across usable reference steps. Use darks taken at similar conditions when correcting dark signal. Report plateaus and discontinuities separately from failed captures. Use paired short dark frames and the standard deviation of their difference divided by √2 as an estimate of temporal noise in DN when read noise dominates. Treat bit depth, CFA and color calibration guesses as provisional. Intensity alone cannot establish an RYYB layout. Use a known color target before relying on the RAW color interpretation.

A starting RAW acceptance threshold is a measured exposure ratio within 15% of the request ratio in an unsaturated region, with repeatability to distinguish adjacent settings: the spread of repeated frames at one setting must stay below one third of the gap between adjacent steps. Require a linear signal-versus-exposure fit over the accepted range, with R² of at least 0.99, and a variance that rises with the signal on the flat field. Derive separate still and stream ceilings, and bound the stream ceiling by the maximum frame duration and the measured period. Record start-to-start interval minus marker-confirmed exposure as the dead time, and qualify it by timestamp and rolling shutter behavior. Check actual moving-light trails before claiming continuous coverage.

Flicker is the application's responsibility under manual exposure; the antibanding modes have no effect there. Quantize production exposures to the flicker period that `STATISTICS_SCENE_FLICKER` reports or that the local mains standard implies: multiples of 10 ms on 50 Hz and of 8.33 ms on 60 Hz. A 1/60 second exposure under 50 Hz lighting keeps about 17% modulation, and 1/100 second under 60 Hz keeps about 16%, so the short bracket in Night HDR cannot be shorter than one flicker cycle without banding. Where the two standards conflict and the device does not report the flicker frequency, use a multiple of 50 ms, the shortest interval that is a whole number of cycles at both.

For YUV, use locked processing where possible and measure empirical response over the usable range. Handle full versus limited range and color metadata explicitly. ISP tone mapping, denoising and black clipping can prevent reliable inference even after an approximate inverse transfer transform. Record the reported tonemap curve with each frame. Where manual post-processing is advertised, request a linear `TONEMAP_MODE` contrast curve and confirm that the result reports it. Check that a response curve measured on the gray and bright patches predicts the response in a second scene with a different surround; if it does not, a local tone operator is active and only creative stacking remains. Averaging frames that are clipped at black biases faint signal upward, because the negative half of the read-noise swings is removed, so processed stacks serve bright scenes rather than shadow detail. Report uncertain steps as unverified. Require a reproducible difference in pixel signal to qualify an exposure change.

## Stop, timeout, backpressure and recovery

Each test has a pass condition and a recorded outcome. Run them at the exposure the modes intend to use, and reproduce a hung capture by holding image buffers until the camera stalls.

| Test | Procedure | Pass | On failure |
| --- | --- | --- | --- |
| Stop during a long frame | Press stop in the middle of an exposure. | No new exposure starts after the pipeline latency, the in-flight frame is delivered or discarded within the remaining exposure plus that latency, and the session reports ready within that bound plus 2 seconds. | Record the excess as the stop latency and design the UI around it. |
| Cancel | Call `abortCaptures()` in the middle of an exposure. | `onReady()` or `onClosed()` arrives within the remaining exposure plus the pipeline latency plus 2 seconds, and the ledger marks the frame aborted. | Treat cancellation as unreliable and rely on draining. |
| Hung capture | Hold every image buffer until the camera stalls, then release after the watchdog fires. | The watchdog fires at the bounded timeout, the device reopens, and a test frame arrives with the expected exposure within 30 seconds. | Record the recovery time and error code; block the mode if recovery needs user action. |
| Lost camera | Bring another camera app to the foreground mid-capture, then return. | The app records `onDisconnected` or the error code, saves a partial report, and starts a new capture within 10 seconds of returning to the foreground. | Block the mode or add a user-visible recovery step. |
| Background and screen off | Background the app or let the screen sleep mid-capture, then return. | Same as lost camera, with no hang and no stale frames entering the ledger. | Keep capture foreground-only and document the limitation. |
| Backpressure | Delay acquisition for three frame periods. | Frames are dropped and counted, or the stream stalls and the gap appears in the ledger; cadence recovers within five frames of resuming. | Size the queue and processing budget from the measured behavior. |
| Low storage and write failure | Export to a full or failing destination. | The app reports an actionable status, removes the unfinished file, and the next capture works. | Fix cleanup before release. |
| Thermal | Run until the thermal status rises or the system closes the camera. | The app reports the status, ends or pauses cleanly, and reopens when the temperature allows. | Record the limit as a profile entry and shorten the capture window. |

## Profile status

Assign each mode one status from the measured evidence. The thresholds are starting points; change them with a recorded reason.

| Status | Evidence required | Modes it enables |
| --- | --- | --- |
| RAW validated | RAW output configures and delivers; exposure ratios within 15% with the repeatability above; the linear fit and flat-field variance pass; the marker and the signal agree; black level is stable after the measured discards. | Night HDR and Long Exposure on RAW with measured brackets. |
| RAW cadence validated | RAW validated, and at the chosen exposure the stream delivers at least 95% of the expected frames over a 60-second run with dead time at or below 2 ms, which keeps breaks within two pixels for subjects moving up to about 1000 pixels per second. | Light Trails on RAW. |
| Processed, conditional | No usable RAW, or RAW fails a check; the YUV response is repeatable within 15% across at least three exposure levels in one scene and predicts a second scene. | Creative stacking and Long Exposure; Night HDR with documented lost shadow detail. |
| Processed, creative only | The YUV response is repeatable frame to frame but not proportional to exposure. | Long Exposure and Light Trails at a fixed exposure; no bracketing. |
| Unsupported | No output configures, or exposures are not reproducible even at one setting. | None; record the blocking measurement. |

## Optional Huawei adapter

Run as an explicit probe experiment when the standard path is limiting. Enumerate supported vendor key names and expected value types. Historical Huawei experiments mention professional mode, sensor exposure and ISO keys, and vendor RAW stream configurations. Resolve exact keys, types, value ranges and behavior from this phone before applying them. Test one bounded change at a time with short requests that stay short under every plausible unit for that key. Use a standard control capture and require a reproducible difference in both timing and pixel response before inferring units or trying a longer request. The temporal reference settles the unit directly: a value of 1000 that produces a one-second smear is milliseconds, and one that produces a one-millisecond smear is microseconds, whatever the vendor gain key does to the signal. An unrecognized key, ambiguous units or unusable buffer layout disables that experiment.

Keep any enabled behavior keyed to the tested firmware and camera/stream configuration. Revalidate it after firmware changes or repeated runtime failures. Keep the public Camera2 path usable without the adapter.

## Report and tests

Export a versioned JSON report with profile identity, stream configuration attempts, per-frame request and result values, exposure and timing estimates, thermal and drop summaries, the outcome of each stop, recovery and backpressure test, the status of each mode with its evidence, reasons for unavailable modes, and references to optional samples. Save a partial report after interruptions. Exclude device serial, accounts, network identifiers, location, and unrestricted property dumps. Keep reports local until explicitly exported.

Unit-test synthetic RAW and YUV stride/crop handling, timestamp pairing with duplicate and pre-submission timestamps and expiry, integration-time recovery from synthetic marker smears, clamped and nonlinear response rejection, settling detection, black-level reset detection, flicker detection and exposure quantization, stall and dead-time accounting, recovery state machines with missing callbacks, and partial reports. Use the emulator for lifecycle smoke tests, schema validation, and checks for fatal exceptions and ANRs. Decode valid sample DNGs with an independent reader and verify dimensions, Bayer order, orientation and black/white levels against the captured metadata and against the color target. Use the Huawei to validate all exposure, RAW, thermal and cadence claims.

References

- [CameraCharacteristics](https://developer.android.com/reference/android/hardware/camera2/CameraCharacteristics)
- [CaptureRequest](https://developer.android.com/reference/android/hardware/camera2/CaptureRequest)
- [CaptureResult](https://developer.android.com/reference/android/hardware/camera2/CaptureResult)
- [CameraDevice](https://developer.android.com/reference/android/hardware/camera2/CameraDevice)
- [CameraDevice.StateCallback](https://developer.android.com/reference/android/hardware/camera2/CameraDevice.StateCallback)
- [CameraCaptureSession](https://developer.android.com/reference/android/hardware/camera2/CameraCaptureSession)
- [CameraCaptureSession.CaptureCallback](https://developer.android.com/reference/android/hardware/camera2/CameraCaptureSession.CaptureCallback)
- [StreamConfigurationMap](https://developer.android.com/reference/android/hardware/camera2/params/StreamConfigurationMap)
- [ImageReader](https://developer.android.com/reference/android/media/ImageReader)
- [DngCreator](https://developer.android.com/reference/android/hardware/camera2/DngCreator)
- [Camera FV-5 device reports](https://www.camerafv5.com/devices/)
