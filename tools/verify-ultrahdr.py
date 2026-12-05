#!/usr/bin/env python3
"""Check a Shutterweave Ultra HDR JPEG independently of libultrahdr."""
import argparse
import math
from pathlib import Path
import re
import struct
import subprocess

ISO = b"urn:iso:std:iso:ts:21496:-1"


def segments(jpeg):
    if jpeg[:2] != b"\xff\xd8":
        raise ValueError("JPEG SOI missing")
    pos = 2
    while pos < len(jpeg):
        if jpeg[pos] != 255 or pos + 3 >= len(jpeg):
            raise ValueError("Malformed JPEG marker")
        marker = jpeg[pos + 1]
        if marker in (0xDA, 0xD9):
            return
        length = int.from_bytes(jpeg[pos + 2:pos + 4], "big")
        end = pos + 2 + length
        if length < 2 or end > len(jpeg):
            raise ValueError("Malformed JPEG segment length")
        yield marker, pos + 4, jpeg[pos + 4:end]
        pos = end


def gain_image(jpeg, primary):
    mpf = [(offset + 4, payload[4:]) for marker, offset, payload in primary
           if marker == 0xE2 and payload.startswith(b"MPF\0")]
    if len(mpf) != 1:
        raise ValueError("Expected one MPF directory")
    start, tiff = mpf[0]
    endian = {b"II": "<", b"MM": ">"}.get(tiff[:2])
    if endian is None:
        raise ValueError("Invalid MPF byte order")
    def read(fmt, pos):
        return struct.unpack_from(endian + fmt, tiff, pos)
    if read("H", 2)[0] != 42:
        raise ValueError("Invalid MPF TIFF header")
    directory = read("I", 4)[0]
    size = read("H", directory)[0]
    if size > 32:
        raise ValueError("Oversized MPF directory")
    tags = {}
    for i in range(size):
        tag, kind, count, value = read("HHII", directory + 2 + i*12)
        tags[tag] = (kind, count, value)
    if tags.get(0xB001) != (4, 1, 2) or tags.get(0xB002, ())[:2] != (7, 32):
        raise ValueError("MPF must index exactly two images")
    entries = tags[0xB002][2]
    _, primary_size, primary_offset = read("III", entries)
    _, gain_size, gain_offset = read("III", entries + 16)
    offset = start + gain_offset
    if primary_offset != 0 or primary_size <= 0 or primary_size > offset or offset + gain_size != len(jpeg):
        raise ValueError("Invalid MPF image extents")
    gain = jpeg[offset:offset+gain_size]
    if gain[:2] != b"\xff\xd8" or gain[-2:] != b"\xff\xd9":
        raise ValueError("Gain map extent is not a complete JPEG")
    return gain


def decode(data, grayscale):
    result = subprocess.run(["djpeg", "-grayscale" if grayscale else "-rgb", "-pnm"],
                            input=data, capture_output=True, check=True)
    magic, geometry, depth, pixels = result.stdout.split(b"\n", 3)
    if magic != (b"P5" if grayscale else b"P6") or depth != b"255":
        raise ValueError("Unexpected ordinary JPEG decoder output")
    w, h = map(int, geometry.split())
    if len(pixels) != w*h*(1 if grayscale else 3):
        raise ValueError("Decoded JPEG dimensions are inconsistent")
    return w, h, pixels


def check(jpeg, control, patches):
    primary = list(segments(jpeg))
    gain = gain_image(jpeg, primary)
    second = list(segments(gain))
    if not any(marker == 0xE2 and payload.startswith(ISO) for marker, _, payload in primary + second):
        raise ValueError("ISO 21496-1 metadata missing")
    xmp = b"\n".join(payload for marker, _, payload in second if marker == 0xE1)
    def value(name):
        found = re.search(rb'hdrgm:' + name.encode() + rb'="([-+0-9.eE]+)"', xmp)
        if not found:
            raise ValueError("Gain XMP property missing: " + name)
        return float(found.group(1))
    lo, hi, gamma, os, oh, cmin, cmax = (value(n) for n in
            ("GainMapMin", "GainMapMax", "Gamma", "OffsetSDR", "OffsetHDR", "HDRCapacityMin", "HDRCapacityMax"))
    if not (-16 <= lo <= hi <= 16 and 0 < gamma <= 16 and 0 <= os <= 1 and 0 <= oh <= 1
            and 0 <= cmin < cmax and abs(cmax - 2.) < .01):
        raise ValueError("Gain metadata does not match the intended 4× display profile")
    w, h, pixels = decode(jpeg, False)
    if control is not None and (w, h, pixels) != decode(control, False):
        raise ValueError("The ordinary JPEG base differs from the approved SDR control")
    gw, gh, gp = decode(gain, True)
    if abs(w/h - gw/gh) > 1/min(gw,gh):
        raise ValueError("The gain map aspect ratio differs from the base")
    print(f"Base {w}×{h}, gain {gw}×{gh}, 4× capacity, valid MPF directory and XMP plus ISO markers")
    if control is not None:
        print("Ordinary JPEG base equals the SDR control")
    def linear(code):
        x = code / 255.
        return x/12.92 if x <= .04045 else ((x+.055)/1.055)**2.4
    for x, y in patches:
        if not (0 <= x < w and 0 <= y < h):
            raise ValueError(f"Patch ({x}, {y}) is outside the base image")
        g = gp[min(gh-1, int((y+.5)*gh/h))*gw + min(gw-1,int((x+.5)*gw/w))] / 255.
        log_gain = lo + (hi-lo)*g**(1/gamma)
        at = (y*w+x)*3
        color = [linear(c) for c in pixels[at:at+3]]
        reconstructed = [color if boost==1 else [
            (c+os)*2**(log_gain*max(0,min(1,(math.log2(boost)-cmin)/(cmax-cmin))))-oh for c in color]
            for boost in (1,2,4)]
        print(f"Patch ({x}, {y}) at 1×, 2×, 4×: {[[round(c, 4) for c in rgb] for rgb in reconstructed]}")


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("hdr", type=Path)
    p.add_argument("--sdr", type=Path)
    p.add_argument("--patch", type=int, nargs=2, metavar=("X","Y"), action="append", default=[])
    args = p.parse_args()
    try:
        check(args.hdr.read_bytes(), args.sdr.read_bytes() if args.sdr else None, args.patch)
    except (OSError, ValueError, KeyError, struct.error, subprocess.CalledProcessError) as error:
        p.exit(2, f"Ultra HDR verification failed: {error}\n")


if __name__ == "__main__":
    main()
