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
    private var gate = AeSettling(compensation, MINIMUM_STABLE_NS, MINIMUM_STABLE_NS)
    private var samples = 0
    private var shortReadback: AeReadback? = null
    private var longReadback: AeReadback? = null
    private var maxShortProduct = 0.0
    private var minLongProduct = Double.POSITIVE_INFINITY
    var driftRejected = 0
        private set
    var separationRejected = 0
        private set
    var shortBlockTimeouts = 0
        private set
    var longTimedOut = false
        private set
    val requestTag: String get() = "timed-ae-block-$block-step-$compensation"

    fun record(timestampNs: Long, appliedStep: Int?, aeReady: Boolean?, exposureNs: Long?, iso: Int?): Boolean {
        val accepted = gate.accept(timestampNs, appliedStep, aeReady, exposureNs, iso) &&
            acceptReadback(checkNotNull(exposureNs), checkNotNull(iso))
        if (recipe != StackRecipe.BRACKETED || longTimedOut) return accepted

        if (accepted) samples++
        if (samples == framesPerBlock) {
            startBlock(if (compensation == short) long else short)
        } else if (compensation == short && shortReadback != null && gate.elapsed(timestampNs) >= SHORT_TIMEOUT_NS) {
            // Keep the available short samples and give the long bracket time to settle.
            shortBlockTimeouts++
            startBlock(long)
        } else if (!accepted && compensation == long && gate.elapsed(timestampNs) >= LONG_TIMEOUT_NS) {
            longTimedOut = true
            startBlock(short)
        }
        return accepted
    }

    private fun acceptReadback(exposureNs: Long, iso: Int): Boolean {
        val isShort = compensation == short
        val reference = if (isShort) shortReadback else longReadback
        if (reference?.matches(exposureNs, iso) == false) {
            driftRejected++
            return false
        }
        val product = exposureNs.toDouble() * iso
        val separated = if (isShort) product * MIN_HDR_EXPOSURE_RATIO < minLongProduct
                        else product > maxShortProduct * MIN_HDR_EXPOSURE_RATIO
        if (!separated) {
            separationRejected++
            return false
        }
        // Keep each compensation's first accepted settings when AE reconverges or revisits it.
        if (isShort) {
            if (shortReadback == null) shortReadback = AeReadback(exposureNs, iso)
            maxShortProduct = maxOf(maxShortProduct, product)
        } else {
            if (longReadback == null) longReadback = AeReadback(exposureNs, iso)
            minLongProduct = minOf(minLongProduct, product)
        }
        return true
    }

    private fun startBlock(step: Int) {
        block++
        compensation = step
        gate = AeSettling(step, MINIMUM_STABLE_NS, MINIMUM_STABLE_NS)
        samples = 0
    }

    companion object {
        const val PROFILE_MARKER = ":settling=ae-state-v3"
        private const val MINIMUM_STABLE_NS = 300_000_000L
        private const val SHORT_TIMEOUT_NS = 2_500_000_000L
        private const val LONG_TIMEOUT_NS = 4_000_000_000L
    }
}
