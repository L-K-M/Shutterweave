package org.shutterweave.core

import kotlin.math.abs

/** Repeated background-corrected patch measurements at one applied exposure and gain. */
data class ResponseLevel(val exposureNs: Long, val gain: Double, val samples: List<Double>) {
    init { require(exposureNs > 0 && gain.isFinite() && gain > 0 && samples.size >= 4 && samples.all { it.isFinite() }) }
}
data class ResponseResult(val passed: Boolean, val reason: String)

/** A raw signal consistency gate, not an independent shutter witness or mode qualification. */
fun checkRawResponse(short: ResponseLevel, long: ResponseLevel): ResponseResult {
    fun quantile(values: List<Double>, fraction: Double): Double {
        val sorted = values.sorted(); val index = fraction * (sorted.size - 1)
        val lower = index.toInt(); val part = index - lower
        return sorted[lower] * (1 - part) + sorted[kotlin.math.min(lower + 1, sorted.lastIndex)] * part
    }
    val shortMedian = quantile(short.samples, .5); val longMedian = quantile(long.samples, .5)
    if (shortMedian <= 0 || longMedian <= 0) return ResponseResult(false, "Patch is at or below the corrected noise floor")
    if (quantile(short.samples,.75) >= quantile(long.samples,.25)) return ResponseResult(false, "Response bands overlap")
    val appliedRatio = (long.exposureNs.toDouble() / short.exposureNs) * (long.gain / short.gain)
    val measuredRatio = longMedian / shortMedian
    if (!appliedRatio.isFinite() || appliedRatio <= 1 || !measuredRatio.isFinite() || abs(measuredRatio / appliedRatio - 1) > .15)
        return ResponseResult(false, "Pixel ratio disagrees with applied exposure and gain")
    return ResponseResult(true, "Patch response is consistent; independent timing and other protocol checks remain required")
}
