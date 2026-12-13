package ch.lkmc.shutterweave.core

data class BracketMeasurement(val plan: BracketPlan?, val clipped: Double, val shadowSignal: Double?, val overlap: Double?)

fun meterBracketPair(short: LinearFrame, long: LinearFrame?, shortNs: Long, longNs: Long): BracketPlan? =
    measureBrackets(short, long, shortNs, longNs).plan

/** Measure the first registered means in the actual scene. Coordinates share the same crop. */
fun measureBrackets(short: LinearFrame, long: LinearFrame?, shortNs: Long, longNs: Long): BracketMeasurement {
    require(shortNs > 0 && longNs >= shortNs)
    if (long != null) require(short.width == long.width && short.height == long.height)
    val count = short.valid.size
    val stride = maxOf(1, count / 8192)
    val shadow = ArrayList<Double>()
    var sampled = 0
    var shortLost = 0
    var overlap = 0
    for (p in 0 until count step stride) {
        sampled++
        if (!short.valid[p]) shortLost++
        if (long != null && long.valid[p]) {
            val at = p * 3
            val luminance = .2126 * long.rgb[at] + .7152 * long.rgb[at + 1] + .0722 * long.rgb[at + 2]
            if (luminance.isFinite()) {
                shadow.add(luminance)
                if (short.valid[p] && luminance > .002) overlap++
            }
        }
    }
    val lowSignal = if (shadow.isEmpty()) 0.0 else {
        shadow.sort()
        shadow[(shadow.size - 1) / 10].coerceAtLeast(0.0)
    }
    val base = MeteredLevel(shortNs, shortLost.toDouble() / sampled, 0.0, 1.0)
    val levels = if (long != null) listOf(base, MeteredLevel(longNs, 1.0, lowSignal, overlap.toDouble() / sampled))
        else listOf(base)
    return BracketMeasurement(chooseBrackets(levels, .05, .002, .25), base.highlightClippedFraction,
        lowSignal.takeIf { shadow.isNotEmpty() }, levels.getOrNull(1)?.usableOverlapFraction)
}
