#!/usr/bin/env python3
"""Compare fixed-gain RAW light and covered-lens ladders by sampled CFA patch."""
import argparse
from collections import defaultdict
import json
from pathlib import Path
import re
from statistics import median, quantiles


STREAM_FIELDS = ("model", "firmwareDigest", "camera", "format", "width", "height",
                 "previewWidth", "previewHeight", "cfaArrangement", "activePhysicalIds",
                 "activePhysicalIdMissing")


def validate_reports(light, dark):
    if any(light.get(key) != dark.get(key) for key in STREAM_FIELDS):
        raise ValueError("Light and dark runs must use the same camera, size, preview and CFA")
    if light.get("pattern") != dark.get("pattern"):
        raise ValueError("Use the same request pattern for light and covered-lens ladders")
    for report in (light, dark):
        if report.get("schema") != 1 or report.get("format") != "RAW_SENSOR" or report.get("pattern") not in {"manual_ladder", "repeating_manual_ladder"}:
            raise ValueError("Expected version 1 manual RAW exposure ladder reports")
        if not report.get("configured") or not report.get("pairedDelivery"):
            raise ValueError("Both ladders must configure and deliver matched frames")
        if any(report.get(key) for key in ("captureStartMismatch", "captureStartMissing", "physicalLensSwitchObserved",
                                          "frameRecordsOmitted", "injectedImagesDiscarded", "injectedResultsDiscarded", "debugSlowConsumer")):
            raise ValueError("Discard timing mismatches, missing data or deliberately perturbed ladder trials")


def groups(report):
    result = defaultdict(list)
    for frame in report["frames"]:
        tag = re.fullmatch(r"block-(\d+)-frame-\d+:sample", frame["tag"])
        if not tag:
            continue
        if frame.get("requestedIso") != frame.get("sensitivity"):
            raise ValueError("The applied gain must match the fixed gain request")
        result[int(tag[1])].append(frame)
    if len(result) < 3 or any(len(frames) < 4 for frames in result.values()):
        raise ValueError("Collect four settled samples per distinct setting and return to the short setting")
    return dict(sorted(result.items()))


def exposure(frames):
    settings = {(f["requestedExposureNs"], f["exposureNs"], f["sensitivity"]) for f in frames}
    if len(settings) != 1:
        raise ValueError("Requested or applied exposure or gain drifted within a settled block")
    return next(iter(settings))


def samples(frame):
    for patch in frame.get("gridPatchSites", []):
        rect = tuple(patch[field] for field in ("sampleLeft", "sampleTop", "sampleRightExclusive", "sampleBottomExclusive"))
        for site in patch["sites"]:
            if site["count"] >= 4:
                yield rect + (site["site"],), site


def corrected(report, light_frames, dark_frames):
    bright = [dict(samples(frame)) for frame in light_frames]
    dark = [dict(samples(frame)) for frame in dark_frames]
    common = set.intersection(*(set(patch) for patch in bright + dark))
    for key in sorted(common):
        levels = [patch[key] for patch in bright]
        covered = [patch[key] for patch in dark]
        whites = [f.get("dynamicWhiteLevel", report["staticWhiteLevel"]) for f in light_frames]
        if any(p["max"] >= white * .99 or p["min"] == 0 for p, white in zip(levels, whites)):
            continue
        pedestal = median(p["median"] for p in covered)
        variation = max(1, max(p["q3"] for p in covered) - min(p["q1"] for p in covered))
        values = [p["median"] - pedestal for p in levels]
        if median(values) <= 3 * variation:
            continue
        yield key, values


def analyze(light, dark):
    validate_reports(light, dark)
    light_groups, dark_groups = groups(light), groups(dark)
    if light_groups.keys() != dark_groups.keys():
        raise ValueError("The dark ladder must repeat the light ladder's settings")
    blocks = list(light_groups)
    levels = [exposure(light_groups[block]) for block in blocks]
    if levels[0] != levels[-1] or len({level[2] for level in levels}) != 1:
        raise ValueError("Expected fixed ISO and a return to the first applied level")
    corrected_blocks = []
    for block, level in zip(blocks, levels):
        if exposure(dark_groups[block]) != level:
            raise ValueError("A covered-lens block does not match the applied light exposure and gain")
        corrected_blocks.append(dict(corrected(light, light_groups[block], dark_groups[block])))
    first, revisit = corrected_blocks[0], corrected_blocks[-1]
    drift = [abs(median(revisit[key]) / median(first[key]) - 1) for key in sorted(first.keys() & revisit.keys())]
    revisited = len(drift) >= 4 and max(drift) <= .10
    comparisons = []
    for index in range(1, len(levels) - 1):
        short, long = levels[index - 1], levels[index]
        a, b = corrected_blocks[index - 1:index + 1]
        applied = long[1] / short[1]
        patches = []
        for key in sorted(a.keys() & b.keys()):
            ratio = median(b[key]) / median(a[key])
            separated = quantiles(a[key], method="inclusive")[2] < quantiles(b[key], method="inclusive")[0]
            patches.append(dict(bounds=key[:4], site=key[4], pixelRatio=ratio, bandsSeparated=separated,
                                withinTolerance=applied > 1 and abs(ratio / applied - 1) <= .15))
        accepted = revisited and len(patches) >= 4 and all(p["bandsSeparated"] and p["withinTolerance"] for p in patches)
        comparisons.append(dict(shortRequestedNs=short[0], longRequestedNs=long[0], shortReportedNs=short[1],
                                longReportedNs=long[1], requestedRatio=long[0] / short[0], reportedRatio=applied,
                                patches=patches, passed=accepted))
    return dict(schema=1, baselineRevisitPassed=revisited, baselineMaxDrift=max(drift, default=None),
                comparisons=comparisons, responsePassed=any(c["passed"] for c in comparisons),
                physicalTiming="unverified")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("light", type=Path)
    parser.add_argument("dark", type=Path)
    args = parser.parse_args()
    try:
        light = json.loads(args.light.read_text(encoding="utf-8"))
        dark = json.loads(args.dark.read_text(encoding="utf-8"))
        print(json.dumps(analyze(light, dark), indent=2, allow_nan=False))
    except (KeyError, TypeError, ValueError, ZeroDivisionError, OSError) as error:
        parser.exit(2, f"Cannot analyze light and dark ladders: {error}\n")


if __name__ == "__main__":
    main()
