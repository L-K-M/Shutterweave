# Capture, image processing, and export

## Capture planning

The planner consumes a verified device profile and scene measurements. It produces requests and maintains a ledger of accepted exposure, gaps, failures, and elapsed time. Use camera timestamps for exposure scheduling evidence and a monotonic app clock for the UI and deadlines. Define the user-selected duration as a wall-clock capture window starting with the first exposure. Schedule only work expected to fit, then show actual elapsed time, accepted light-collection time per bracket and any partial-result status. Preview and final processing have separate progress states. Log accepted frames, accepted integration time, capture-window coverage, peak resident memory, merge time and export time so fixture and handset runs can be compared.

| Mode | Capture recipe |
| --- | --- |
| Night HDR | Take short metering frames and pick one exposure that protects significant highlights plus one longer exposure that improves shadow signal. Add an intermediate bracket only when the measured usable ranges lack overlap. Use fixed ISO within the initial recipe where possible. Capture brackets in blocks if switch latency or gaps make interleaving unreliable. Collect several usable frames at each bracket. Give the long bracket most of the capture window and collect short reference frames near it in time for deghosting. |
| Long Exposure | Choose the longest practical repeating exposure for the scene that preserves the intended highlights and motion smoothness. For static low-light scenes, use verified longer one-shot captures if their noise benefit outweighs cadence. Keep effective-repeating and single-shot limits separate. |
| Light Trails | Choose a repeating configuration with high coverage and enough headroom for lamps and headlights. Use stable exposure and register to the background. Flag visible gaps during validation; interpolation of missing trail segments is a later experiment. |

Use a normal Camera2 repeating request with ImageReader. This is the continuous capture path considered in the video research. The preferred path takes RAW frames where the throughput is adequate, and the alternative takes processed YUV frames. An encoded MP4 comparison can inform creative effects, while compression and ISP processing make it unsuitable as the baseline for faint scene detail.

Fewer, longer frames reduce the number of read-noise contributions for a fixed integration time. Short frames can preserve bright lights and improve motion sampling. Measure which tradeoff matters for each capture recipe. A long RAW stack can still clip or lose information in bright areas, so retain a short bracket when Night HDR needs it.

Quantify the read-noise tradeoff instead of assuming it. With read noise `s` (e-) and dark current `R` (e-/s), stacking `N = T/t` frames of length `t` for a total integration `T` gives a noise ratio of `sqrt((T·R + N·s²) / (T·R + s²))` against one `T`-second exposure; choosing `t >= ~5·s²/R` keeps the read-noise penalty under about 10% in sigma. Worked example with `s = 1.5 e-`, `R = 1 e-/s`, `T = 60 s`: `t = 1 s` gives 1.77x, `t = 30 s` gives 1.02x. Take `s` from paired dark frames (difference sigma over √2) or `SENSOR_NOISE_PROFILE` (S/O coefficients per CFA channel), and `R` from the dark ladder slope, both measured on the handset. The chosen `t` must also respect the measured stream ceiling, so the optimum is often "the longest repeating exposure the stream honors", not a single long still.

## Calibration and registration

