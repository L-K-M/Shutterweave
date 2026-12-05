import importlib.util
from pathlib import Path
import unittest


def import_script(name):
    spec = importlib.util.spec_from_file_location(name, Path(__file__).with_name(name + ".py"))
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


class LadderTest(unittest.TestCase):
    def ladder(self, signal, model="fixture"):
        frames = []
        for block, (exposure, value) in enumerate(zip((1_000, 2_000, 1_000), signal)):
            for index in range(4):
                code = value + index % 2
                patch = dict(sampleLeft=0, sampleTop=0, sampleRightExclusive=20, sampleBottomExclusive=12,
                             sites=[dict(site=site, count=50, min=code-1, q1=code-1, median=code,
                                         q3=code+1, max=code+1) for site in range(4)])
                frames.append(dict(tag=f"block-{block}-frame-{index}:sample", exposureNs=exposure,
                                   requestedExposureNs=exposure, sensitivity=100, requestedIso=100,
                                   gridPatchSites=[patch]))
        return dict(model=model, schema=1, format="RAW_SENSOR", pattern="manual_ladder", configured=True,
                    pairedDelivery=True, staticWhiteLevel=1024, frames=frames)

    def test_response_does_not_certify_shutter_timing(self):
        analyze = import_script("analyze-ladder").analyze
        result = analyze(self.ladder([120, 180, 120]), self.ladder([60, 60, 60]))
        self.assertTrue(result["responsePassed"])
        self.assertEqual(result["physicalTiming"], "unverified")

    def test_plausible_metadata_and_dark_current_do_not_pass_a_plateau(self):
        analyze = import_script("analyze-ladder").analyze
        self.assertFalse(analyze(self.ladder([120, 180, 120]), self.ladder([60, 120, 60]))["responsePassed"])

    def test_baseline_drift_and_identity_changes(self):
        analyze = import_script("analyze-ladder").analyze
        self.assertFalse(analyze(self.ladder([120, 180, 140]), self.ladder([60, 60, 60]))["baselineRevisitPassed"])
        with self.assertRaises(ValueError):
            analyze(self.ladder([120, 180, 120]), self.ladder([60, 60, 60], model="different"))


if __name__ == "__main__":
    unittest.main()
