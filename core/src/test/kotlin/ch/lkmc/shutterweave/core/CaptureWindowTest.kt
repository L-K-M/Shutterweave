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
}
