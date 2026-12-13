# Qualifying a camera configuration

The launcher offers a capture trial for each mode before the handset passes its checks. A trial can produce a JPEG and export evidence. To qualify a mode, use the same camera, lens, firmware, stream, preview configuration and request settings for the trials and for regular capture. The app checks this identity when it imports the record and again during a shot.

Declare limits before collecting acceptance runs. Use a 60-second window for both the cold run and the warm repeat. Suggested starting limits to review for the device are 256,000 KiB of observed process PSS, five seconds for rendering and SDR publication combined, and at most 10% loss from the accepted output for repeating captures. For HDR, count settling frames as unavailable to the output and set a separate limit. Set the minimum number of usable frames from the measured stream rate and the intended motion or noise requirement. Keep the declared limits and references to the original trial reports alongside the acceptance record.

1. Follow [the handset runbook](handset-runbook.md) for delivery, response and recovery. Start with the smallest stream that yields the intended photograph. Choose the mode on the launcher and use **Camera options → Advanced capture** for the acceptance trials so they exercise the same acquisition and processing as a qualified capture.
2. For each 60-second run, save an SDR JPEG, check the result in Gallery, then export the report. Saving before export includes the encode and publication measurements. The report includes the peak observed process PSS during capture and export, the finish time, dropped output frames and a unique capture identifier. Record any latency or memory limitation separately.
3. Assemble the mode's measured scene observations in a local JSON file. All booleans are results of the physical tests. Keep the referenced evidence so the results can be reproduced. The example below is a template with failing placeholders.
4. Package the actual reports and observations. Copy the resulting JSON to the device and choose **Camera options → Import validation record**. The app checks the thresholds and publishes a reason if the evidence is insufficient.

```sh
tools/make-acceptance.py cold.json warm.json observations.json acceptance.json
```

```json
{
  "limits": {
    "minimumFrames": 300,
    "maximumDropFraction": 0.10,
    "maximumPssKb": 256000,
    "maximumFinishNs": 5000000000
  },
  "stopAndReopen": false,
  "sdrDelivery": false,
  "integrationRequired": false,
  "ultraHdrFileAndDisplayPassed": false,
  "scene": {
    "evidenceId": "",
    "stableColor": false,
    "longExposureScenePassed": false
  }
}
```

For **Long Exposure**, compare brightness and blur extent against a continuous reference. Use `longExposureScenePassed` for the combined observation. Creative averaging can qualify with `integrationRequired` false. For a physical integration claim, set it true and include timing witnesses and held-out response measurements for the processed stream.

For **Light Trails**, set `integrationRequired` true. Add a `scene.trails` object with `speedPixelsPerSecond`, `maximumGapNs`, `measuredBreakPixels`, `maximumBreakPixels`, `falseTrailPixels` and `allowedFalsePixels`. Measure on the actual photo output size. A starting visible-break tolerance is one output pixel. Include stationary tests at the production frame count and repeat the moving-light run with the same threshold, size and lighting. The capture trial allows threshold adjustment. The approved threshold is part of the profile identity.

Any physical integration claim needs a `shutterWitnesses` array. Each entry gives `reportedNs`, `effectiveNs`, and `uncertaintyNs` for one distinct applied duration. Use the timed moving-light measurement and its uncertainty for each setting used. The app measures gaps and coverage from accepted frames. It rejects applied durations absent from the witness list.

For **Night HDR**, set `integrationRequired` true. Before accepting a RAW profile, import its measured calibration. Open an initial trial with the intended stream, preview setup, short/long settings and ISO and export its report. Take light and covered-lens ladders at the same settings. Use `tools/analyze-ladder.py` to compare fixed CFA patches after dark subtraction. Select the qualifying levels and use independently measured shutter timing. Produce the calibration JSON with `schema: 1`, `kind: "raw-calibration"`, the initial trial's `profileIdentity`, `shutterWitnesses`, and `rawLevels`. Each raw level gives `reportedNs`, `iso`, the four covered-lens `darkCodes`, and the four measured `saturationCodes`, ordered by sensor parity from top left to bottom right. Import it via **Import validation record**. Subsequent trial reports include a calibration digest in their identity. Copy the same witnesses and raw levels into the observations and record whether independent dark and color checks passed in `scene.rawCalibrationPassed`.

