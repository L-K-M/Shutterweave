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

    def handset_test(self):
        self.call("install", "-r", "-g", str(APK))
        self.call("shell", "am", "force-stop", PACKAGE)
        self.call("shell", "am", "start", "-n", f"{PACKAGE}/.MainActivity")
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
        if (compensation["pattern"] != "ae_ladder" or compensation["fastDrainOnly"]
                or not any(frame.get("gridPatchSites") for frame in compensation["frames"])):
            raise RuntimeError(f"AE ladder probe failed: {compensation['status']}")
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
    args = parser.parse_args()
    if not args.serial.startswith("emulator-"):
        parser.error("Use an Android emulator for this smoke test")
    smoke = Smoke(args.adb, args.serial)
    if args.handset_test:
        smoke.handset_test()
        return
    smoke.run()
    if args.endurance:
        smoke.endurance()


if __name__ == "__main__":
    main()
