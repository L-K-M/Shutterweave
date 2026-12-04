package org.shutterweave.core

/** Manual one-shot test schedule; no request may exceed the 30-second experiment cap. */
data class ExposureRequest(val tag: String, val exposureNs: Long, val iso: Int, val discardForSettling: Boolean)
fun exposureLadder(minNs: Long, maxNs: Long, startNs: Long, iso: Int, repeats: Int, settleFrames: Int): List<ExposureRequest> {
    require(minNs>0 && maxNs>=minNs && startNs in minNs..maxNs && iso>0 && repeats in 1..16 && settleFrames in 0..16)
    val limit=minOf(maxNs,30_000_000_000L); require(startNs<=limit)
    val levels=mutableListOf<Long>(); var value=startNs
    while(true) { levels.add(value); if(value>limit/2) break; value*=2 }
    val requests=mutableListOf<ExposureRequest>()
    // Revisit the baseline after the highest step to expose drift.
    for ((block,level) in (levels+levels.first()).withIndex()) {
        repeat(settleFrames+repeats) { index -> requests.add(ExposureRequest("block-$block-frame-$index",level,iso,index<settleFrames)) }
    }
    return requests
}
