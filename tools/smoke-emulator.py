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

HANDSET_SCHEMA = 2
HANDSET_ULTRA_HDR = "03-night-hdr-ultra-hdr.jpg"
HANDSET_TIMEOUT_SECONDS = 285
EARLY_STOP_STEM = "05-long-exposure-early-stop"
TRAILS_STEM = "04-light-trails-static"
HANDSET_REPORTS = [
    "01-long-exposure-first.json",
    "02-long-exposure-repeat.json",
    "03-night-hdr.json",
    TRAILS_STEM + ".json",
    EARLY_STOP_STEM + ".json",
    "06-yuv-repeating.json",
    "07-yuv-ae-compensation.json",
]
PHOTO_WINDOWS_NS = {
    "01-long-exposure-first": 60_000_000_000,
    "02-long-exposure-repeat": 60_000_000_000,
    "03-night-hdr": 10_000_000_000,
    TRAILS_STEM: 60_000_000_000,
    EARLY_STOP_STEM: 10_000_000_000,
}
ENDURANCE_REPORTS = HANDSET_REPORTS[:2]
DELIVERY_REPORT = HANDSET_REPORTS[-2]
COMPENSATION_REPORT = HANDSET_REPORTS[-1]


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


def verify_timed_hdr_ae(report):
    if ":settling=ae-state-v3:" not in report["profileIdentity"]["pattern"]:
        raise RuntimeError("Night HDR report lacks the current exposure-stability profile")
    references = {}
    products = {}
    settling_frames = 0
    for frame in report["frames"]:
        if not frame["tag"].endswith(":sample"):
            settling_frames += 1
            continue
        step = frame["requestedAeCompensation"]
        exposure, iso = frame["exposureNs"], frame["sensitivity"]
        anchor_exposure, anchor_iso = references.setdefault(step, (exposure, iso))
        if step != frame["aeCompensation"] or exposure != anchor_exposure or abs(iso - anchor_iso) * 20 > anchor_iso:
            raise RuntimeError(f"Night HDR sampled unstable exposure readback at AE step {step}")
        products.setdefault(step, []).append(exposure * iso)
    if len(products) not in (1, 2):
        raise RuntimeError(f"Expected one or two sampled Night HDR levels, got {list(products)}")
    if len(products) == 2:
        short, long = sorted(products)
        if min(products[long]) <= max(products[short]) * 1.1:
            raise RuntimeError("Night HDR sampled overlapping exposure products")
    rejected = [report.get(key) for key in ("aeSettledDriftRejected", "aeSettledSeparationRejected")]
    if any(not isinstance(value, int) or value < 0 for value in rejected) or sum(rejected) > settling_frames:
        raise RuntimeError(f"Invalid Night HDR exposure rejection counts: {rejected}")
    short_timeouts = report.get("aeShortBlockTimeouts")
    if not isinstance(short_timeouts, int) or short_timeouts < 0:
        raise RuntimeError(f"Invalid Night HDR short bracket timeout count: {short_timeouts}")


def verify_jpeg(data, name):
    if len(data) < 4 or not data.startswith(b"\xff\xd8") or not data.endswith(b"\xff\xd9"):
        raise RuntimeError(f"JPEG SOI/EOI check failed for {name}")


