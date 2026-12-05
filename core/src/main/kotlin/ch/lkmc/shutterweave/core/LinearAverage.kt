package ch.lkmc.shutterweave.core

/** Online exposure-weighted mean of already calibrated linear radiance samples. */
class LinearAverage(private val size: Int) {
    private val sum = DoubleArray(size)
    private val weights = DoubleArray(size)
    init { require(size > 0) }
    fun add(radiance: DoubleArray, valid: BooleanArray, exposure: Double) {
        require(radiance.size == size && valid.size == size && exposure.isFinite() && exposure > 0)
        for (i in 0 until size) if (valid[i] && radiance[i].isFinite()) {
            sum[i] += radiance[i] * exposure
            weights[i] += exposure
        }
    }
    fun value(index: Int): Double? = if (weights[index] > 0) sum[index] / weights[index] else null
}

/** Preserve signed dark residuals; caller establishes exposure and gain experimentally. */
fun normalize(raw: Double, dark: Double, exposure: Double, gain: Double): Double {
    require(exposure.isFinite() && exposure > 0 && gain.isFinite() && gain > 0)
    return (raw - dark) / (exposure * gain)
}
