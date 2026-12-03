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

## Calibration and registration

- For RAW use black level per CFA site, dynamic values when reliable, sensor white level, and matching exposure calibration. Preserve signed residuals until the relevant noise statistics or stack are computed to avoid bias near black. Estimate signal in a common scene-linear scale, initially at fixed gain. Add calibrated ISO scaling only after validating the response. Apply lens shading only when warranted by metadata and flat-field observations. Detect hot pixels from darks and repeatability without deleting faint point sources by default.
- For YUV unpack declared strides and range. Convert using the known or verified color matrix and transfer behavior. Establish a stable approximate response curve from test sequences before merging processed brackets. If a useful overlap or stable response is absent, permit creative stacking where it works and leave Night HDR unavailable for the configuration.
- Use a sharp short exposure as the HDR registration and motion reference. Start by checking tripod stability on downsampled luminance and estimating a small translation from textured static patches. Measure the per-frame translation against the first frame over a 60-second tripod run first: OIS that cannot be turned off can drift by many pixels, and a large drift means every frame is registered with a pyramid search instead of assuming a static tripod. Reject unreliable registration. Align using a Bayer-aware transform or demosaic before applying arbitrary shifts to avoid mixing CFA sites. Treat moving subjects and large alignment errors as a distinct acceptance case. In Night HDR, use a motion mask and an appropriate single reference exposure in moving regions as a first deghosting strategy.
- Validate color against a known target in representative illumination. Start with a verified RAW color conversion and fixed per-shot white balance. If vendor RAW metadata produces an incorrect CFA or color pipeline, gate that RAW mode or add a measured calibration for the specific sensor before enabling it.

## Accumulation and rendering

For Night HDR, accumulate a mean and confidence statistics per exposure group. Normalize each frame by its own pixel-inferred exposure from a static reference region rather than by the requested value, and reject frames whose inferred exposure differs from the group median by more than 15%. Map each group's valid signal to a common radiance scale using calibrated exposure. Detect saturation from the data: a histogram plateau in a long frame of a bright source sets the clip level, which can sit below the declared white level, so use the lower of the two minus a margin. Reject saturated and unusably dark samples or reduce their weights near those limits. Fuse overlapping usable bracket values with inverse-variance weights when calibrated, and fall back to exposure-proportional weights when confidence is lower; those are optimal wherever shot noise dominates. Apply the motion mask before selecting the final pixel contribution. As a starting rule, prefer the lowest ISO at which the dark-frame standard deviation is at least two digital numbers, so quantization is dithered; above that, ISO costs RAW highlight headroom and helps only if the photon-transfer fit shows the sensor is not ISO-invariant.

For Long Exposure, integrate the scene over time using an exposure-weighted average of accepted exposure-normalized frames. Apply stable brightness rendering after integration. Moving subjects in this mode provide the intended blur. For Light Trails, compare each frame to a stable background and accumulate bright transient contributions with a maximum or lighten combine. Use a threshold above the measured noise floor, and preserve color by preferring the selected bright contribution over independent maxima of unrelated RGB channels. Record accepted coverage for both modes.

Keep CPU processing deterministic with representative desktop fixtures and a bounded frame pool on the phone. Process and drop frames explicitly when the queue fills. Never keep a whole burst of full-resolution buffers in memory. A single 12 MP RAW16 frame costs roughly 24 MB before row padding, and one float RGB buffer at that resolution costs roughly 144 MB. Use a preview pyramid, compact bracket sums, tiling or disk spill as appropriate, and measure peak memory and throughput with the real capture streams. Consider GPU acceleration only when measured throughput or latency misses the handset budget. Keep CPU/GPU comparisons against the same reference cases.

## Export and compatibility

