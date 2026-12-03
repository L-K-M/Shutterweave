# Capture, image processing, and export

## Capture planning

The planner consumes a verified device profile and scene measurements. It produces requests and maintains a ledger of accepted exposure, gaps, failures, and elapsed time. Use camera timestamps for exposure scheduling evidence and a monotonic app clock for the UI and deadlines. Define the user-selected duration as a wall-clock capture window starting with the first exposure. Schedule only work expected to fit, then show actual elapsed time, accepted light-collection time per bracket and any partial-result status. Preview and final processing have separate progress states. Log accepted frames, accepted integration time, capture-window coverage, peak resident memory, merge time and export time so fixture and handset runs can be compared.

Define coverage as accepted integration time divided by the capture window, and dead time as the interval between the end of one exposure and the start of the next. Quantize every exposure to the flicker period measured by the probe, because manual exposure disables the camera's antibanding. Tag each frame with the bracket that its measured signal places it in, not the bracket that was requested, and drop the frames the probe found necessary after each exposure change.

| Mode | Capture recipe |
| --- | --- |
| Night HDR | Take short metering frames and pick one exposure that protects significant highlights plus one longer exposure that improves shadow signal. Add an intermediate bracket only when the measured usable ranges lack overlap. Use fixed ISO within the initial recipe where possible. Capture brackets in blocks if switch latency or gaps make interleaving unreliable. Collect several usable frames at each bracket. Give the long bracket most of the capture window and collect short reference frames near it in time for deghosting. Keep the short bracket at or above one flicker cycle, 10 ms on 50 Hz mains, and protect highlights with the lowest ISO the camera honors. When a highlight still clips at that exposure, keep the clipped core in the short bracket and record it, because a shorter exposure bands. |
| Long Exposure | Choose the longest practical repeating exposure for the scene that preserves the intended highlights and motion smoothness. For static low-light scenes, use verified longer one-shot captures if their noise benefit outweighs cadence. Keep effective-repeating and single-shot limits separate. |
| Light Trails | Choose a repeating configuration whose measured dead time keeps breaks within two pixels at the slowest subject speed the mode promises. Use stable exposure and register to the background. Prefer YUV over RAW when the RAW stream carries a stall duration. Flag visible gaps during validation; interpolation of missing trail segments is a later experiment. |

Use a normal Camera2 repeating request with ImageReader. This is the continuous capture path considered in the video research. The preferred path takes RAW frames where the throughput is adequate, and the alternative takes processed YUV frames. RAW streams are allowed a stall between frames and YUV streams never are, so prefer RAW for a continuous mode only when its measured period is within a few percent of the exposure. An encoded MP4 comparison can inform creative effects, while compression and ISP processing make it unsuitable as the baseline for faint scene detail.

Fewer, longer frames reduce the number of read-noise contributions for a fixed integration time. Short frames can preserve bright lights and improve motion sampling. Measure which tradeoff matters for each capture recipe. A long RAW stack can still clip or lose information in bright areas, so retain a short bracket when Night HDR needs it.

A break of two pixels for a subject moving about 1000 pixels per second, such as a cyclist ten meters away with a 5.6 mm lens on a 3648-pixel-wide output, needs dead time at or below 2 ms. With 33 ms of dead time the same subject leaves 35-pixel breaks once a frame, and a car at 50 km/h leaves about 120, so a stream that honors its exposure can still fail the trails mode.

## Calibration and registration

- For RAW use black level per CFA site, taken from the optical black pixels of each frame when the buffer contains them, then the dynamic black level, then the static pattern. Use the dynamic white level when it is present and the sensor white level otherwise, and matching exposure calibration. Preserve signed residuals until the relevant noise statistics or stack are computed to avoid bias near black. Estimate signal in a common scene-linear scale, initially at fixed gain. Add calibrated ISO scaling only after validating the response. Apply lens shading only when warranted by metadata and flat-field observations; a reported map whose gains are all one carries no vignetting information and needs a flat field. Detect hot pixels from darks and repeatability without deleting faint point sources by default.
- Normalize each bracket by the exposure ratio measured from its own pixels in regions unsaturated in both brackets, not by the requested times, and require the two to agree within 0.1 EV before merging. Where ISO differs between brackets, scale by the gain ratio from the flat-field measurement, because the requested ISO is not a gain: the camera may reduce it to a supported value.
- For YUV unpack declared strides and range. Convert using the known or verified color matrix and transfer behavior. Establish a stable approximate response curve from test sequences before merging processed brackets. Where manual post-processing is advertised, render with a linear tonemap curve and no denoising or edge enhancement, and confirm that the results report them. If a useful overlap or stable response is absent, permit creative stacking where it works and leave Night HDR unavailable for the configuration.
- Use a sharp short exposure as the HDR registration and motion reference. Start by checking tripod stability on downsampled luminance and estimating a small translation from textured static patches. Reject unreliable registration. Align using a Bayer-aware transform or demosaic before applying arbitrary shifts to avoid mixing CFA sites; a one-pixel diagonal shift of a Bayer mosaic swaps its red and blue sites. Measure the frame-to-frame translation at full resolution across a stack. Stabilization that cannot be disabled, or focus that hunts, can move tripod frames by fractions of a pixel; when the spread exceeds 0.3 pixel, align every frame at full resolution or the merge softens. Treat moving subjects and large alignment errors as a distinct acceptance case. In Night HDR, use a motion mask and fill moving regions from the merged short-exposure group, not from one frame, so that they keep the noise benefit of the stack.
- Validate color against a known target in representative illumination. Start with a verified RAW color conversion and fixed per-shot white balance. If vendor RAW metadata produces an incorrect CFA or color pipeline, gate that RAW mode or add a measured calibration for the specific sensor before enabling it.

