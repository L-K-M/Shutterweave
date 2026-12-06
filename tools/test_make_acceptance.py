import importlib.util
import unittest
from pathlib import Path

spec = importlib.util.spec_from_file_location("make_acceptance", Path(__file__).with_name("make-acceptance.py"))
acceptance = importlib.util.module_from_spec(spec)
spec.loader.exec_module(acceptance)


class AcceptancePackagingTest(unittest.TestCase):
    def test_bracketed_recipe_cannot_be_qualified_with_a_short_stack_fallback(self):
        report = dict(
            profileIdentity={"pattern": "photo-v1:NIGHT_HDR:BRACKETED:shortAE=-3:longAE=3:physical=lens"},
            evidenceId="capture-1", windowNs=60_000_000_000, creativeFrames=24,
            droppedForOutput=12, peakMeasuredPssKb=100_000, finishRenderNs=1_000_000,
            completedWindow=True, sdrPublished=True,
            lastExportMeasurement={"observedMaxPssKb": 105_000, "elapsedNs": 1_000_000},
        )
        self.assertEqual(24, acceptance.run_summary(report)["creativeFrames"])
        with self.assertRaisesRegex(ValueError, "short stack"):
            acceptance.run_summary(dict(report, shortStackFallback=True))
