package ch.lkmc.shutterweave.core
import kotlin.test.*
class TrailTimingTest {
    @Test fun exposureWitnessAndMotionGap() {
        val witness=shutterWitness(20.0,200.0,1.0,10.0)
        assertEquals(.1,witness.exposureSeconds,1e-12); assertTrue(witness.uncertaintySeconds>.007)
        assertEquals(4.0,predictedTrailGapPixels(120_000_000,100_000_000,200.0),1e-12)
        assertEquals(0.0,predictedTrailGapPixels(90_000_000,100_000_000,200.0))
    }
    @Test fun rejectsUnmeasurableWitness() { assertFailsWith<IllegalArgumentException>{shutterWitness(1.0,0.0,0.0,0.0)} }
}
