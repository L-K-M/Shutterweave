package org.shutterweave.core

/** Sensor-clock membership and union of accepted verified first-row intervals. */
class CaptureWindow(private val durationNs: Long) {
    init { require(durationNs in 1..60_000_000_000L) }
    private var start: Long? = null
    private var frozen = false
    private val intervals = mutableListOf<LongRange>() // half-open: last field stores exclusive end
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
            var begin = offset; var end = offset + verifiedExposureNs
            val merged = intervals.toMutableList()
            val iterator = merged.iterator()
            while (iterator.hasNext()) {
                val existing = iterator.next()
                if (existing.first <= end && existing.last >= begin) {
                    begin = minOf(begin, existing.first); end = maxOf(end, existing.last); iterator.remove()
                }
            }
            // Avoid unbounded memory on a malformed or excessively fragmented stream.
            if (merged.size >= 4096) { rejected++; return false }
            merged.add(begin..end); intervals.clear(); intervals.addAll(merged.sortedBy { it.first })
        } else unverified++
        accepted++
        return true
    }
    fun freeze() { frozen = true }
    /** Null when any accepted frame has unverified duration; a partial sum is not a total. */
    fun verifiedIntegrationNs(): Long? {
        if (unverified > 0) return null
        if (intervals.isEmpty()) return 0
        val sorted = intervals.sortedBy { it.first }
        var begin = sorted[0].first; var end = sorted[0].last; var total = 0L
        for (i in 1 until sorted.size) {
            val next = sorted[i]
            if (next.first <= end) end = maxOf(end, next.last) else { total += end - begin; begin = next.first; end = next.last }
        }
        return total + end - begin
    }
}
