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
from zipfile import BadZipFile, ZipFile

RECIPES = ("BRACKETED", "SHORT_ONLY", "LONG_ONLY")


def read_entry(archive, name, limit):
    if archive.namelist().count(name) != 1 or archive.getinfo(name).file_size > limit:
        raise ValueError(f"Missing, duplicate or oversized entry {name}")
    return archive.read(name)


def load(path, rect):
    with ZipFile(path) as archive:
        report = json.loads(read_entry(archive, "report.json", 8 * 1024 * 1024))
        if not report["completedWindow"] or report.get("creativeProcessingErrors"):
            raise ValueError(f"{path}: incomplete stack or processing failure")
        raster = read_raster(archive, "reference.pfm", b"PF", b"-1.0", 12)
        validity = read_raster(archive, "validity.pgm", b"P5", b"255", 1)
    (width, height), colors = raster
    if validity[0] != (width, height) or (report["outputWidth"], report["outputHeight"]) != (width, height):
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
    raster = BytesIO(read_entry(archive, name, 8 * 1024 * 1024))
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
    captures = {recipe: [load(path, rect) for path in groups[recipe]] for recipe in RECIPES}
    return compare_captures(captures)


def compare_captures(captures):
    if any(len(captures[recipe]) != 4 for recipe in RECIPES):
        raise ValueError("Use four runs per recipe")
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


def highlight_detail(groups, width):
    # Use the same adjacent pixels in both stacks. Invalid long samples can
    # indicate clipping or poor registration, so this remains a diagnostic.
    support = {i for i in range(len(groups["BRACKETED"][0]))
               if all(p[i] is not None for k in ("BRACKETED", "SHORT_ONLY") for p in groups[k])
               and all(p[i] is None for p in groups["LONG_ONLY"])}
    edges = [(i, j) for i in support for j in (i + 1, i + width)
             if j in support and (j == i + width or j % width != 0)]

    def contrast(patch):
        if not edges:
            return None
        return fmean(abs(patch[i] - patch[j]) / max(1e-9, patch[i] + patch[j]) for i, j in edges)

    return dict(lostInLongPixels=len(support), adjacentPairs=len(edges),
                edgeContrast={k: [contrast(patch) for patch in groups[k]]
                              for k in ("SHORT_ONLY", "BRACKETED")})


def compare_bundle(path, rect, highlight=None):
    groups = {recipe: [] for recipe in RECIPES}
    bright = {recipe: [] for recipe in RECIPES}
    levels = {}
    with ZipFile(path) as archive:
        manifest = json.loads(read_entry(archive, "manifest.json", 65536))
        names = manifest.get("comparisons")
        if (manifest.get("schema") != 3 or manifest.get("interrupted") is not False
                or not isinstance(names, list) or len(names) != 12
                or not all(isinstance(name, str) and name.endswith(".zip") for name in names)
                or len(set(names)) != 12):
            raise ValueError("Use one uninterrupted HDR comparison with all 12 linear files")
        for name in names:
            inner = BytesIO(read_entry(archive, name, 16 * 1024 * 1024))
            report, patch = load(inner, rect)
            recipe = report["stackRecipe"]
            if (recipe not in RECIPES or report.get("outputRecipe") != recipe
                    or report.get("shortStackFallback") is not False
                    or recipe == "BRACKETED" and report.get("hdrFusionStatus") != "FUSED"):
                raise ValueError(f"{name} did not render the requested stack")
            pattern = report["profileIdentity"]["pattern"]
            if (not pattern.startswith(f"photo-v1:NIGHT_HDR:{recipe}:") or ":physical=" not in pattern
                    or pattern.endswith(":physical=mixed") or report.get("physicalLensSwitchObserved")):
                raise ValueError(f"{name} lacks a stable camera identity")
            fields = dict(entry.split("=", 1) for entry in pattern.split(":") if "=" in entry)
            low, high = int(fields["shortAE"]), int(fields["longAE"])
            expected = {"SHORT_ONLY": {low}, "LONG_ONLY": {high}, "BRACKETED": {low, high}}
            seen = set()
            for frame in report["frames"]:
                if not frame["tag"].endswith(":sample"):
                    continue
                step = frame["requestedAeCompensation"]
                seen.add(step)
                exposure, gain = frame["exposureNs"], frame["sensitivity"]
                if min(exposure, gain) <= 0:
                    raise ValueError(f"{name} lacks a usable exposure readback")
                levels.setdefault(step, []).append((exposure, gain))
            if low >= high or seen != expected[recipe]:
                raise ValueError(f"{name} lacks settled exposure samples")
            groups[recipe].append((report, patch))
            if highlight is not None:
                inner.seek(0)
                bright[recipe].append(load(inner, highlight)[1])
    result = compare_captures(groups)
    result["exposureRanges"] = {}
    for step, readings in levels.items():
        exposure, gain = zip(*readings)
        if max(exposure) > 1.05 * min(exposure) or max(gain) > 1.05 * min(gain):
            raise ValueError(f"Exposure or gain changed by more than 5% across repeats at step {step}")
        result["exposureRanges"][step] = dict(exposureNs=[min(exposure), max(exposure)], iso=[min(gain), max(gain)])
    if highlight is not None:
        result["highlight"] = highlight_detail(bright, highlight[2])
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--shadow", type=int, nargs=4, required=True, metavar=("X", "Y", "W", "H"))
    parser.add_argument("--highlight", type=int, nargs=4, metavar=("X", "Y", "W", "H"))
    parser.add_argument("--bundle", type=Path, help="One HDR comparison ZIP from Camera options")
    for flag in ("bracketed", "short-only", "long-only"):
        parser.add_argument(f"--{flag}", type=Path, nargs=4)
    args = parser.parse_args()
    groups = {"BRACKETED": args.bracketed, "SHORT_ONLY": args.short_only, "LONG_ONLY": args.long_only}
    if args.bundle:
        if any(groups.values()):
            parser.error("Choose either --bundle or the individual stacks")
    elif not all(groups.values()) or args.highlight:
        parser.error("Supply all three groups of stacks or --bundle. --highlight requires --bundle")
    try:
        result = (compare_bundle(args.bundle, args.shadow, args.highlight) if args.bundle
                  else compare(groups, args.shadow))
        print(json.dumps(result, indent=2, allow_nan=False))
    except (OSError, ValueError, KeyError, TypeError, AttributeError, BadZipFile, RuntimeError) as error:
        parser.exit(2, f"Cannot compare stacks: {error}\n")


if __name__ == "__main__":
    main()
