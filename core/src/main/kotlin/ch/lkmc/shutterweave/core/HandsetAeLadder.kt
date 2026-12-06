package ch.lkmc.shutterweave.core

/** Holds each compensation on consecutive requests until its readback is stable or it times out. */
class HandsetAeLadder(base: Int, low: Int, high: Int) {
    companion object {
        const val MIN_SETTLING_NS = 1_500_000_000L
        const val MAX_SETTLING_NS = 5_000_000_000L
        const val SAMPLES_PER_STEP = 8
    }

    private val steps = intArrayOf(base, low, high, base)
    private var block = 0
    private var gate = AeSettling(base, MIN_SETTLING_NS)
    private var samples = 0
    var timedOutBlocks = 0
        private set

    val finished: Boolean get() = block == steps.size
    val compensation: Int get() = steps[block]
    val requestTag: String get() = "ae-block-$block-step-$compensation"

    // The ImageReader may deliver the pixels before the matching AE metadata.
    fun needsGrid(timestampNs: Long): Boolean = gate.pastMinimumHold(timestampNs)

    fun record(timestampNs: Long, appliedStep: Int?, aeReady: Boolean?, exposureNs: Long?, iso: Int?, hasGrid: Boolean): String {
        val tag = requestTag
        if (gate.accept(timestampNs, appliedStep, aeReady, exposureNs, iso) && hasGrid) {
            samples++
            if (samples == SAMPLES_PER_STEP) nextBlock()
            return "$tag:sample"
        }
        if (gate.elapsed(timestampNs) >= MAX_SETTLING_NS) {
            timedOutBlocks++
            nextBlock()
            return "$tag:timeout"
        }
        return "$tag:settling"
    }

    private fun nextBlock() {
        block++
        samples = 0
        if (!finished) gate = AeSettling(compensation, MIN_SETTLING_NS)
    }
}
