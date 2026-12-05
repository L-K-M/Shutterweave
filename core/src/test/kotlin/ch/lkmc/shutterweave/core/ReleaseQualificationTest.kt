package ch.lkmc.shutterweave.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ReleaseQualificationTest {
    private val key = ProfileKey("model", "firmware", "camera", "YUV_420_888", 640, 480, false, "repeating")
    private val limits = AcceptanceLimits(600, .2, 256_000, 3_000_000_000)
    private val run = EnduranceRun(key, "cold-report", 60_000_000_000L, 800, 120, 130_000, 1_000_000_000, true)
    private val evidence = ReleaseEvidence(
        key, CaptureMode.LONG_EXPOSURE, limits, run, run.copy(evidenceId = "warm-report"), true, true, true,
        "water-comparison", emptyList(), false, true, null, null, false, emptyList(), false
    )

    @Test fun creativeAverageCanPassWithUnverifiedIntegration() {
        assertEquals(QualificationState.QUALIFIED, evidence.evaluate().state)
        assertNull(evidence.effectiveExposure(10_000_000))
        assertEquals(QualificationState.UNVERIFIED, evidence.copy(integrationRequired = true).evaluate().state)
    }

    @Test fun mismatchedProfileAndUnmeasuredRunsRemainUnverified() {
        assertEquals(QualificationState.UNVERIFIED, evidence.copy(warm = run.copy(key = key.copy(width = 320))).evaluate().state)
        assertEquals(QualificationState.UNVERIFIED, evidence.copy(warm = run).evaluate().state)
        assertEquals(QualificationState.UNVERIFIED, evidence.copy(warm = evidence.warm.copy(drops = 250)).evaluate().state)
    }

    @Test fun trailsRequireWitnessAndThePredictedWorstGap() {
        val trails = evidence.copy(
            mode = CaptureMode.LIGHT_TRAILS, integrationRequired = true,
            witnesses = listOf(ExposureWitness(10_000_000, 10_100_000, 500_000)),
            trail = TrailScene(100.0, 5_000_000, .7, 1.0, 2, 3)
        )
        assertEquals(QualificationState.QUALIFIED, trails.evaluate().state)
        assertEquals(10_100_000L, trails.effectiveExposure(10_000_000))
        assertEquals(QualificationState.UNVERIFIED, trails.copy(trail = trails.trail!!.copy(maximumGapNs = 20_000_000)).evaluate().state)
    }
}
