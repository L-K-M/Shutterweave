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
}
