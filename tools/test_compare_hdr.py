import json
from pathlib import Path
import struct
import tempfile
import unittest
from zipfile import ZipFile

from test_analyze_ladder import import_script


class MatchedHdrTest(unittest.TestCase):
    def test_two_independent_pairs_and_common_geometry(self):
        compare = import_script("compare-hdr").compare
        with tempfile.TemporaryDirectory() as directory:
            groups = {}
            for recipe, noise in (("BRACKETED", .01), ("SHORT_ONLY", .03), ("LONG_ONLY", .005)):
                groups[recipe] = []
                for frame in range(4):
                    path = Path(directory, f"{recipe}-{frame}.zip")
                    groups[recipe].append(path)
                    profile = dict(pattern=f"photo-v1:NIGHT_HDR:{recipe}:short=100", width=8, height=4)
                    report = dict(completedWindow=True, windowNs=5_000_000_000, evidenceId=path.stem,
                                  outputWidth=8, outputHeight=4, stackRecipe=recipe, profileIdentity=profile)
                    sign = 1 if frame % 2 else -1
                    rgb = [sample for pixel in range(32)
                           for sample in [.2 + sign * noise * (-1 if pixel % 2 else 1)] * 3]
                    with ZipFile(path, "w") as zipfile:
                        zipfile.writestr("report.json", json.dumps(report))
                        zipfile.writestr("reference.pfm", b"PF\n8 4\n-1.0\n" + struct.pack("<96f", *rgb))
                        zipfile.writestr("validity.pgm", b"P5\n8 4\n255\n" + bytes([255] * 32))
            result = compare(groups, (0, 0, 8, 4))
            self.assertTrue(result["shadowNoisePassed"])
            for ratio in result["shadowNoiseRatios"]:
                self.assertAlmostEqual(ratio, 1/3, places=5)
            bracket = groups["BRACKETED"][1]
            with ZipFile(bracket) as archive:
                entries = {name: archive.read(name) for name in archive.namelist()}
            report = json.loads(entries["report.json"])
            for fallback in (dict(shortStackFallback=True), dict(outputRecipe="SHORT_ONLY")):
                with self.subTest(fallback=fallback):
                    with ZipFile(bracket, "w") as archive:
                        for name, data in entries.items():
                            if name == "report.json":
                                data = json.dumps(dict(report, **fallback))
                            archive.writestr(name, data)
                    with self.assertRaisesRegex(ValueError, "did not render the requested"):
                        compare(groups, (0, 0, 8, 4))
            groups["BRACKETED"][1] = groups["BRACKETED"][0]
            with self.assertRaisesRegex(ValueError, "four independent runs"):
                compare(groups, (0, 0, 8, 4))


class HandsetBundleTest(unittest.TestCase):
    def bundle(self, directory, interrupted=False, fallback=False, duplicate=False):
        from io import BytesIO
        path = Path(directory, "test.zip")
        with ZipFile(path, "w") as archive:
            names = []
            for frame in range(4):
                for recipe in ("SHORT_ONLY", "BRACKETED", "LONG_ONLY"):
                    name = f"{frame}-{recipe}.zip"
                    names.append(name)
                    raw = BytesIO()
                    value = .02 if recipe == "SHORT_ONLY" else .01
                    sign = 1 if frame % 2 else -1
                    rgb = [channel for i in range(16)
                           for channel in [.2 + sign * value * (-1 if i % 2 else 1)] * 3]
                    profile = dict(pattern=f"photo-v1:NIGHT_HDR:{recipe}:shortAE=-3:longAE=0:physical=2")
                    report = dict(completedWindow=True, evidenceId=name, windowNs=10000000000,
                                  profileIdentity=profile, stackRecipe=recipe, outputRecipe=recipe,
                                  outputWidth=4, outputHeight=4, hdrFusionStatus="FUSED",
                                  shortStackFallback=fallback and recipe == "BRACKETED",
                                  frames=[dict(tag="level:sample", requestedAeCompensation=step,
                                               exposureNs=1 if step == -3 else 3, sensitivity=50)
                                          for step in ([-3, 0] if recipe == "BRACKETED" else
                                                       [-3] if recipe == "SHORT_ONLY" else [0])])
                    with ZipFile(raw, "w") as inner:
                        inner.writestr("report.json", json.dumps(report))
                        inner.writestr("reference.pfm", b"PF\n4 4\n-1.0\n" + struct.pack("<48f", *rgb))
                        validity = bytes([0 if recipe == "LONG_ONLY" and i >= 8 else 255 for i in range(16)])
                        inner.writestr("validity.pgm", b"P5\n4 4\n255\n" + validity)
                    archive.writestr(name, raw.getvalue())
            if duplicate:
                names[1] = names[0]
            archive.writestr("manifest.json", json.dumps(dict(schema=3, interrupted=interrupted,
                                                              comparisons=names)))
        return path

    def test_auto_comparison(self):
        tool = import_script("compare-hdr")
        with tempfile.TemporaryDirectory() as directory:
            path = self.bundle(directory)
            result = tool.compare_bundle(path, (0, 0, 4, 2), (0, 2, 4, 2))
            self.assertTrue(result["shadowNoisePassed"])
            self.assertEqual(result["highlight"]["lostInLongPixels"], 8)
            self.assertGreater(result["highlight"]["edgeContrast"]["BRACKETED"][0], 0)
            for fault in ("interrupted", "fallback", "duplicate"):
                with self.subTest(fault=fault), self.assertRaises(ValueError):
                    tool.compare_bundle(self.bundle(directory, **{fault: True}), (0, 0, 4, 2))
