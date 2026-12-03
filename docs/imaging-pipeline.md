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
- For YUV unpack declared strides and range. Convert using the known or verified color matrix and transfer behavior. Establish a stable approximate response curve from test sequences before merging processed brackets. If a useful overlap or stable response is absent, permit creative stacking where it works and leave Night HDR unavailable for the configuration. In the darkest region of interest, the per-frame noise must span at least one output code or averaging cannot recover the signal; with only 2.55 codes per 1% of white in an 8-bit linear output, a gamma-encoded output with a verified inverse suits faint shadows better than a linear contrast curve.
- Use a sharp short exposure as the HDR registration and motion reference. Start by checking tripod stability on downsampled luminance and estimating a small translation from textured static patches. Reject unreliable registration. Align using a Bayer-aware transform or demosaic before applying arbitrary shifts to avoid mixing CFA sites. Treat moving subjects and large alignment errors as a distinct acceptance case. In Night HDR, use a motion mask and an appropriate single reference exposure in moving regions as a first deghosting strategy.
- Validate color against a known target in representative illumination. Start with a verified RAW color conversion and fixed per-shot white balance. If vendor RAW metadata produces an incorrect CFA or color pipeline, gate that RAW mode or add a measured calibration for the specific sensor before enabling it.

## Accumulation and rendering

For Night HDR, accumulate a mean and confidence statistics per exposure group. Map each group's valid signal to a common radiance scale using calibrated exposure. Reject saturated and unusably dark samples or reduce their weights near those limits. Fuse overlapping usable bracket values with inverse-variance weights when calibrated, and fall back to conservative exposure weights when confidence is lower. Apply the motion mask before selecting the final pixel contribution.

For Long Exposure, integrate the scene over time using an exposure-weighted average of accepted exposure-normalized frames. Apply stable brightness rendering after integration. Moving subjects in this mode provide the intended blur. For Light Trails, compare each frame to a stable background and accumulate bright transient contributions with a maximum or lighten combine. Use a threshold above the measured noise floor, and preserve color by preferring the selected bright contribution over independent maxima of unrelated RGB channels. Record accepted coverage for both modes.

Keep CPU processing deterministic with representative desktop fixtures and a bounded frame pool on the phone. Process and drop frames explicitly when the queue fills. Never keep a whole burst of full-resolution buffers in memory. Use a preview pyramid, compact bracket sums and tiling as appropriate, and measure peak memory and throughput with the real capture streams. Consider GPU acceleration only when measured throughput or latency misses the handset budget. Keep CPU/GPU comparisons against the same reference cases.

## Throughput, memory and resolution budget

### Budget at plausible resolutions

Assumptions: RAW16 at 2 bytes per pixel before row padding; YUV_420_888 at 1.5 bytes per pixel; accumulators kept in the Bayer domain as a float32 sum and a float32 sum of squares, 8 bytes per pixel; a demosaiced float32 RGB buffer at 12 bytes per pixel; an ImageReader depth of three; two bracket groups held at once. Sizes follow RAW outputs published for Huawei sensors (50 MP 8192×6144, 40 MP 7296×5472, 12.5 MP 4096×3072, 12 MP 3968×2976).

| Output size | Pixels | One RAW16 frame | Bayer accumulator | Float RGB buffer | Peak, two-bracket capture |
| --- | --- | --- | --- | --- | --- |
| 50 MP | 50.3 M | 101 MB | 403 MB | 604 MB | about 1.9 GB |
| 40 MP | 39.9 M | 80 MB | 319 MB | 479 MB | about 1.5 GB |
| 12.5 MP | 12.6 M | 25 MB | 101 MB | 151 MB | about 0.48 GB |
| 12 MP | 11.8 M | 24 MB | 95 MB | 142 MB | about 0.45 GB |

Peak is three reader buffers, two accumulators, one float32 Bayer working plane and the demosaiced render, before the preview pyramid and the JPEG encoder. Tiling the demosaic removes the render buffer but not the accumulators. Two float RGB accumulators would be three times larger than the Bayer ones, which is why sums stay in the Bayer domain until rendering.

Memory traffic is about 18 bytes per pixel per accumulated frame (read the frame, read and write two accumulators):

| Output size | Per frame | At 1 frame/s | At 10 frames/s | At 30 frames/s | One-core CPU time per frame |
| --- | --- | --- | --- | --- | --- |
| 50 MP | 906 MB | 0.9 GB/s | 9.1 GB/s | 27 GB/s | 0.2 to 0.8 s |
| 12.5 MP | 226 MB | 0.23 GB/s | 2.3 GB/s | 6.8 GB/s | 50 to 200 ms |

The CPU range assumes 10 cycles per pixel vectorized and 40 scalar on a 2.5 GHz core; it is a floor for planning, not a measurement. Streaming a 50 MP RAW stream at video rates is beyond a phone's memory bus shared with the ISP and GPU; at one frame per second both sizes fit. Disk spill cannot replace accumulators at full resolution: 60 frames of 50 MP RAW16 are 6.0 GB, 3.8 GB as RAW10, against 1.5 GB for binned 12.5 MP. Spill only downsampled preview tiles or a few diagnostic frames.

### Decide the output resolution from measurements

The API's default sensor mode is usually binned "in order to improve low light performance", and the unbinned mode is a separate stream map. Combining four pixels roughly doubles read-noise-limited SNR and quarters the data, so the binned size is the better default for night scenes unless measurements show otherwise. During milestone 1, stream each candidate size into a trivial accumulator for 60 s and record consumed frames, dropped frames, milliseconds per frame and peak proportional set size. Choose the largest size that is consumed without drops at the planned frame rate and keeps peak memory under the budget derived from the table above; treat full resolution as a daytime option until then.

### Frame length and read noise

The tradeoff above can be quantified. For a 60 s window, gapless, with 2 e⁻ of read noise per frame, the SNR of a stack of N short frames relative to one 60 s exposure is √((60·R + 4) / (60·R + N·4)) for a scene rate R per pixel:

| Scene rate per pixel | 1/30 s frames | 1/8 s frames | 1 s frames | 4 s frames | 15 s frames |
| --- | --- | --- | --- | --- | --- |
| 20 e⁻/s, lit city surfaces | 0.38 | 0.62 | 0.91 | 0.98 | 1.00 |
| 5 e⁻/s | 0.20 | 0.37 | 0.75 | 0.92 | 0.98 |
| 1 e⁻/s, city sky | 0.09 | 0.18 | 0.46 | 0.73 | 0.92 |
| 0.3 e⁻/s, dark site | 0.06 | 0.11 | 0.29 | 0.53 | 0.80 |

In deep shadows, 1 s frames reach about half the SNR of one long exposure and 4 s frames recover most of it. The longest honored frame therefore matters more than the frame count: a verified 4 to 15 s frame is worth 1.2 to 2 times the shadow SNR of 1 s frames in city-sky and darker conditions, while on lit surfaces it adds little. Stacking keeps log2(60 s / t) stops of highlight headroom over a single 60 s exposure and adds half a stop of dynamic range per doubling of the frame count: with 60 frames that is 5.9 stops of headroom and 13.9 stops of range for a 4000 e⁻ full well. Gaps scale every frame count by the duty cycle.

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
