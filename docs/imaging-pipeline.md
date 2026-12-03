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
- Use a sharp short exposure as the HDR registration and motion reference. Start by checking tripod stability on downsampled luminance and estimating a small translation from textured static patches. Reject unreliable registration. Align using a Bayer-aware transform or demosaic before applying arbitrary shifts to avoid mixing CFA sites. Treat moving subjects and large alignment errors as a distinct acceptance case. In Night HDR, use a motion mask and an appropriate single reference exposure in moving regions as a first deghosting strategy.
- Validate color against a known target in representative illumination. Start with a verified RAW color conversion and fixed per-shot white balance. If vendor RAW metadata produces an incorrect CFA or color pipeline, gate that RAW mode or add a measured calibration for the specific sensor before enabling it.

## Accumulation and rendering

For Night HDR, accumulate a mean and confidence statistics per exposure group. Map each group's valid signal to a common radiance scale using calibrated exposure. Reject saturated and unusably dark samples or reduce their weights near those limits. Fuse overlapping usable bracket values with inverse-variance weights when calibrated, and fall back to conservative exposure weights when confidence is lower. Apply the motion mask before selecting the final pixel contribution.

For Long Exposure, integrate the scene over time using an exposure-weighted average of accepted exposure-normalized frames. Apply stable brightness rendering after integration. Moving subjects in this mode provide the intended blur. For Light Trails, compare each frame to a stable background and accumulate bright transient contributions with a maximum or lighten combine. Use a threshold above the measured noise floor, and preserve color by preferring the selected bright contribution over independent maxima of unrelated RGB channels. Record accepted coverage for both modes.

Keep CPU processing deterministic with representative desktop fixtures and a bounded frame pool on the phone. Process and drop frames explicitly when the queue fills. Never keep a whole burst of full-resolution buffers in memory. A single 12 MP RAW16 frame costs roughly 24 MB before row padding, and one float RGB buffer at that resolution costs roughly 144 MB. Use a preview pyramid, compact bracket sums, tiling or disk spill as appropriate, and measure peak memory and throughput with the real capture streams. Consider GPU acceleration only when measured throughput or latency misses the handset budget. Keep CPU/GPU comparisons against the same reference cases.

## Export and compatibility

1. Render the scene-linear result to an SDR JPEG with highlight roll-off and stable local contrast. Orientation, color space and dimensions must survive export. Publish once the write completes, and clean up unfinished outputs on failure.
2. Render an HDR rendition from the same aligned scene. Encode a single Ultra HDR JPEG with the display-ready SDR image as the base and a compatible gain map for the HDR rendition. Use [libultrahdr](https://github.com/google/libultrahdr) so encoding is available below Android 14. Verify the library's pinned version, Android ABI support and notices when integrating it.
3. Check that an SDR-only decoder sees the intended base JPEG and that an Ultra HDR decoder recognizes the gain map. Compare reconstructed HDR against the intended HDR render at representative display headroom settings. Test actual gallery and sharing behavior on the Huawei and a compatible HDR viewer. Treat metadata stripping by downstream viewers or sharing services as a compatibility result.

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
