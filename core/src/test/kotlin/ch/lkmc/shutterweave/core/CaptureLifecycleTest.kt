package ch.lkmc.shutterweave.core
import kotlin.test.*
class CaptureLifecycleTest {
    @Test fun timeoutAbortAndLatePair() {
        val c=CaptureLifecycle(7,0,10,20,5,2)
        assertEquals(CaptureAction.NONE,c.tick(9)); assertFalse(c.pair(7,10)); assertEquals(CaptureAction.ABORT,c.tick(10))
        assertFalse(c.pair(7,11)); assertEquals(CaptureAction.CLOSE,c.tick(12)); assertEquals(CapturePhase.FINISHED,c.phase)
    }
    @Test fun stopDrainsAndRejectsStaleCallbacks() {
        val c=CaptureLifecycle(2,0,10,20,5,2)
        assertTrue(c.pair(2,1)); assertFalse(c.pair(1,1000)); assertEquals(CaptureAction.STOP_REPEATING,c.stop(2))
        assertTrue(c.pair(2,4)); assertFalse(c.pair(2,7)); assertEquals(CaptureAction.ABORT,c.tick(7)); assertEquals(CaptureAction.CLOSE,c.tick(9))
        assertEquals(2,c.accepted)
    }
    @Test fun stalledCaptureTriggersNoProgressDeadline() {
        val c=CaptureLifecycle(1,0,10,20,5,2); assertTrue(c.pair(1,2))
        assertEquals(CaptureAction.NONE,c.tick(21)); assertEquals(CaptureAction.ABORT,c.tick(22))
    }
    @Test fun matchedTailClearsDrainWithoutEnteringOutput() {
        val capture = CaptureLifecycle(1, 0, 10, 20, 5, 2)
        assertTrue(capture.pair(1, 1))
        assertEquals(CaptureAction.STOP_REPEATING, capture.stop(2, setOf(42L, 43L)))
        assertFalse(capture.admitMatchedFrame(44, inWindow = true))
        assertFalse(capture.admitMatchedFrame(43, inWindow = false))
        assertEquals(1, capture.pendingDrainFrames)
        assertEquals(CaptureAction.NONE, capture.drainComplete(1, 3))
        assertTrue(capture.admitMatchedFrame(42, inWindow = true))
        assertEquals(CaptureAction.CLOSE, capture.drainComplete(1, 4))
    }

    @Test fun unresolvedDrainFrameReachesAbortDeadline() {
        val capture = CaptureLifecycle(1, 0, 10, 20, 5, 2)
        assertEquals(CaptureAction.STOP_REPEATING, capture.stop(2, setOf(42L)))
        assertEquals(CaptureAction.NONE, capture.drainComplete(1, 6))
        assertEquals(CaptureAction.ABORT, capture.drainComplete(1, 7))
        assertEquals(1, capture.pendingDrainFrames)
    }
}
