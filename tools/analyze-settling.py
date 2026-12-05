#!/usr/bin/env python3
"""Check tagged exposure switches against independently measured steady patch bands."""
import argparse
from collections import defaultdict
import json
from pathlib import Path
import re
from statistics import median


def setup(report):
    return tuple(report.get(k) for k in ("model", "firmwareDigest", "camera", "format", "width",
                                         "height", "previewWidth", "previewHeight", "activePhysicalIds"))


def sites(frame):
    return {item["site"]: item["median"] for item in frame.get("centerHalfPatchSites", []) if item["count"] >= 4}


def compare(steady, switches):
    if setup(steady) != setup(switches):
        raise ValueError("Steady and switching reports must use the same stream and physical lens")
    for report in (steady, switches):
        if not report.get("pairedDelivery") or any(report.get(key) for key in
                ("captureStartMissing", "captureStartMismatch", "physicalLensSwitchObserved",
                 "injectedImagesDiscarded", "injectedResultsDiscarded", "debugSlowConsumer")):
            raise ValueError("Use matched sequences without timing defects or injected loss")
    baselines = defaultdict(list)
    for frame in steady["frames"]:
        if frame.get("tag", "").endswith(":sample"):
            level = frame["requestedExposureNs"], frame["requestedIso"]
            baselines[level].append(frame)
    if len(baselines) < 2:
        raise ValueError("Provide a manual ladder with both tested steady exposure levels")

    observations = []
    for frame in sorted(switches["frames"], key=lambda item: item["frame"]):
        level = frame["requestedExposureNs"], frame["requestedIso"]
        reference = baselines.get(level, [])
        tag = frame["tag"]
        applied = frame.get("exposureNs"), frame.get("sensitivity")
        expected = {(r.get("exposureNs"), r.get("sensitivity")) for r in reference}
        metadata = len(reference) >= 4 and expected == {applied} and applied[0] is not None and applied[1] is not None
        measured = sites(frame)
        settled = [sites(r) for r in reference]
        common = set.intersection(set(measured), *(set(v) for v in settled))
        matches = []
        for site in sorted(common):
            values = [data[site] for data in settled]
            center = median(values)
            tolerance = max(2., .05 * center, 1.5 * (max(values) - min(values)))
            matches.append(abs(measured[site]-center) <= tolerance)
        pixels = bool(matches) and all(matches)
        observations.append(dict(frame=frame["frame"], tag=tag, sensorTimestampNs=frame["timestampNs"],
                                 metadataMatched=metadata, patchBandsMatched=pixels, settled=metadata and pixels))

    alternates = [item for item in observations if item["tag"].startswith("alternate-")]
    blocks = defaultdict(list)
    for item in observations:
        tag = item["tag"]
        match = re.fullmatch(r"block-(short|long|short-return)-(\d+):(?:sample|settling)", tag)
        if match:
            blocks[match[1]].append(item)
    settle = {}
    for name, items in blocks.items():
        # Count until the remaining frames stay inside both reference bands.
        settle[name] = next((i for i in range(len(items)) if all(item["settled"] for item in items[i:])), None)
    return dict(schema=1, pattern=switches.get("pattern"), matchedAlternation=len(alternates)==8 and all(
        item["settled"] for item in alternates), settlingFrames=settle, observations=observations)


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("steady", type=Path)
    p.add_argument("switches", type=Path)
    args = p.parse_args()
    try:
        steady, switches = (json.loads(path.read_text(encoding="utf-8")) for path in (args.steady, args.switches))
        print(json.dumps(compare(steady, switches), indent=2))
    except (KeyError, TypeError, ValueError, OSError) as error:
        p.exit(2, f"Cannot analyze settling: {error}\n")


if __name__ == "__main__":
    main()
