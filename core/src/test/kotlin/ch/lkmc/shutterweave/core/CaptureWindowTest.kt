package ch.lkmc.shutterweave.core

import kotlin.test.*

class CaptureWindowTest {
    @Test fun intervalsAreUnionedAndBoundaryEnforced() {
        val w=CaptureWindow(100); w.anchor(1000)
        assertTrue(w.accept(1000, 30)); assertTrue(w.accept(1020, 30)); assertTrue(w.accept(1090,10))
        assertFalse(w.accept(1091,10)); assertFalse(w.accept(999,1)); assertEquals(60L,w.verifiedIntegrationNs())
        w.freeze(); assertFailsWith<IllegalStateException> { w.accept(1000, 1) }
    }
    @Test fun unknownExposureCannotClaimTotal() {
        val w=CaptureWindow(100); w.anchor(10); assertTrue(w.accept(10,null)); assertNull(w.verifiedIntegrationNs())
    }

    @Test fun startCadenceUsesOnlyAcceptedFramesInSensorOrder() {
        val window = CaptureWindow(100)
        window.anchor(1000)
        assertNull(window.acceptedCadence())
        assertTrue(window.accept(1060, null))
        assertNull(window.acceptedCadence())
        assertFalse(window.accept(1070, 40))
        assertTrue(window.accept(1010, 5))
        assertTrue(window.accept(1080, null))
        assertTrue(window.accept(1021, null))
        window.freeze()
        val cadence = assertNotNull(window.acceptedCadence())
        assertEquals(20L, cadence.medianStartIntervalNs)
        assertEquals(39L, cadence.maxStartIntervalNs)
        assertNull(window.verifiedIntegrationNs())
        assertNull(window.largestAcceptedGapNs())
    }

    @Test fun exceedingCadenceCapacityKeepsTheOutputFrames() {
        val window = CaptureWindow(10_000)
        window.anchor(0)
        for (start in 0L..4096L) assertTrue(window.accept(start, null))
        assertEquals(4097, window.accepted)
        assertNull(window.acceptedCadence())
    }
}
