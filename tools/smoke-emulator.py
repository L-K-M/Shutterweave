#!/usr/bin/env python3
"""Exercise the capture and gallery path on an already running Android emulator."""
import argparse
import io
import json
import re
import subprocess
import time
from pathlib import Path
from xml.etree import ElementTree
from zipfile import ZipFile

PACKAGE = "ch.lkmc.shutterweave"
APK = Path(__file__).resolve().parents[1] / "app/build/outputs/apk/debug/app-debug.apk"


def verify_handset_compensation(report):
    if report["pattern"] != "ae_ladder" or report["fastDrainOnly"]:
        raise RuntimeError(f"AE ladder probe failed: {report['status']}")

    blocks = {}
    for frame in report["frames"]:
        block, phase = frame["tag"].split(":")
        blocks.setdefault(block, []).append((frame, phase))
    if len(blocks) != 4:
        raise RuntimeError(f"Expected four AE blocks, got {list(blocks)}")

    steps = []
    timeouts = 0
    for block in blocks.values():
        first = block[0][0]["timestampNs"]
        step = block[0][0]["requestedAeCompensation"]
        steps.append(step)
        samples = [frame for frame, phase in block if phase == "sample"]
        if any(
                frame["timestampNs"] - first < report["aeMinimumSettlingNs"]
                or frame.get("aeCompensation") != step
                or frame.get("aeState") not in (None, 2, 3)
                or len(frame.get("gridPatchSites", [])) != 9 for frame in samples):
            raise RuntimeError(f"AE step {step} sampled before settling")
        if block[-1][1] == "timeout":
            if len(samples) >= report["aeSamplesPerStep"] or (
                    block[-1][0]["timestampNs"] - first < report["aeMaximumSettlingNs"]):
                raise RuntimeError(f"Premature AE timeout for step {step}")
            timeouts += 1
        elif len(samples) != report["aeSamplesPerStep"]:
            raise RuntimeError(f"AE step {step} lacks spatial samples after settling")
    if timeouts != report["aeTimedOutBlocks"]:
        raise RuntimeError(f"Expected {report['aeTimedOutBlocks']} AE timeouts, found {timeouts}")
    base, low, high, returned = steps
    if not low < base < high or returned != base:
        raise RuntimeError(f"Unexpected AE step order: {steps}")


