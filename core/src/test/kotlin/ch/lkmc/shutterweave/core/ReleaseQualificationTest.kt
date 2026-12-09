package ch.lkmc.shutterweave.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ReleaseQualificationTest {
    private val key = ProfileKey("model", "firmware", "camera", "YUV_420_888", 640, 480, false,
        "photo-v1:LONG_EXPOSURE:BRACKETED:short=null:long=0:iso=null:frame=null:preview=null:physical=unreported")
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

    @Test fun importedRecordRequiresTheMatchingModeAndProductionPattern() {
        for (pattern in listOf("ae_ladder:physical=2", key.requestPattern.replace("LONG_EXPOSURE", "LIGHT_TRAILS"))) {
            val other = key.copy(requestPattern = pattern)
            val incompatible = evidence.copy(key = other, cold = run.copy(key = other),
                warm = evidence.warm.copy(key = other))
            assertEquals(QualificationState.UNVERIFIED, incompatible.evaluate().state)
        }
    }

    @Test fun oldAutomaticBracketsRequireNewEnduranceRuns() {
        val old = key.copy(requestPattern = "photo-v1:NIGHT_HDR:BRACKETED:shortAE=-3:longAE=3:preview=null:physical=2")
        val outdated = evidence.copy(mode = CaptureMode.NIGHT_HDR, key = old, cold = run.copy(key = old),
            warm = evidence.warm.copy(key = old))
        assertEquals("Repeat the AE capture with exposure-settling verification.", outdated.evaluate().reason)
    }

    @Test fun trailsRequireWitnessAndThePredictedWorstGap() {
        val trailKey = key.copy(requestPattern = key.requestPattern.replace("LONG_EXPOSURE", "LIGHT_TRAILS")
            .replace(":physical=", ":registration=tripod-v1${LightTrailAccumulator.PROFILE_MARKER}:physical="))
        val trails = evidence.copy(
            key = trailKey, cold = run.copy(key = trailKey), warm = evidence.warm.copy(key = trailKey),
            mode = CaptureMode.LIGHT_TRAILS, integrationRequired = true,
            witnesses = listOf(ExposureWitness(10_000_000, 10_100_000, 500_000)),
            trail = TrailScene(100.0, 5_000_000, .7, 1.0, 2, 3)
        )
        assertEquals(QualificationState.QUALIFIED, trails.evaluate().state)
        val oldKey = trailKey.copy(requestPattern = trailKey.requestPattern.replace(LightTrailAccumulator.PROFILE_MARKER, ""))
        assertEquals(QualificationState.UNVERIFIED, trails.copy(key = oldKey,
            cold = trails.cold.copy(key = oldKey), warm = trails.warm.copy(key = oldKey)).evaluate().state)
        assertEquals(10_100_000L, trails.effectiveExposure(10_000_000))
        assertEquals(QualificationState.UNVERIFIED, trails.copy(trail = trails.trail!!.copy(maximumGapNs = 20_000_000)).evaluate().state)
    }
}
