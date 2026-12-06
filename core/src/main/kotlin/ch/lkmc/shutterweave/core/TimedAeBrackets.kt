package ch.lkmc.shutterweave.core

/** Drives sequential AE requests from matched results, within the caller's capture window. */
class TimedAeBrackets @JvmOverloads constructor(
    private val short: Int,
    private val long: Int,
    private val recipe: StackRecipe,
    private val framesPerBlock: Int = 8
) {
    init { require(short < long && framesPerBlock > 0) }

    private var block = 0
    var compensation: Int = if (recipe == StackRecipe.LONG_ONLY) long else short
        private set
    private var gate = AeSettling(compensation, MINIMUM_HOLD_NS)
    private var samples = 0
    var longTimedOut = false
        private set
    val requestTag: String get() = "timed-ae-block-$block-step-$compensation"

    fun record(timestampNs: Long, appliedStep: Int?, aeReady: Boolean?, exposureNs: Long?, iso: Int?): Boolean {
        val accepted = gate.accept(timestampNs, appliedStep, aeReady, exposureNs, iso)
        if (recipe != StackRecipe.BRACKETED || longTimedOut) return accepted

        if (accepted) samples++
        if (samples == framesPerBlock) {
            startBlock(if (compensation == short) long else short)
        } else if (!accepted && compensation == long && gate.elapsed(timestampNs) >= LONG_TIMEOUT_NS) {
            longTimedOut = true
            startBlock(short)
        }
        return accepted
    }

    private fun startBlock(step: Int) {
        block++
        compensation = step
        gate = AeSettling(step, MINIMUM_HOLD_NS)
        samples = 0
    }

    private companion object {
        const val MINIMUM_HOLD_NS = 300_000_000L
        const val LONG_TIMEOUT_NS = 4_000_000_000L
    }
}
