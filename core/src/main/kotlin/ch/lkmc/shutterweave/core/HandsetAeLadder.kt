package ch.lkmc.shutterweave.core

/** Holds each compensation on consecutive requests before counting samples. */
class HandsetAeLadder(base: Int, low: Int, high: Int) {
    companion object {
        const val MIN_SETTLING_NS = 1_500_000_000L
        const val SAMPLES_PER_STEP = 8
    }

    private val steps = intArrayOf(base, low, high, base)
    private var block = 0
    private var firstTimestampNs: Long? = null
    private var samples = 0

    val finished: Boolean get() = block == steps.size
    val compensation: Int get() = steps[block]
    val requestTag: String get() = "ae-block-$block-step-$compensation"

    fun isSample(timestampNs: Long): Boolean =
        firstTimestampNs?.let { timestampNs - it >= MIN_SETTLING_NS } ?: false

    fun record(timestampNs: Long): String {
        val tag = requestTag
        if (firstTimestampNs == null) firstTimestampNs = timestampNs
        if (!isSample(timestampNs)) return "$tag:settling"

        samples++
        if (samples == SAMPLES_PER_STEP) {
            block++
            firstTimestampNs = null
            samples = 0
        }
        return "$tag:sample"
    }
}