1. Render the scene-linear result to an SDR JPEG with highlight roll-off and stable local contrast. Orientation, color space and dimensions must survive export. Approve this base as a photograph on the handset before building any gain map on it. Publish once the write completes, and clean up unfinished outputs on failure.
2. Render an HDR rendition from the same aligned scene. Encode a single Ultra HDR JPEG with the display-ready SDR image as the base and a compatible gain map for the HDR rendition. Use [libultrahdr](https://github.com/google/libultrahdr) so encoding is available below Android 14. Verify the library's pinned version, Android ABI support and notices when integrating it. The gain map is a per-pixel ratio of linear luminance between the two renditions, single-channel by preference, and the HDR rendition takes the base's color profile and resolution, so every pixel's chromaticity comes from the base: keep hue and some headroom in SDR highlights wherever the HDR rendition should show color, and derive both renditions from one scene-linear result with a fixed relationship rather than two unrelated looks. Declare the target display peak brightness in nits when encoding; the library otherwise assumes the peak of the HDR intent's transfer function, 10 000 nits for linear or PQ input, which leaves the gain map almost unapplied on real displays. Read the gain map metadata back from the file, because the requested minimum and maximum content boost are a recommendation the library may change.
3. Check that an SDR-only decoder sees the intended base JPEG and that an Ultra HDR decoder recognizes the gain map. Decode with the library's decoder at display boosts of 1, 2, 4 and 8 and compare each with an intended render for that boost: at 1 the result must equal the base within JPEG error, at the declared maximum content boost the linear luminance must match the intended HDR rendition, and intermediate boosts must fall between. Test actual gallery and sharing behavior on the Huawei and a compatible HDR viewer. Treat metadata stripping by downstream viewers or sharing services as a compatibility result.

Store sample single-frame DNGs as diagnostics. The future editable merged master needs its own linear image encoding and validation in independent RAW editors. A single-frame Android DngCreator export represents one captured RAW frame.

## Verification metrics

Each outcome below is verified on its own; passing one does not imply another. Compare in linear space before tone mapping, with fixed, versioned tone curves and patches recorded in the fixture metadata.

| Outcome | Measurement | Threshold |
| --- | --- | --- |
| HDR merge, highlights | In a patch that is at least 99% clipped in the long-only stack, the merged linear value against the short-frame stack mean. | Within ±10%, with at most 1% clipped pixels in the merge. |
| HDR merge, shadows | In a dark patch unsaturated in every frame, the standard deviation of the merged linear value against a single long frame, with at least four long frames merged. | At most 0.8× the single-frame deviation, and a mean within ±5% of it, so noise falls without a bias. |
| HDR merge, motion | On the moving-target fixture, inside the motion mask and outside a 2 px border. | Equal to the chosen reference exposure within quantization, with no double edges elsewhere. |
| Bracket transitions | Across the boundary between short-only and long-only usable ranges. | Mean difference within 2% across the boundary and no noise step above 20%. |
| SDR base | The exported JPEG decoded by a plain decoder, compared with the approved SDR render. | PSNR at least 40 dB; orientation, dimensions and color profile preserved; at most 0.1% of pixels at the maximum code where the short bracket is unsaturated; hue preserved in highlights. |
| Ultra HDR reconstruction | Decoded at display boosts 1, 2, 4 and 8. | Boost 1 equals the base within JPEG error; at the declared content boost the linear luminance matches the intended rendition within 10%; intermediate boosts fall between; metadata read back matches the declared values. |
| Viewer behavior | A reference Ultra HDR file next to its plain base in the Huawei Gallery at maximum brightness, then in a known HDR viewer. | A visible brightness difference in the highlights. None means the viewer ignores gain maps; record it and defer the deliverable. |
| CFA phase | Red and blue target patches in a RAW frame. | Red-filtered sites read at least 3× the blue-filtered sites on red, and at most one third on blue. Otherwise the declared CFA is wrong and the RAW mode is gated or remapped; a DNG that merely matches its own metadata proves nothing about color. |

The viewer check needs no app code: push a reference Ultra HDR JPEG and its plain base to the phone during milestone 0 and compare them in the stock Gallery. If the Gallery shows no difference, milestone 4 is deferred until a viewer on a display the owner uses applies gain maps.

## Reference fixtures and checks

| Fixture | What to verify |
| --- | --- |
| Generated linear step chart with known exposures, noise and clipping | Exposure normalization, near-black bias, expected radiance, dropping invalid frames, and smooth bracket transitions. |
| Shifted bracket and moving bright target | Subpixel registration or clean rejection, deghosting, and no false color from CFA phase errors. |
| Dark stacks and known hot pixels | Noise improvement against the short reference, dark-current behavior, and point-source preservation. |
| Lit signage and deep stationary shadows | Highlight detail from the short bracket and shadow improvement from the long bracket. Use fixed comparison renders and inspect full-resolution edges and color. |
| Timed moving light and flowing water | Visible trail gaps versus timestamp coverage, stable background, blur extent, and absence of color fringes. |
| SDR and HDR reference exports | Correct plain JPEG decoding, gain-map detection and reconstruction at boosts 1, 2, 4 and 8, color profile, orientation, and successful publication. |
| Red and blue color target under known illumination | Declared CFA phase against the pixel data, before any DNG or merge is trusted. |

References

- [Google HDR+ with bracketing](https://research.google/blog/hdr-with-bracketing-on-pixel-phones/)
- [Burst photography for high dynamic range and low-light imaging](https://research.google/pubs/burst-photography-for-high-dynamic-range-and-low-light-imaging-on-mobile-cameras/)
- [Computational long-exposure mobile photography](https://motion-mode.github.io/)
- [Android Ultra HDR support](https://developer.android.com/media/grow/ultra-hdr)
- [Ultra HDR format: gain map equations and metadata](https://developer.android.com/media/platform/hdr-image-format)
- [libultrahdr encoder and decoder API](https://github.com/google/libultrahdr/blob/main/ultrahdr_api.h)
