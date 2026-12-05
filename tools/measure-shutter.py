#!/usr/bin/env python3
"""Estimate exposure from a retained YUV moving spot and a stationary reference."""
import argparse
import json
import math
from pathlib import Path
from statistics import fmean, median, stdev
from zipfile import ZipFile


def profile(path, roi):
    with ZipFile(path) as archive:
        layout = json.loads(archive.read("layout.json"))
        if layout["format"] != "YUV_420_888":
            raise ValueError("Use retained YUV stills at the same geometry")
        plane = layout["planes"][0]
        width, height = plane["width"], plane["height"]
        if archive.getinfo("plane0.bin").file_size != width * height or width * height > 64 * 1024 * 1024:
            raise ValueError("Invalid luma plane dimensions")
        buffer = archive.read("plane0.bin")
    x, y, w, h = roi
    if min(x, y) < 0 or w < 16 or h < 1 or x + w > width or y + h > height:
        raise ValueError("The luma crop is outside the sample or too narrow")
    if any(buffer[row*width+col] >= 234 for row in range(y,y+h) for col in range(x,x+w)):
        raise ValueError("Spot is too close to digital white")
    columns = [fmean(buffer[row*width+col] for row in range(y,y+h)) for col in range(x,x+w)]
    return columns, tuple(layout[k] for k in ("cropLeft", "cropTop", "cropRight", "cropBottom"))


def spot_variance(values):
    # Fit central moments above the background floor. Margins supply the noise estimate.
    edge = max(2, len(values) // 8)
    margins = values[:edge] + values[-edge:]
    background = median(margins)
    noise = max(1.0, stdev(margins))
    threshold = 4 * noise
    weights = [max(0.0, value - background) if value-background > threshold else 0.0 for value in values]
    if max(weights) < 8 * noise or any(weights[:edge] + weights[-edge:]):
        raise ValueError("Spot must be bright enough and fully inside the background margins")
    used = [i for i, weight in enumerate(weights) if weight]
    if len(used) < 2 or any(b-a > 1 for a,b in zip(used,used[1:])):
        raise ValueError("Fit requires one continuous unsaturated spot")
    total = sum(weights)
    center = sum(i * w for i,w in enumerate(weights)) / total
    return sum(w * (i - center)**2 for i,w in enumerate(weights)) / total


def estimate(static_profiles, moving_profiles, speed, speed_uncertainty):
    if len(static_profiles) < 2 or len(moving_profiles) < 4:
        raise ValueError("Use at least two stationary and four moving exposures")
    if not math.isfinite(speed) or not math.isfinite(speed_uncertainty) or not 0 < speed_uncertainty < speed:
        raise ValueError("Provide positive projected speed and uncertainty")
    baseline_samples = [spot_variance(values) for values in static_profiles]
    baseline = fmean(baseline_samples)
    variances = [spot_variance(values) - baseline for values in moving_profiles]
    if min(variances) <= 0:
        raise ValueError("Motion width is indistinguishable from the stationary spot")
    # Convolution with a uniform line of length L adds L²/12 to spatial variance.
    lengths = [math.sqrt(12*variance) for variance in variances]
    length = fmean(lengths)
    static_error = 6 * stdev(baseline_samples) / max(length, 1)
    uncertainty_px = max(1., math.hypot(stdev(lengths), static_error))
    duration = length / speed
    uncertainty = duration * math.hypot(uncertainty_px / length, speed_uncertainty / speed)
    return length, duration, uncertainty


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--stationary", nargs="+", type=Path, required=True)
    p.add_argument("--moving", nargs="+", type=Path, required=True)
    p.add_argument("--roi", nargs=4, type=int, metavar=("X", "Y", "W", "H"), required=True)
    p.add_argument("--speed", type=float, required=True, help="projected capture pixels per second")
    p.add_argument("--speed-uncertainty", type=float, required=True)
    p.add_argument("--reported-ns", type=int, required=True)
    args = p.parse_args()
    try:
        static = [profile(path, args.roi) for path in args.stationary]
        moving = [profile(path, args.roi) for path in args.moving]
        if len({crop for _, crop in static+moving}) != 1 or args.reported_ns <= 0:
            raise ValueError("Match crop geometry and use a positive exposure readback")
        length, duration, uncertainty = estimate([v for v,_ in static], [v for v,_ in moving],
                                                 args.speed, args.speed_uncertainty)
        print(json.dumps(dict(reportedNs=args.reported_ns, effectiveNs=round(duration*1e9),
                              uncertaintyNs=round(uncertainty*1e9), blurLengthPixels=length,
                              lengthModel="uniform-motion second moment",
                              timingConsistent=abs(duration-args.reported_ns/1e9) <= uncertainty
                              and uncertainty/duration <= .15), indent=2, allow_nan=False))
    except (OSError, ValueError, KeyError, TypeError) as error:
        p.exit(2, f"Cannot measure witness: {error}\n")


if __name__ == "__main__":
    main()