class Smoke:
    def __init__(self, adb, serial):
        self.adb = [adb, "-s", serial]

    def call(self, *args):
        return subprocess.check_output([*self.adb, *args], text=True, timeout=30)

    def nodes(self):
        self.call("shell", "uiautomator", "dump", "/sdcard/shutterweave-smoke.xml")
        xml = self.call("exec-out", "cat", "/sdcard/shutterweave-smoke.xml")
        return list(ElementTree.fromstring(xml).iter("node"))

    def expect(self, text, timeout=None):
        if timeout is None:
            for _ in range(7):
                try:
                    nodes = self.nodes()
                    if any(text in (n.get("text", "") or n.get("content-desc", "")) for n in nodes):
                        return nodes
                except (subprocess.CalledProcessError, ElementTree.ParseError):
                    time.sleep(.25)
            raise RuntimeError(f"Expected screen text {text!r}")
        deadline = time.monotonic() + timeout
        while True:
            try:
                nodes = self.nodes()
                if any(text in (n.get("text", "") or n.get("content-desc", "")) for n in nodes):
                    return nodes
            except (subprocess.CalledProcessError, ElementTree.ParseError):
                pass
            if time.monotonic() >= deadline:
                raise RuntimeError(f"Expected screen text {text!r}")
            time.sleep(.25)

    def click(self, text, nodes=None):
        for node in self.expect(text) if nodes is None else nodes:
            if text in (node.get("text"), node.get("content-desc")):
                x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
                self.call("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
                return
        raise RuntimeError(f"No control with label {text!r}")

    def set_window(self, seconds):
        nodes = self.expect("Start capture")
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
            self.click("Start capture")
            self.expect("Elapsed")
            time.sleep(58)
            completed = self.expect("Capture window complete")
            summary = next(n.get("text") for n in completed if "Capture window complete" in n.get("text", ""))
            print(f"60-second {kind}: {summary}", flush=True)
            self.click("Save SDR JPEG", completed)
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
        self.click("Night HDR")
        self.click("Camera options")
        self.click("Advanced capture")
        self.click("RAW Bayer")
        self.click("Processed YUV AE compensation")
        self.click("Bracketed stack")
        self.click("Short-only control")
        self.click("Start capture")
        self.expect("Capture window complete. Trial HDR:")
        self.click("Save SDR JPEG")
        self.expect("SDR JPEG saved")
        self.click("Share saved photo")
        self.expect_chooser()
        self.call("shell", "input", "keyevent", "4")
        self.click("Short-only control")
        self.click("Bracketed stack")
        self.set_window(1)
        self.click("Start capture")
        self.expect("This result uses the short stack")
        self.click("Save SDR JPEG")
        self.expect("SDR JPEG saved")
        print("AE short-only capture and short-stack fallback both published SDR", flush=True)

    def handset_test(self, package=PACKAGE, apk=APK):
        self.open(package, apk)
        started = time.monotonic()
        self.click("Camera options")
        self.click("Run handset test")
        nodes = self.expect("Handset test saved.", timeout=HANDSET_TIMEOUT_SECONDS)
        status = next(n.get("text") for n in nodes if "Handset test saved." in n.get("text", ""))
        match = re.search(r"Shutterweave-handset-\d+\.zip", status)
        if match is None:
            raise RuntimeError(f"No handset ZIP name in status {status!r}")
        name = match.group()
        contents = subprocess.check_output(
            [*self.adb, "exec-out", "cat", f"/sdcard/Download/{name}"], timeout=30
        )
        with ZipFile(io.BytesIO(contents)) as archive:
            bad_crc = archive.testzip()
            if bad_crc is not None:
                raise RuntimeError(f"ZIP CRC check failed in {name}: {bad_crc}")
            namelist = set(archive.namelist())
            manifest = json.loads(archive.read("manifest.json"))
            if manifest.get("schema") != HANDSET_SCHEMA:
                raise RuntimeError(f"Unsupported handset schema: {manifest.get('schema')}")
            if manifest.get("interrupted") is not False:
                raise RuntimeError(f"Interrupted handset test: {manifest}")
            if manifest.get("reports") != HANDSET_REPORTS:
                raise RuntimeError(f"Unexpected handset reports: {manifest.get('reports')}")
            photos = manifest.get("photos")
            expected = {stem + ".jpg" for stem in PHOTO_WINDOWS_NS} | {HANDSET_ULTRA_HDR}
            if not isinstance(photos, list) or sorted(photos) != sorted(expected):
                hdr_report = json.loads(archive.read("03-night-hdr.json"))
                raise RuntimeError(f"Handset photos missing or misnamed: {photos}. "
                                   f"Ultra HDR error: {hdr_report.get('ultraHdrEncodeFailure')}")
            for photo in photos:
                if Path(photo).suffix.lower() != ".jpg":
                    raise RuntimeError(f"Handset photo is not a JPG: {photo}")
                if photo not in namelist:
                    raise RuntimeError(f"Handset photo not bundled: {photo}")
            reports = {report: json.loads(archive.read(report)) for report in HANDSET_REPORTS}
            photo_data = {photo: archive.read(photo) for photo in photos}
        print(f"{name}: schema={manifest['schema']} interrupted={manifest['interrupted']} "
              f"reports={len(manifest['reports'])} photos={sorted(photos)} crc=ok", flush=True)
        for stem, window_ns in PHOTO_WINDOWS_NS.items():
            report_name = stem + ".json"
            report = reports[report_name]
            photo = stem + ".jpg"
            jpeg = photo_data[photo]
            verify_jpeg(jpeg, photo)
            if report.get("windowNs") != window_ns:
                raise RuntimeError(f"{report_name}: windowNs={report.get('windowNs')} expected {window_ns}")
            completed = stem != EARLY_STOP_STEM
            if report.get("completedWindow") is not completed:
                raise RuntimeError(f"{report_name}: completedWindow={report.get('completedWindow')}")
            if report.get("unresolvedAtShutdown") != 0:
                raise RuntimeError(f"{report_name}: shutdown left frames pending")
            creative_frames = report.get("creativeFrames")
            if not isinstance(creative_frames, int) or creative_frames <= 0:
                raise RuntimeError(f"{report_name}: creativeFrames={creative_frames}")
            cadence = report.get("acceptedFrameCadence")
            if creative_frames >= 2:
                median = (cadence or {}).get("medianStartIntervalNs")
                maximum = (cadence or {}).get("maxStartIntervalNs")
                if not isinstance(median, int) or not isinstance(maximum, int) or not 0 < median <= maximum < window_ns:
                    raise RuntimeError(f"{report_name}: invalid accepted-frame cadence {cadence}")
            elif cadence is not None:
                raise RuntimeError(f"{report_name}: one frame has no cadence")
            if "maxAcceptedInternalGapNs" in report or "verifiedIntegrationNs" in report:
                raise RuntimeError(f"{report_name}: diagnostic capture reported verified shutter timing")
            peak_pss_kb = report.get("peakMeasuredPssKb")
            if not isinstance(peak_pss_kb, (int, float)) or peak_pss_kb <= 0:
                raise RuntimeError(f"{report_name}: peakMeasuredPssKb={peak_pss_kb}")
            if report.get("archiveJpeg") != photo:
                raise RuntimeError(f"{report_name}: archiveJpeg={report.get('archiveJpeg')} expected {photo}")
            encode_ns = (report.get("jpegEncodeMeasurement") or {}).get("elapsedNs")
            if not isinstance(encode_ns, (int, float)) or encode_ns <= 0:
                raise RuntimeError(f"{report_name}: jpegEncodeMeasurement.elapsedNs={encode_ns}")
            print(f"{report_name}: windowNs={window_ns} completedWindow={completed} creativeFrames={creative_frames} "
                  f"peakMeasuredPssKb={peak_pss_kb} evidenceId={report.get('evidenceId')} "
                  f"archiveJpeg={photo} jpegEncodeNs={encode_ns} photoBytes={len(jpeg)} "
                  f"acceptedFrameCadence={cadence}", flush=True)
        early_stop = reports[EARLY_STOP_STEM + ".json"]
        if (early_stop["status"] != "Stopped early; partial result"
                or not 1_900_000_000 <= early_stop["elapsedCaptureNs"] < early_stop["windowNs"]):
            raise RuntimeError(f"Unexpected early stop: {early_stop['status']}, {early_stop['elapsedCaptureNs']} ns")
        hdr = reports["03-night-hdr.json"]
        verify_timed_hdr_ae(hdr)
        if hdr.get("archiveUltraHdrJpeg") != HANDSET_ULTRA_HDR or hdr.get("ultraHdrEncodeFailure"):
            raise RuntimeError("Night HDR report did not record a successful Ultra HDR encode")
        hdr_encode_ns = (hdr.get("ultraHdrEncodeMeasurement") or {}).get("elapsedNs")
        if not isinstance(hdr_encode_ns, int) or hdr_encode_ns <= 0:
            raise RuntimeError(f"Invalid Ultra HDR encode time: {hdr_encode_ns}")
        verify_jpeg(photo_data[HANDSET_ULTRA_HDR], HANDSET_ULTRA_HDR)
        fusion = hdr.get("hdrFusionStatus")
        ratio = hdr.get("hdrMaximumExposureProductRatio")
        if fusion not in {"FUSED", "MISSING_BRACKET", "INSUFFICIENT_EXPOSURE_SEPARATION", "REGISTRATION_FAILED"}:
            raise RuntimeError(f"Unexpected HDR fusion status: {fusion}")
        if hdr.get("outputRecipe") != ("BRACKETED" if fusion == "FUSED" else "SHORT_ONLY"):
            raise RuntimeError(f"HDR output recipe disagrees with fusion status: {fusion}")
        if fusion != "MISSING_BRACKET" and (not isinstance(ratio, (int, float)) or ratio <= 0):
            raise RuntimeError(f"HDR fusion lacks an exposure product ratio: {ratio}")
        print(f"03-night-hdr: fusion={fusion} maximumExposureProductRatio={ratio}", flush=True)
        trails = reports[TRAILS_STEM + ".json"]
        if (trails.get("trialRecipe") != "experimental_trails"
                or trails["creativeFrames"] < 2
                or not 0 <= trails["trailPixels"] <= trails["outputWidth"] * trails["outputHeight"]):
            raise RuntimeError("Static Light Trails stage did not report its accumulated pixels")
        if ":trailComposite=subpixel-v1:" not in trails["profileIdentity"]["pattern"]:
            raise RuntimeError("Light Trails report lacks the version of its brightness filter")
        searches = trails["trailRegistrationSearches"]
        translations = trails["trailTranslatedFrames"]
        rejected = trails["registrationRejected"]
        processed = trails["creativeFrames"]
        if not 0 <= translations + rejected <= searches <= processed - 1 + rejected:
            raise RuntimeError("Static Light Trails stage reported inconsistent registration counts")
        print(f"{TRAILS_STEM}: matched={trails['matched']} processed={processed} "
              f"withoutCopy={trails['creativeFramesWithoutCopy']} rejected={rejected} "
              f"searches={searches} translated={translations} trailPixels={trails['trailPixels']} "
              f"meanProcessMs={trails['creativeProcessingTotalNs'] / (processed + rejected) / 1e6:.1f}", flush=True)
        endurance = [reports[report] for report in ENDURANCE_REPORTS]
        evidence_ids = [report.get("evidenceId") for report in endurance]
        if not all(isinstance(evidence, str) and evidence for evidence in evidence_ids) \
                or evidence_ids[0] == evidence_ids[1]:
            raise RuntimeError(f"evidenceId not unique across endurance reports: {evidence_ids}")
        if endurance[0].get("profileIdentity") != endurance[1].get("profileIdentity"):
            raise RuntimeError("profileIdentity differs across endurance reports")
        print(f"endurance: evidenceIds={evidence_ids} "
              f"profileIdentity={json.dumps(endurance[0].get('profileIdentity'), sort_keys=True)}", flush=True)
        delivery = reports[DELIVERY_REPORT]
        if delivery["pattern"] != "repeating" or not delivery["fastDrainOnly"] or delivery["matched"] < 2:
            raise RuntimeError(f"Repeating probe failed: {delivery['status']}")
        print(f"{DELIVERY_REPORT}: pattern={delivery['pattern']} fastDrainOnly={delivery['fastDrainOnly']} "
              f"matched={delivery['matched']} status={delivery.get('status')}", flush=True)
        compensation = reports[COMPENSATION_REPORT]
        verify_handset_compensation(compensation)
        print(f"{COMPENSATION_REPORT}: matched={compensation['matched']} "
              f"aeTimedOutBlocks={compensation['aeTimedOutBlocks']} status={compensation.get('status')}", flush=True)
        self.click("Share ZIP")
        self.expect_chooser()
        self.call("shell", "input", "keyevent", "4")
        print(f"{name}: {delivery['matched']} repeating pairs, {compensation['matched']} ladder pairs, "
              f"{len(photos)} photos, {time.monotonic() - started:.1f}s", flush=True)

    def comparison(self, package=PACKAGE, apk=APK):
        self.open(package, apk)
        self.click("Camera options")
        self.click("Compare HDR")
        nodes = self.expect("HDR comparison saved.", timeout=300)
        status = next(n.get("text") for n in nodes if "HDR comparison saved." in n.get("text", ""))
        name = re.search(r"Shutterweave-HDR-\d+\.zip", status).group()
        contents = subprocess.check_output(
            [*self.adb, "exec-out", "cat", f"/sdcard/Download/{name}"], timeout=60
        )
        with ZipFile(io.BytesIO(contents)) as archive:
            manifest = json.loads(archive.read("manifest.json"))
            if manifest["interrupted"] or manifest["schema"] != 3 or archive.testzip() is not None:
                raise RuntimeError("Interrupted or corrupt HDR comparison")
            if len(set(manifest["comparisons"])) != 12:
                raise RuntimeError("Expected twelve independent linear files")
            recipes = []
            ids = set()
            for filename in manifest["comparisons"]:
                with ZipFile(io.BytesIO(archive.read(filename))) as stack:
                    report = json.loads(stack.read("report.json"))
                    if not report["completedWindow"] or report["windowNs"] != 10_000_000_000:
                        raise RuntimeError(f"Invalid control window in {filename}")
                    for entry in ("reference.pfm", "validity.pgm"):
                        if not stack.read(entry):
                            raise RuntimeError(f"Missing {entry} in {filename}")
                    ids.add(report["evidenceId"])
                    recipes.append(report["stackRecipe"])
            if len(ids) != 12 or sorted(recipes) != sorted(["BRACKETED", "SHORT_ONLY", "LONG_ONLY"] * 4):
                raise RuntimeError("Expected four independent captures per recipe")
        print(f"{name} contains 12 complete linear files. Image quality needs separate checks.", flush=True)

    def run(self, package=PACKAGE, apk=APK):
        self.open(package, apk)
        self.click("Long Exposure")
        # uiautomator waits for idle and can miss a continuously updated timer.
        # The stop control replaces the shutter under the user's thumb.
        controls = self.expect("Take photo")
        self.click("Take photo", controls)
        time.sleep(2.5)
        self.click("Take photo", controls)
        self.expect("Partial")
        self.click("Save photo")
        saved = self.expect("Photo saved")
        self.click("Share", saved)
        self.expect_chooser()
        self.call("shell", "input", "keyevent", "4")
        self.click("Take another")
        for mode in ("Long Exposure", "Light Trails", "Night HDR"):
            self.click(mode)
            self.click("Take photo")
            result = self.expect("Photo saved", timeout=90)
            print(mode, next(n.get("text") for n in result if "frames" in n.get("text", "")), flush=True)
            self.click("Take another", result)
        gallery = self.call("shell", "content", "query", "--uri", "content://media/external/images/media",
                            "--projection", "_display_name:width:height:is_pending")
        for mode in ("LONG_EXPOSURE", "LIGHT_TRAILS", "NIGHT_HDR"):
            photos = [line for line in gallery.splitlines() if f"Shutterweave-{mode}-" in line]
            if not photos or "is_pending=0" not in photos[-1]:
                raise RuntimeError(f"No published {mode} JPEG in MediaStore")
            print(photos[-1], flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("serial", help="emulator serial from adb devices")
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--endurance", action="store_true", help="follow with cold and warm 60-second shots")
    parser.add_argument("--comparison", action="store_true", help="verify the one-tap HDR comparison")
    parser.add_argument("--handset-test", action="store_true", help="verify the one-tap report ZIP")
    parser.add_argument("--hdr-ae", action="store_true", help="verify AE short-only and short fallback outputs")
    parser.add_argument("--package", default=PACKAGE, help="application ID for a standalone test APK")
    parser.add_argument("--apk", type=Path, default=APK, help="APK to install for handset or HDR smoke")
    args = parser.parse_args()
    if not args.serial.startswith("emulator-"):
        parser.error("Use an Android emulator for this smoke test")
    smoke = Smoke(args.adb, args.serial)
    if args.comparison:
        smoke.comparison(args.package, args.apk)
        return
    if args.handset_test:
        smoke.handset_test(args.package, args.apk)
        return
    if args.hdr_ae:
        smoke.hdr_ae(args.package, args.apk)
        return
    smoke.run(args.package, args.apk)
    if args.endurance:
        smoke.click("Long Exposure")
        smoke.click("Camera options")
        smoke.click("Advanced capture")
        smoke.endurance()


if __name__ == "__main__":
    main()