- For RAW use black level per CFA site, preferring the per-frame `SENSOR_DYNAMIC_BLACK_LEVEL` and `SENSOR_DYNAMIC_WHITE_LEVEL` when present and falling back to the static pattern and measured darks, plus sensor white level and matching exposure calibration. Preserve signed residuals until the relevant noise statistics or stack are computed to avoid bias near black. Report the fraction of samples at or below black (crushed shadows) separately from the saturated fraction; a rising floor-clip fraction at short exposures signals black clipping, not scene darkness. Estimate signal in a common scene-linear scale, initially at fixed gain, and validate linearity against exposure before dividing by it. Add calibrated ISO scaling only after validating the response. Apply lens shading only when warranted by metadata and flat-field observations. Detect hot pixels from darks and repeatability without deleting faint point sources by default.
- For YUV unpack declared strides and range. Convert using the known or verified color matrix and transfer behavior. Establish a stable approximate response curve from test sequences before merging processed brackets. If a useful overlap or stable response is absent, permit creative stacking where it works and leave Night HDR unavailable for the configuration.
- Use a sharp short exposure as the HDR registration and motion reference. Start by checking tripod stability on downsampled luminance and estimating a small translation from textured static patches. Reject unreliable registration. Align using a Bayer-aware transform or demosaic before applying arbitrary shifts to avoid mixing CFA sites. On un-demosaiced Bayer data only even integer shifts in sensor coordinates preserve CFA phase; odd or fractional shifts need same-site interpolation or a prior demosaic, and the shifted-bracket fixture must check for false color at edges after any shift. Treat moving subjects and large alignment errors as a distinct acceptance case. In Night HDR, use a motion mask and an appropriate single reference exposure in moving regions as a first deghosting strategy.
- Validate color against a known target in representative illumination. Start with a verified RAW color conversion and fixed per-shot white balance. If vendor RAW metadata produces an incorrect CFA or color pipeline, gate that RAW mode or add a measured calibration for the specific sensor before enabling it.

## Accumulation and rendering

For Night HDR, accumulate a mean and confidence statistics per exposure group. Map each group's valid signal to a common radiance scale using calibrated exposure. Reject saturated and unusably dark samples or reduce their weights near those limits. Fuse overlapping usable bracket values with inverse-variance weights when calibrated, and fall back to conservative exposure weights when confidence is lower. Apply the motion mask before selecting the final pixel contribution.

For Long Exposure, integrate the scene over time using an exposure-weighted average of accepted exposure-normalized frames. Apply stable brightness rendering after integration. Moving subjects in this mode provide the intended blur. For Light Trails, compare each frame to a stable background and accumulate bright transient contributions with a maximum or lighten combine. Use a threshold above the measured noise floor, and preserve color by preferring the selected bright contribution over independent maxima of unrelated RGB channels. Record accepted coverage for both modes.

Keep CPU processing deterministic with representative desktop fixtures and a bounded frame pool on the phone. Process and drop frames explicitly when the queue fills. Never keep a whole burst of full-resolution buffers in memory. A single 12 MP RAW16 frame costs roughly 24 MB before row padding, and one float RGB buffer at that resolution costs roughly 144 MB. Use a preview pyramid, compact bracket sums, tiling or disk spill as appropriate, and measure peak memory and throughput with the real capture streams. Consider GPU acceleration only when measured throughput or latency misses the handset budget. Keep CPU/GPU comparisons against the same reference cases.

### Throughput and peak memory model

Size the plan from the sensor that will actually be used, not from the 12 MP example alone. Assumptions for the model: RAW16 is 2 bytes/pixel, YUV_420_888 is 1.5, float32 RGB is 12; decimal MB; tightly packed planes (row padding adds a few percent); the sensor sustains one frame per `getOutputMinFrameDuration` plus stall.

| Quantity | 12 MP (4000x3000), min frame 40 ms | 50 MP (8160x6144), min frame 200 ms |
| --- | --- | --- |
| One RAW16 frame | 24 MB | 100 MB |
| One YUV_420_888 frame | 18 MB | 75 MB |
| One float32 RGB buffer | 144 MB | 600 MB |
| In-flight at maxImages = 3 (RAW) | 72 MB | 300 MB |
| Sensor readout rate at min frame duration | 600 MB/s | 500 MB/s |
| 60 s capture, streamed total (never held) | 36 GB (1500 frames) | 30 GB (300 frames) |
| Peak if a full-frame float RGB stage coexists with 3 in-flight RAW buffers + per-CFA sums and weights | about 480 MB | about 2.0 GB |
| Peak with accumulator-only processing (per-CFA int32 sums + float weights, no full-frame float stage) | about 360 MB | about 1.5 GB |

