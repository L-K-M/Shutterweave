import unittest

from test_analyze_ladder import import_script


class SettlingTest(unittest.TestCase):
    def test_stale_pixel_response_counts_as_unsettled_with_correct_readback(self):
        analyze = import_script("analyze-settling").compare
        def frame(index, tag, exposure, pixel):
            return dict(frame=index, timestampNs=index*1_000, tag=tag, requestedExposureNs=exposure,
                        exposureNs=exposure, requestedIso=100, sensitivity=100,
                        centerHalfPatchSites=[dict(site=0,count=20,median=pixel)])
        steady = dict(pairedDelivery=True, frames=[
            frame(i, f"block-0-frame-{i}:sample", 100, 45) for i in range(4)] + [
            frame(i+4, f"block-1-frame-{i}:sample", 200, 90) for i in range(4)])
        switches = dict(pairedDelivery=True, pattern="burst_switch", frames=[
            frame(0,"block-long-0:settling",200,45), frame(1,"block-long-1:sample",200,90),
            frame(2,"block-long-2:sample",200,91), frame(3,"block-long-3:sample",200,90)])
        result = analyze(steady, switches)
        self.assertEqual(result["settlingFrames"], {"long":1})
        self.assertTrue(result["observations"][0]["metadataMatched"])
        self.assertFalse(result["observations"][0]["patchBandsMatched"])