## Accumulation and rendering

For Night HDR, accumulate a mean and confidence statistics per exposure group. Map each group's valid signal to a common radiance scale using the measured exposure ratio. Reject saturated and unusably dark samples or reduce their weights near those limits, treating a pixel as saturated when any CFA channel is within 5% of the white level. Fuse overlapping usable bracket values with inverse-variance weights when calibrated, and fall back to conservative exposure weights when confidence is lower. Apply the motion mask before selecting the final pixel contribution.

For Long Exposure, integrate the scene over time using an exposure-weighted average of accepted exposure-normalized frames. Apply stable brightness rendering after integration. Averaging must preserve brightness: a static region renders within 0.2 EV of a single frame at the same rendering, and a moving light's streak spans the capture window. Moving subjects in this mode provide the intended blur. For Light Trails, compare each frame to a stable background and accumulate bright transient contributions with a maximum or lighten combine. Use a threshold above the measured noise floor, and preserve color by preferring the selected bright contribution over independent maxima of unrelated RGB channels. Record accepted coverage for both modes.

### Resolution policy, memory, and throughput

Decide the output resolution before budgeting. A 12 MP frame describes an old or binned sensor; a HarmonyOS 4 flagship is more likely to deliver 40–50 MP RAW16 and about 10 MP binned YUV. Default to a 2×2-binned output from full-resolution RAW: each output pixel takes the four samples of one Bayer block, so no captured samples are discarded and the accumulator is a quarter of the size. On the CPU assumptions below it leaves room for alignment inside one-second frames, which a full-resolution demosaic at about 700 ms does not. Treat a full-resolution output as a later option behind tiling or a GPU path.

Budget from the inventory with these assumptions, then replace them with measured values:

| Item | Assumption | 50.3 MP RAW16 in, 12.6 MP out | 12.6 MP RAW16 in and out |
| --- | --- | --- | --- |
| Frame | 2 bytes per sample, no row padding | 96 MiB | 24 MiB |
| ImageReader queue | `maxImages` 3 | 288 MiB | 72 MiB |
| Camera in-flight buffers | pipeline depth 4, an upper bound | 384 MiB | 96 MiB |
| Accumulators | float32 sum and sum of squares, three channels, two bracket groups | 576 MiB | 576 MiB |
| Export | SDR RGB888 plus HDR RGBA half-float | 132 MiB | 132 MiB |
| Peak, upper bound | the sum, plus about 250 MiB of work, weight, and encoder buffers | about 1.6 GiB | about 1.1 GiB |

A full-resolution float32 output needs 576 MiB per sum and about 2.25 GiB for two bracket groups before any work buffer, which rules it out for the first release. Disk spill is not an alternative at full resolution: one-second RAW16 frames produce 6 GB per minute. At an assumed 300 megapixels per second for simple per-pixel work and 75 megapixels per second for demosaic and render on the CPU, ingesting a 50 MP frame into a binned accumulator takes about 170 ms before alignment, and a full-resolution demosaic and render takes about 700 ms. Measure both with recorded frames on the handset before building the production path, and require per-frame processing time at or below 70% of the frame interval so the queue never fills.

Keep CPU processing deterministic with representative desktop fixtures and a bounded frame pool on the phone. Process and drop frames explicitly when the queue fills. Never keep a whole burst of full-resolution buffers in memory. Use a preview pyramid, compact bracket sums, tiling or a bounded ring buffer on disk as appropriate, and measure peak memory and throughput with the real capture streams. Consider GPU acceleration only when measured throughput or latency misses the handset budget. Keep CPU/GPU comparisons against the same reference cases.

