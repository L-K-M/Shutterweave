#!/usr/bin/env python3
"""Measure repeat noise in preselected shadow patches from matched timed HDR stacks."""
import argparse
from array import array
from io import BytesIO
import json
import math
from pathlib import Path
from statistics import fmean
import sys
from zipfile import ZipFile


def load(path, rect):
    with ZipFile(path) as archive:
        with archive.open("report.json") as report_file:
            report = json.load(report_file)
        if not report["completedWindow"] or report.get("creativeProcessingErrors"):
            raise ValueError(f"{path}: incomplete stack or processing failure")
        raster = read_raster(archive, "reference.pfm", b"PF", b"-1.0", 12)
        validity = read_raster(archive, "validity.pgm", b"P5", b"255", 1)
    (width, height), colors = raster
    if validity[0] != (width, height):
        raise ValueError(f"{path}: mismatched raster dimensions")
    valid = validity[1]
    x, y, w, h = rect
    if min(x, y) < 0 or min(w, h) < 2 or x + w > width or y + h > height:
        raise ValueError("Shadow patch must be inside the linear reference")
    rgb = array("f")
    rgb.frombytes(colors)
    if sys.byteorder != "little":
        rgb.byteswap()
    patch = []
    for row in range(y, y + h):
        for column in range(x, x + w):
            at = ((height - row - 1) * width + column) * 3
            r, g, b = rgb[at:at + 3]
            value = .2126 * r + .7152 * g + .0722 * b
            patch.append(value if valid[row * width + column] and math.isfinite(value) else None)
    return report, patch


def read_raster(archive, name, magic, scale, bytes_per_pixel):
    info = archive.getinfo(name)
    if info.file_size > 8 * 1024 * 1024:
        raise ValueError(f"{name}: oversized output")
    raster = BytesIO(archive.read(info))
    if raster.readline().strip() != magic:
        raise ValueError(f"{name}: invalid magic")
    width, height = map(int, raster.readline().split())
    if raster.readline().strip() != scale or width <= 0 or height <= 0:
        raise ValueError(f"{name}: invalid encoding")
    payload = raster.read()
    if len(payload) != width * height * bytes_per_pixel:
        raise ValueError(f"{name}: invalid dimensions")
    return (width, height), payload


def compare(groups, rect):
    recipes = ("BRACKETED", "SHORT_ONLY", "LONG_ONLY")
    captures = {recipe: [load(path, rect) for path in groups[recipe]] for recipe in recipes}
    runs = [report for group in captures.values() for report, _ in group]
    if len({r["evidenceId"] for r in runs}) != 12 or len({r["windowNs"] for r in runs}) != 1:
        raise ValueError("Use four independent runs per recipe with the same window")
    if len({(r["outputWidth"], r["outputHeight"]) for r in runs}) != 1:
        raise ValueError("Keep output size fixed")
    identity = runs[0]["profileIdentity"]
    for recipe, group in captures.items():
        for report, _ in group:
            other = report["profileIdentity"]
            if report["stackRecipe"] != recipe or other != dict(identity, pattern=identity["pattern"].replace(":BRACKETED:", f":{recipe}:")):
                raise ValueError("The stream and exposure settings must agree across the controls")
            if report.get("shortStackFallback") or report.get("outputRecipe", recipe) != recipe:
                raise ValueError(f"{report['evidenceId']} did not render the requested {recipe} stack. Repeat that capture")
    patches = [patch for group in captures.values() for _, patch in group]
    support = [i for i in range(len(patches[0])) if all(patch[i] is not None for patch in patches)]
    if len(support) < max(4, .8 * len(patches[0])):
        raise ValueError("Select an aligned shadow patch with at least 80% common valid support")
    levels = [fmean(patch[i] for i in support) for patch in patches]
    if min(levels) <= 0:
        raise ValueError("Shadow patch is at or below the corrected floor")
    target = fmean(levels)
    noise = {}
    texture = {}
    for recipe, group in captures.items():
        normalized = []
        for _, patch in group:
            mean = fmean(patch[i] for i in support)
            normalized.append([patch[i] * target / mean for i in support])
        noise[recipe] = [
            math.sqrt(fmean((a-b)**2 for a,b in zip(normalized[i], normalized[i+1])) / 2)
            for i in (0, 2)
        ]
        texture[recipe] = [math.sqrt(fmean((v-target)**2 for v in values)) for values in normalized]
    if min(noise["SHORT_ONLY"]) <= 0:
        raise ValueError("The control has no measurable repeat noise")
    ratios = [bracket / short for bracket, short in zip(noise["BRACKETED"], noise["SHORT_ONLY"])]
    return dict(schema=1, repeatsPerRecipe=4, shadowNoiseRatios=ratios,
                shadowNoisePassed=all(ratio <= .8 for ratio in ratios),
                shadowNoise=noise, spatialShadowDeviation=texture,
                validPatchPixels=len(support), captureIds=[r["evidenceId"] for r in runs])


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--shadow", type=int, nargs=4, required=True, metavar=("X", "Y", "W", "H"))
    for flag in ("bracketed", "short-only", "long-only"):
        parser.add_argument(f"--{flag}", type=Path, required=True, nargs=4)
    args = parser.parse_args()
    try:
        result = compare({"BRACKETED": args.bracketed, "SHORT_ONLY": args.short_only,
                          "LONG_ONLY": args.long_only}, args.shadow)
        print(json.dumps(result, indent=2, allow_nan=False))
    except (OSError, ValueError, KeyError, TypeError) as error:
        parser.exit(2, f"Cannot compare stacks: {error}\n")


if __name__ == "__main__":
    main()
