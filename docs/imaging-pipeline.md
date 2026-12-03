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

Use the scene-linear checks in the fixture table before tone mapping. A well-formed gain map can amplify a poor merge, and a poor SDR tone curve can hide a good one. Retain a linear reference and approve the SDR and HDR render intents independently. Align both intents in pixel geometry and orientation and declare their transfer, primaries and SDR white reference in the codec inputs.

### SDR fallback

Render and approve a standalone SDR JPEG first. Decode it in a plain JPEG path and inspect fixed crops for legible bright detail, shadow texture, natural color, halos and black crush at normal brightness and full resolution. Verify orientation, dimensions and ICC interpretation with an asymmetric color fixture. In MediaStore, keep the entry pending during the write and publish only after it completes. Inject an interrupted write and fail the test if a partial file becomes visible or a failed shot leaves a stale pending entry. See [MediaStore pending status](https://developer.android.com/reference/android/provider/MediaStore.MediaColumns#IS_PENDING).

### Ultra HDR file and reconstruction

Use a pinned [libultrahdr](https://github.com/google/libultrahdr) build as a candidate for encoding below API 34. Confirm the handset ABI and minimum API with a tiny offline encode/decode smoke test before integrating native packaging. Use the entry point that accepts the approved compressed SDR JPEG and the aligned HDR intent so the gain is derived against that decoded base. Choose and record the interchange profile and metadata emitted by the pinned build. Keep standalone SDR available if encoding, memory or compatibility fails.

1. Open the resulting Ultra HDR JPEG in a plain decoder. Compare the decoded primary pixels against the approved standalone JPEG with the same decoder and color settings. Require identical output for the preserved-JPEG path, with correct orientation, dimensions and profile. This test checks SDR even on a machine that cannot display HDR.
2. Check that an independent parser or decoder finds the expected gain map, valid directory and metadata, and sensible finite gain bounds, offsets, gamma and capacity limits for the selected profile. A successful decode by the encoder's own library is only a smoke test. Save the plain control and a deliberately missing or damaged map fixture that still decodes as SDR and must fail the HDR check.
3. Independently reconstruct linear output from the decoded base, map and format metadata at SDR, intermediate and full headroom. Compare intermediate output to the spec's adapted rendition and full-headroom output to the intended HDR render. For a neutral interior patch with linear SDR value 0.5, gain 4, zero offsets and capacity endpoints 1× and 4×, the expected values at display boosts 1×, 2× and 4× are 0.5, 1.0 and 2.0. The halfway log-capacity weight at 2× gives gain √4. Include a neutral control patch with gain 1, a non-default gamma/offset fixture, fine edges and colored highlights. Start with 5% relative tolerance on the nonblack interior test patches after JPEG compression, and require spatial alignment, no unexpected clipping or color fringe, and monotonic adapted highlights in the real render. See the [Ultra HDR reconstruction equations](https://developer.android.com/media/platform/hdr-image-format#display).

### Actual viewers and sharing

Before building the encoder integration, copy a known-good Ultra HDR fixture and its plain SDR base onto the Huawei and a known compatible HDR device. Use a fixture with unchanged midtones and clearly boosted small highlights. Open both in the intended gallery and controlled HDR viewer under the same settings. Record viewer and OS versions, display mode and actual HDR headroom where measurable. On Android 14 and later the controlled app can check gain-map decode, enable HDR in its window and report display HDR/SDR ratio where available. A detected map, a display capability flag or an SDR-tonemapped screenshot cannot establish visible HDR reproduction. Use a repeatable visual comparison with the SDR control, or measure patch luminance relative to an unchanged SDR-white patch. If the known-good fixture cannot show a difference, mark HDR viewing unsupported or inconclusive for that viewer and keep SDR as the handset delivery path until resolved.

Repeat the test with the actual export on both devices. Exercise the intended share route to a test receiver and verify the received file's bytes or re-run the plain and gain-map decodes after transformation. Record SDR decode, gain-map retention and visible HDR as separate observations. A gallery showing the SDR base or a share route removing the map is a compatibility result. See [Android Ultra HDR display requirements](https://developer.android.com/media/grow/ultra-hdr/display) and [display headroom APIs](https://developer.android.com/reference/android/view/Display#getHdrSdrRatio()).

Store sample single-frame DNGs as diagnostics. An editable merged master needs its own linear image encoding and validation in independent RAW editors.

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