## Export and compatibility

1. Render the scene-linear result to an SDR JPEG with highlight roll-off and stable local contrast. Orientation, color space and dimensions must survive export. Embed an ICC profile, roll highlights off instead of clipping them flat, and decode the file with a second JPEG decoder to confirm the intended base. Publish once the write completes, and clean up unfinished outputs on failure.
2. Render an HDR rendition from the same aligned scene, at the same resolution and color primaries as the base. Encode a single Ultra HDR JPEG from the raw HDR rendition and the compressed SDR base with [libultrahdr](https://github.com/google/libultrahdr), so encoding is available below Android 14 and the gain map is computed against the base as viewers decode it. Build it with both the XMP and ISO 21496-1 metadata writers enabled, because the XMP packet carries the `hdrgm:Version` signal that defines the format and the current CMake default writes only the ISO metadata. Pin the version, verify Android ABI support and the MIT, Apache-2.0 and bundled libjpeg-turbo notices, and set the target display peak brightness explicitly: the default for a linear or PQ HDR intent is 10,000 nits, which leaves a 4× display applying only about a third of the gain.
3. Check that an SDR-only decoder sees the intended base JPEG and that an Ultra HDR decoder recognizes the gain map. Read the metadata back from the file rather than trusting the encoder inputs, because the library treats the requested content boosts as a recommendation. Reconstruct with the display boost set to 2×, 4× and 8×, and compare against the format's own formula applied to the intended renditions, implemented independently of the encoder, and against a second decoder. Test actual gallery and sharing behavior on the Huawei and a compatible HDR viewer. The research notes put HarmonyOS 4 at an Android 12 API level, which predates the Android 14 platform decoder, so first open a known-good Ultra HDR file on the handset to learn whether any viewer exists; if none does, validate reconstruction off-device and record on-device HDR display as unverified. Bake rotations into the pixels of both renditions, because a gain map oriented differently from its base reconstructs incorrectly. Treat metadata stripping by downstream viewers or sharing services as a compatibility result.

Store sample single-frame DNGs as diagnostics. The future editable merged master needs its own linear image encoding and validation in independent RAW editors. A single-frame Android DngCreator export represents one captured RAW frame.

## Reference fixtures and checks

| Fixture | What to verify |
| --- | --- |
| Generated linear step chart with known exposures, noise and clipping | Exposure normalization, near-black bias, expected radiance, dropping invalid frames, and smooth bracket transitions. |
| Bracket pair with a known exposure ratio and mismatched requested times | Normalization from measured ratios recovers the known ratio within 0.1 EV and ignores the false request. |
| Lamps flickering at 100 Hz and 120 Hz, exposed for whole and partial cycles | Banding detection and exposure quantization. |
| Stack with sub-pixel jitter and a one-pixel diagonal shift | Full-resolution alignment corrects or rejects the shift, with no red-blue swap from CFA phase. |
| Shifted bracket and moving bright target | Subpixel registration or clean rejection, deghosting, no false color from CFA phase errors, and moving regions that carry the noise of the short stack rather than of one frame. |
| Dark stacks and known hot pixels | Noise improvement against the short reference, dark-current behavior, and point-source preservation. |
| Lit signage and deep stationary shadows | Highlight detail from the short bracket and shadow improvement from the long bracket, with fixed comparison renders and full-resolution inspection of edges and color. At least 95% of the pixels clipped in the long-only stack are unclipped in the merge and within 0.15 EV of the short-frame radiance, and shadow noise is at or below the short frame's noise divided by the square root of the exposure ratio. |
| Timed moving light and flowing water | Trail breaks match the recorded dead time at the measured speed, stable background, blur extent equal to the capture window, and absence of color fringes. |
| SDR and HDR reference exports | Correct plain JPEG decoding in a second decoder, gain-map detection, metadata read-back, reconstruction at 2×, 4× and 8× display boost against the independent formula, embedded ICC profile, baked orientation, and successful publication. |

References

- [Google HDR+ with bracketing](https://research.google/blog/hdr-with-bracketing-on-pixel-phones/)
- [Burst photography for high dynamic range and low-light imaging](https://research.google/pubs/burst-photography-for-high-dynamic-range-and-low-light-imaging-on-mobile-cameras/)
- [Computational long-exposure mobile photography](https://motion-mode.github.io/)
- [Android Ultra HDR support](https://developer.android.com/media/grow/ultra-hdr)
- [Ultra HDR format specification](https://developer.android.com/media/platform/hdr-image-format)
- [libultrahdr build options](https://github.com/google/libultrahdr/blob/main/docs/building.md)
