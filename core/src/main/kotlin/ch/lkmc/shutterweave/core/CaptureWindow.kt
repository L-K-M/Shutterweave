package ch.lkmc.shutterweave.core

/** Sensor-clock membership and union of accepted verified first-row intervals. */
class CaptureWindow(private val durationNs: Long) {
    init { require(durationNs in 1..60_000_000_000L) }
    data class Cadence(val medianStartIntervalNs: Long, val maxStartIntervalNs: Long)

    private var start: Long? = null
    private var frozen = false
    // Half-open intervals keyed by their start, disjoint and ordered.
    private val intervals = java.util.TreeMap<Long, Long>()
    private var covered = 0L
    private val acceptedStarts = LongArray(4096)
    var accepted: Int = 0; private set
    var unverified: Int = 0; private set
    var rejected: Int = 0; private set
    /** Anchor at the first exposure start even if its image is subsequently dropped. */
    fun anchor(firstSensorStart: Long) { check(!frozen && start == null); start = firstSensorStart }
    fun accept(sensorStart: Long, verifiedExposureNs: Long?): Boolean {
        check(!frozen)
        val origin = checkNotNull(start)
        val offset = try { Math.subtractExact(sensorStart, origin) } catch (_: ArithmeticException) { rejected++; return false }
        if (offset < 0 || offset >= durationNs || (verifiedExposureNs != null && (verifiedExposureNs <= 0 || verifiedExposureNs > durationNs - offset))) { rejected++; return false }
        if (verifiedExposureNs != null) {
            var begin = offset
            var end = offset + verifiedExposureNs
            val floor = intervals.floorEntry(begin)
            val touchesFloor = floor != null && floor.value >= begin
            if (!touchesFloor && intervals.size >= 4096 && (intervals.ceilingKey(begin) ?: Long.MAX_VALUE) > end) {
                rejected++
                return false
            }
            if (touchesFloor) {
                begin = floor.key
                end = maxOf(end, floor.value)
                covered -= floor.value - floor.key
                intervals.remove(floor.key)
            }
            while (true) {
                val following = intervals.ceilingEntry(begin) ?: break
                if (following.key > end) break
                end = maxOf(end, following.value)
                covered -= following.value - following.key
                intervals.remove(following.key)
            }
            intervals[begin] = end
            covered += end - begin
        } else unverified++
        if (accepted < acceptedStarts.size) acceptedStarts[accepted] = offset
        accepted++
        return true
    }
    fun freeze() { frozen = true }
    /** Null when any accepted frame has unverified duration; a partial sum is not a total. */
    fun verifiedIntegrationNs(): Long? = if (unverified > 0) null else covered

    /** Start-to-start intervals work even when effective shutter duration is unknown. */
    fun acceptedCadence(): Cadence? {
        if (accepted !in 2..acceptedStarts.size) return null
        val starts = acceptedStarts.copyOf(accepted).apply { sort() }
        val spacing = LongArray(starts.size - 1) { starts[it + 1] - starts[it] }.apply { sort() }
        val median = (spacing[(spacing.size - 1) / 2] + spacing[spacing.size / 2]) / 2
        return Cadence(median, spacing.last())
    }

    /** Largest internal first-row gap. Edges of the requested window are reported separately. */
    fun largestAcceptedGapNs(): Long? {
        if (unverified > 0 || intervals.isEmpty()) return null
        var maximum = 0L
        var end = intervals.firstEntry().value
        for ((start, nextEnd) in intervals.tailMap(intervals.firstKey(), false)) {
            maximum = maxOf(maximum, start - end)
            end = nextEnd
        }
        return maximum
    }
}
