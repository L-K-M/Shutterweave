package ch.lkmc.shutterweave.core

enum class CapturePhase { STARTING, CAPTURING, DRAINING, ABORTING, FINISHED }
enum class CaptureAction { NONE, STOP_REPEATING, ABORT, CLOSE }

/** Serial-owner app-clock deadlines; camera callbacks from older generations are ignored. */
class CaptureLifecycle(val generation: Long, startNs: Long, private val firstTimeoutNs: Long, private val progressTimeoutNs: Long, private val drainTimeoutNs: Long, private val abortGraceNs: Long) {
    init { require(startNs>=0 && firstTimeoutNs>0 && progressTimeoutNs>0 && drainTimeoutNs>0 && abortGraceNs>0) }
    var phase=CapturePhase.STARTING; private set
    var accepted=0; private set
    private var lastProgress=startNs
    private var entered=startNs
    private var lastNow=startNs
    private val drainFrames = mutableSetOf<Long>()
    val pendingDrainFrames: Int get() = drainFrames.size
    private fun checkClock(now: Long) { require(now>=lastNow); lastNow=now }
    fun pair(gen: Long, now: Long): Boolean {
        if(gen!=generation || phase==CapturePhase.ABORTING || phase==CapturePhase.FINISHED) return false
        checkClock(now)
        if ((phase==CapturePhase.STARTING && now-entered>=firstTimeoutNs) ||
            (phase==CapturePhase.CAPTURING && now-lastProgress>=progressTimeoutNs) ||
            (phase==CapturePhase.DRAINING && now-entered>=drainTimeoutNs)) return false
        accepted++; lastProgress=now; if(phase==CapturePhase.STARTING) phase=CapturePhase.CAPTURING
        return true
    }
    fun stop(now: Long, inFlight: Set<Long> = emptySet()): CaptureAction {
        checkClock(now)
        if(phase!=CapturePhase.STARTING && phase!=CapturePhase.CAPTURING) return CaptureAction.NONE
        drainFrames.addAll(inFlight)
        phase=CapturePhase.DRAINING; entered=now; return CaptureAction.STOP_REPEATING
    }
    fun frameSettled(frameNumber: Long): Boolean = drainFrames.remove(frameNumber)

    fun admitMatchedFrame(frameNumber: Long, inWindow: Boolean): Boolean {
        // Delivery settles a pending frame even when its exposure began after the window.
        val expected = phase != CapturePhase.DRAINING || frameSettled(frameNumber)
        return expected && inWindow
    }

    fun drainComplete(gen: Long, now: Long): CaptureAction {
        if(gen!=generation || phase!=CapturePhase.DRAINING) return CaptureAction.NONE
        checkClock(now)
        if(now-entered>=drainTimeoutNs) return tick(now)
        if(drainFrames.isNotEmpty()) return CaptureAction.NONE
        phase=CapturePhase.FINISHED; return CaptureAction.CLOSE
    }
    fun tick(now: Long): CaptureAction {
        checkClock(now)
        val timeout=when(phase) {
            CapturePhase.STARTING -> now-entered>=firstTimeoutNs
            CapturePhase.CAPTURING -> now-lastProgress>=progressTimeoutNs
            CapturePhase.DRAINING -> now-entered>=drainTimeoutNs
            else -> false
        }
        if(timeout) { phase=CapturePhase.ABORTING; entered=now; return CaptureAction.ABORT }
        if(phase==CapturePhase.ABORTING && now-entered>=abortGraceNs) { phase=CapturePhase.FINISHED; return CaptureAction.CLOSE }
        return CaptureAction.NONE
    }
}