Rules derived from the model: choose `maxImages = clamp(2..4, floor(memoryBudget / frameBytes))` instead of a fixed count; set the memory budget from the device memory class *before* the first capture run and verify peak RSS (`VmHWM`, `Debug.getMemoryInfo`) on the handset; the consumer must drain the `ImageReader` at the production rate above or the camera stalls and drops frames, so the processing budget per frame is the frame interval; if the 50 MP full-frame peak exceeds the budget, default stacking to a binned <= 16 MP RAW or tile/spill the merge rather than holding full-resolution float buffers. These are planning estimates to validate against measured `getOutputMinFrameDuration`/`getOutputStallDuration` and real RSS, not predictions of the Huawei.

## Export and compatibility

1. Render the scene-linear result to an SDR JPEG with highlight roll-off and stable local contrast. Orientation, color space and dimensions must survive export. Publish once the write completes, and clean up unfinished outputs on failure.
2. Render an HDR rendition from the same aligned scene. Encode a single Ultra HDR JPEG with the display-ready SDR image as the base and a compatible gain map for the HDR rendition. Use [libultrahdr](https://github.com/google/libultrahdr) so encoding is available below Android 14. Verify the library's pinned version, Android ABI support and notices when integrating it. Note the platform API levels: `android.graphics.Gainmap` decoding is API 34+ and ISO 21496-1 Bitmap encode/decode is API 35+, so on an API 31 handset (expected for HarmonyOS 4.x; confirm on the phone) *both* encoding and decode-verification must go through the pinned libultrahdr, not just encoding. Use the platform path only on devices that have it.
3. Check that an SDR-only decoder sees the intended base JPEG and that an Ultra HDR decoder recognizes the gain map. Concretely: decode the file with a plain JPEG decoder and compare against the intended SDR render; parse the container independently and confirm the ISO 21496-1 gain-map metadata (XMP namespace `urn:iso:std:iso:ts:21496:-1`) rather than trusting the encoder's own API; reconstruct the HDR rendition at representative display headroom settings (e.g. gain ratios of about 2x to 20x over SDR white) and compare against the intended HDR render within a stated tolerance. Test actual gallery and sharing behavior on the Huawei and a compatible HDR viewer. Treat metadata stripping by downstream viewers or sharing services as a compatibility result.

Store sample single-frame DNGs as diagnostics. The future editable merged master needs its own linear image encoding and validation in independent RAW editors. A single-frame Android DngCreator export represents one captured RAW frame.

## Reference fixtures and checks

| Fixture | What to verify |
| --- | --- |
| Generated linear step chart with known exposures, noise and clipping | Exposure normalization, near-black bias, expected radiance, dropping invalid frames, and smooth bracket transitions. |
| Shifted bracket and moving bright target | Subpixel registration or clean rejection, deghosting, and no false color from CFA phase errors. |
| Dark stacks and known hot pixels | Noise improvement against the short reference, dark-current behavior, and point-source preservation. |
| Lit signage and deep stationary shadows | Highlight detail from the short bracket and shadow improvement from the long bracket. Use fixed comparison renders and inspect full-resolution edges and color. |
| Timed moving light and flowing water | Visible trail gaps versus timestamp coverage, stable background, blur extent, and absence of color fringes. |
| SDR and HDR reference exports | Correct plain JPEG decoding, gain-map detection and reconstruction, color profile, orientation, and successful publication. |

References

- [Google HDR+ with bracketing](https://research.google/blog/hdr-with-bracketing-on-pixel-phones/)
- [Burst photography for high dynamic range and low-light imaging](https://research.google/pubs/burst-photography-for-high-dynamic-range-and-low-light-imaging-on-mobile-cameras/)
- [Computational long-exposure mobile photography](https://motion-mode.github.io/)
- [Android Ultra HDR support](https://developer.android.com/media/grow/ultra-hdr)