class Smoke:
    def __init__(self, adb, serial):
        self.adb = [adb, "-s", serial]

    def call(self, *args):
        return subprocess.check_output([*self.adb, *args], text=True, timeout=30)

    def nodes(self):
        self.call("shell", "uiautomator", "dump", "/sdcard/shutterweave-smoke.xml")
        xml = self.call("exec-out", "cat", "/sdcard/shutterweave-smoke.xml")
        return list(ElementTree.fromstring(xml).iter("node"))

    def expect(self, text):
        for _ in range(7):
            try:
                nodes = self.nodes()
                if any(text in n.get("text", "") for n in nodes):
                    return nodes
            except (subprocess.CalledProcessError, ElementTree.ParseError):
                time.sleep(.25)
        raise RuntimeError(f"Expected screen text {text!r}")

    def click(self, text, nodes=None):
        for node in self.expect(text) if nodes is None else nodes:
            if node.get("text") == text:
                x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
                self.call("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
                return
        raise RuntimeError(f"No control with label {text!r}")

    def set_window(self, seconds):
        nodes = self.expect("START CAPTURE")
        for node in nodes:
            if node.get("content-desc") == "Capture window in seconds":
                x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
                self.call("shell", "input", "tap", str((x1+x2)//2), str((y1+y2)//2))
                self.call("shell", "input", "keyevent", "123", *["67"]*len(node.get("text", "")))
                self.call("shell", "input", "text", str(seconds))
                self.call("shell", "input", "keyevent", "4")
                self.expect(str(seconds))
                return
        raise RuntimeError("Window control missing")

    def endurance(self):
        self.set_window(60)
        for kind in ("cold", "warm"):
            self.click("START CAPTURE")
            self.expect("Elapsed")
            time.sleep(58)
            completed = self.expect("Capture window complete")
            summary = next(n.get("text") for n in completed if "Capture window complete" in n.get("text", ""))
            print(f"60-second {kind}: {summary}", flush=True)
            self.click("SAVE SDR JPEG", completed)
            self.expect("SDR JPEG saved")

    def expect_chooser(self):
        for _ in range(7):
            resumed = self.call("shell", "dumpsys", "activity", "activities")
            if any("topResumedActivity" in line and "ChooserActivity" in line for line in resumed.splitlines()):
                return
            time.sleep(.4)
        raise RuntimeError("Android share chooser did not open")

    def open(self, package=PACKAGE, apk=APK):
        self.call("install", "-r", "-g", str(apk))
        self.call("shell", "am", "force-stop", package)
        self.call("shell", "am", "start", "-n", f"{package}/ch.lkmc.shutterweave.MainActivity")

    def hdr_ae(self, package=PACKAGE, apk=APK):
        self.open(package, apk)
        self.click("OPEN CAPTURE TRIAL")
        self.click("RAW Bayer")
        self.click("Processed YUV AE compensation")
        self.click("Bracketed stack")
        self.click("Short-only control")
        self.click("START CAPTURE")
        self.expect("Capture window complete. Trial HDR:")
        self.click("SAVE SDR JPEG")
        self.expect("SDR JPEG saved")
        self.click("SHARE SAVED PHOTO")
        self.expect_chooser()
        self.call("shell", "input", "keyevent", "4")
        self.click("Short-only control")
        self.click("Bracketed stack")
        self.set_window(1)
        self.click("START CAPTURE")
        self.expect("This result uses the short stack")
        self.click("SAVE SDR JPEG")
        self.expect("SDR JPEG saved")
        print("AE short-only capture and short-stack fallback both published SDR", flush=True)

    def handset_test(self, package=PACKAGE, apk=APK):
        self.open(package, apk)
        self.click("RUN HANDSET TEST")
        nodes = self.expect("Handset test saved.")
        status = next(n.get("text") for n in nodes if "Handset test saved." in n.get("text", ""))
        name = re.search(r"Shutterweave-handset-\d+\.zip", status).group()
        contents = subprocess.check_output(
            [*self.adb, "exec-out", "cat", f"/sdcard/Download/{name}"], timeout=30
        )
        with ZipFile(io.BytesIO(contents)) as archive:
            manifest = json.loads(archive.read("manifest.json"))
            expected = ["01-yuv-repeating.json", "02-yuv-ae-compensation.json"]
            if archive.testzip() is not None or manifest["interrupted"] or manifest["reports"] != expected:
                raise RuntimeError(f"Incomplete handset ZIP: {manifest}")
            delivery, compensation = (json.loads(archive.read(file)) for file in expected)
        if delivery["pattern"] != "repeating" or not delivery["fastDrainOnly"] or delivery["matched"] < 2:
            raise RuntimeError(f"Repeating probe failed: {delivery['status']}")
        verify_handset_compensation(compensation)
        self.click("SHARE ZIP")
        self.expect_chooser()
        self.call("shell", "input", "keyevent", "4")
        print(f"{name}: {delivery['matched']} repeating pairs, {compensation['matched']} ladder pairs")

    def run(self):
        self.call("wait-for-device")
        self.call("install", "-r", "-g", str(APK))
        self.call("shell", "am", "force-stop", PACKAGE)
        self.call("shell", "am", "start", "-n", f"{PACKAGE}/.MainActivity")
        self.click("Night HDR")
        self.click("Long Exposure")
        self.click("OPEN CAPTURE TRIAL")
        controls = self.expect("START CAPTURE")
        self.click("START CAPTURE", controls)
        time.sleep(2.7)
        self.click("STOP CAPTURE", controls)
        partial = self.expect("partial result")
        print(next(n.get("text") for n in partial if "partial result" in n.get("text", "")), flush=True)
        self.click("SAVE SDR JPEG", partial)
        self.expect("SDR JPEG saved")
        self.click("START CAPTURE")
        completed = self.expect("Capture window complete")
        print(next(n.get("text") for n in completed if "Capture window complete" in n.get("text", "")), flush=True)
        gallery = self.call("shell", "content", "query", "--uri", "content://media/external/images/media",
                            "--projection", "_display_name:width:height:is_pending")
        photos = [line for line in gallery.splitlines() if "Shutterweave-test" in line]
        if not photos or "is_pending=0" not in photos[-1]:
            raise RuntimeError("No published Shutterweave JPEG in MediaStore")
        print(photos[-1], flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("serial", help="emulator serial from adb devices")
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--endurance", action="store_true", help="follow with cold and warm 60-second shots")
    parser.add_argument("--handset-test", action="store_true", help="verify the one-tap report ZIP")
    parser.add_argument("--hdr-ae", action="store_true", help="verify AE short-only and short fallback outputs")
    parser.add_argument("--package", default=PACKAGE, help="application ID for a standalone test APK")
    parser.add_argument("--apk", type=Path, default=APK, help="APK to install for handset or HDR smoke")
    args = parser.parse_args()
    if not args.serial.startswith("emulator-"):
        parser.error("Use an Android emulator for this smoke test")
    smoke = Smoke(args.adb, args.serial)
    if args.handset_test:
        smoke.handset_test(args.package, args.apk)
        return
    if args.hdr_ae:
        smoke.hdr_ae(args.package, args.apk)
        return
    smoke.run()
    if args.endurance:
        smoke.endurance()


if __name__ == "__main__":
    main()
