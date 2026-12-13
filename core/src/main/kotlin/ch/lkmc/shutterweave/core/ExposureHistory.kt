package ch.lkmc.shutterweave.core

/** Time-indexed cumulative previews. The finished photo lives separately. */
class ExposureHistory<T : Any> {
    private data class Sample<T>(val atMs: Long, val value: T)
    private val samples = mutableListOf<Sample<T>>()
    val size get() = samples.size

    fun at(index: Int) = samples[index].value
    fun timeMs(index: Int) = samples[index].atMs

    fun nearest(atMs: Long): Int = samples.indices.minBy { kotlin.math.abs(timeMs(it) - atMs) }

    fun add(atMs: Long, value: T) {
        require(atMs >= 0 && (size == 0 || atMs > timeMs(size - 1)))
        samples.add(Sample(atMs, value))
        // Remove the point that leaves the shortest gap. Keep both ends even on a long take.
        if (size > MAX_PREVIEWS) {
            samples.removeAt((1 until samples.lastIndex).minBy { timeMs(it + 1) - timeMs(it - 1) })
        }
    }

    private companion object {
        // At most 17 MiB with the camera's existing 512px ARGB_8888 previews.
        const val MAX_PREVIEWS = 17
    }
}
