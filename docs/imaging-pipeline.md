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

Keep CPU processing deterministic with representative desktop fixtures and a bounded frame pool on the phone. Process and drop frames explicitly when the queue fills. Never keep a whole burst of full-resolution buffers in memory. Use a preview pyramid, compact bracket sums and tiling as appropriate, and measure peak memory and throughput with the real capture streams. Consider GPU acceleration only when measured throughput or latency misses the handset budget. Keep CPU/GPU comparisons against the same reference cases.

### Memory and throughput budget

Size the budget for the RAW mode the handset actually delivers, not for 12 MP. Many Huawei main sensors are 40 to 50 MP with binned modes near 12.5 MP, and on a 2018 [P20 Pro](https://github.com/KillerInk/FreeDcam/blob/master/Camera1Parameters/huawei_p20pro.txt) the only RAW stream was a 7296×5472 vendor stream. The table assumes:

- RAW16 at 2 bytes per sample, and four ImageReader buffers, one owned copy and one reference frame during capture.
- Two exposure groups with accumulators of 8 bytes per sample (float sum and sum of squares) or 6 bytes (float sum and 16-bit count).
- Float RGB at 12 bytes per pixel. Ultra HDR encoder inputs as half-float RGBA plus RGBA8888 (12 bytes per pixel), or as P010 plus 8-bit YUV 4:2:0 (4.5 bytes per pixel).
- Accumulation traffic of about 18 bytes per pixel per frame: read each RAW sample, then read and write the 8-byte accumulators.
- Megabytes of 10^6 bytes. Row padding, HAL buffers and the rest of the app are extra.

| RAW mode | RAW16 frame | Capture peak | Float RGB | Encoder inputs | Accumulation traffic at 1, 4, 10 fps | 60 s of RAW at 1 fps |
| --- | --- | --- | --- | --- | --- | --- |
| 12.6 MP, 4096×3072 | 25 MB | 302–352 MB | 151 MB | 151 MB, or 57 MB as P010 | 0.23, 0.9, 2.3 GB/s | 1.5 GB |
| 39.9 MP, 7296×5472 | 80 MB | 958–1,118 MB | 479 MB | 479 MB, or 180 MB as P010 | 0.72, 2.9, 7.2 GB/s | 4.8 GB |
| 50.3 MP, 8192×6144 | 101 MB | 1,208–1,409 MB | 604 MB | 604 MB, or 226 MB as P010 | 0.91, 3.6, 9.1 GB/s | 6.0 GB |

Consequences for the design:

- A whole-frame render that holds the accumulators, float RGB and half-float encoder inputs at once needs about 1.4 to 1.6 GB at 40 MP and 1.8 to 2.0 GB at 50 MP, against 0.45 to 0.5 GB at 12.6 MP. At 40 to 50 MP, use a binned mode when the probe shows that it delivers real RAW. Otherwise accumulate and render in tiles or bands, release accumulators as the render consumes them, and pass P010 and YUV inputs to the encoder.
- Android's `ByteBuffer.allocateDirect` allocates a non-movable array on the Java heap ([DirectByteBuffer](https://android.googlesource.com/platform/libcore/+/refs/heads/main/ojluni/src/main/java/java/nio/DirectByteBuffer.java)), so Kotlin arrays and direct buffers both count against the per-app limit from `ActivityManager.getMemoryClass()` or `getLargeMemoryClass()`. Full-resolution accumulators for 40 to 50 MP therefore need native allocation in the C++ core from the first on-device merge, not only once profiling shows a speed problem. Record both memory classes, plus `MemoryInfo.totalMem` and `availMem` with the camera open, in the probe report.
- Disk spill is not a general fallback: 60 s of RAW at 1 fps is 1.5 to 6.0 GB.
- Fix the memory budget before a run, starting at half of `availMem` measured with the camera open, and fail runs that exceed it.

The smallest decisive handset experiment runs a 60 s repeating capture at the probe's chosen RAW size and the cadence a mode needs. It copies each frame into native memory and updates two accumulator sets in a native loop. Measure processing time per frame, peak PSS, Java heap use, dropped frames and thermal status. Processing time above the frame interval means a binned mode, a lower cadence, or a GPU path. Peak PSS above the budget means tiles or a binned mode. Dropped frames at an unchanged processing time point to the camera stream rather than the processor.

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