For processed HDR, run held-out exposures, shifted illumination and changed-context charts. Add a `scene.processedResponse` array of `short`, `long`, and `contextChanged` linear patch values using the app's provisional transfer. Verify the trials against all response gates before enabling this recipe. For AE compensation, compare gain and shutter separately and keep the exact exposure compensation settings used during validation.

The normal Night HDR shutter requests both levels by default. On a camera with only AE compensation, Advanced capture initially selects the short-only control. When negative compensation is available, bracketed capture defaults to a darker short level and 0 EV for the brighter level. You can select a bracketed run in the capture screen. The capture timer starts when the initial level settles. A settled level needs at least three matching frames spanning 300 ms at fixed reported shutter and within 5% of the initial ISO in that streak. The first accepted exposure and gain then serve as the reference for that bracket. When a short block has usable frames but falls short of its target after 2.5 seconds, the capture moves on to the long level and records the transition in `aeShortBlockTimeouts`. If no usable long frames arrive, the result may contain the short stack alone. The report records `shortStackFallback`, and the acceptance tool rejects that result for bracketed qualification. Run **Short-only control** to validate the short recipe itself.

For processed compensation brackets, **Camera options → Compare HDR** captures all twelve linear files in one ZIP. Supply the preselected shadow and highlight rectangles in unrotated sensor coordinates (left, top, width, height). Check that the regions and edges align throughout the series.

```sh
tools/compare-hdr.py --bundle Shutterweave-HDR-123.zip --shadow X Y W H --highlight X Y W H
```

The tool rejects partial sets, fallback images, changed stream identities and more than 5% spread in shutter or ISO at either compensation level. The spread limit is a screening choice for comparing runs. Each capture still requires its original settling checks. The highlight summary measures normalized adjacent-pixel contrast on identical valid short and merged pixels where all four long-only masks lack support. Missing long support can also indicate failed alignment. Inspect aligned crops for actual clipping and detail. These statistics cannot independently qualify a mode.

For bracketed HDR, collect four independent runs each of **Bracketed stack**, **Short-only control**, and **Long-only control** at the same capture window. Select and record highlight and shadow coordinates before comparing. Export the linear comparison bundles, then run the temporal noise test using the same registered shadow crop in every bundle. Compare highlight detail, color, motion and shadow texture on the same crop and render. The AE long-only control can use a different reference brightness. Match the patch means before judging noise or texture.

```sh
tools/compare-hdr.py --shadow X Y W H \
  --bracketed bracket-{1,2,3,4}.zip --short-only short-{1,2,3,4}.zip \
  --long-only long-{1,2,3,4}.zip
```

Add `scene.hdr` with `repeatsPerRecipe`, `highlightEdgeRetained`, `shadowTextureRetained`, `colorAndMotionPassed` and the measured `shadowNoiseRatios`. Both ratios must be at most 0.8. If brackets offer no meaningful benefit, record `shortOnlyMeetsGoal` and use the short-only recipe in the acceptance runs.

Keep `ultraHdrFileAndDisplayPassed` false until the actual export preserves the SDR base, passes independent gain-map reconstruction, and shows the expected highlight boost on a compatible display. Report Huawei Gallery behavior and sharing retention separately. SDR JPEG remains available.

Check the gain map against a separately saved SDR JPEG using `djpeg` from libjpeg-turbo. Coordinates refer to the oriented JPEG. Choose unchanged and boosted interior patches before measuring.

```sh
tools/verify-ultrahdr.py shot-hdr.jpg --sdr shot-sdr.jpg --patch X Y --patch X2 Y2
```

The check verifies the MPF directory, XMP gain metadata, ISO metadata markers, ordinary base decode and patch reconstruction. The ISO marker check does not independently validate every ISO field. Keep the 1×, 2× and 4× measurements with the known-good fixture comparison and record the actual gallery and share results.
