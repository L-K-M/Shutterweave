package ch.lkmc.shutterweave.core

/** Pre-measured, settled, independently verified exposure candidate. Fractions are in [0,1]. */
data class MeteredLevel(val exposureNs: Long, val highlightClippedFraction: Double, val shadowSignal: Double, val usableOverlapFraction: Double) {
    init { require(exposureNs>0 && highlightClippedFraction.isFinite() && highlightClippedFraction in 0.0..1.0 && shadowSignal.isFinite() && shadowSignal>=0 && usableOverlapFraction.isFinite() && usableOverlapFraction in 0.0..1.0) }
}
data class BracketPlan(val short: MeteredLevel, val long: MeteredLevel?)

/** Proposes only among measured levels; photographic acceptance is a separate gate. */
fun chooseBrackets(levels: List<MeteredLevel>, maxHighlightClipped: Double, minimumShadowSignal: Double, minimumOverlap: Double): BracketPlan? {
    require(maxHighlightClipped in 0.0..1.0 && minimumShadowSignal.isFinite() && minimumShadowSignal>=0 && minimumOverlap in 0.0..1.0)
    val ordered=levels.sortedBy { it.exposureNs }
    val short=ordered.filter { it.highlightClippedFraction<=maxHighlightClipped }.maxByOrNull { it.exposureNs } ?: return null
    val long=ordered.filter { it.exposureNs>short.exposureNs && it.shadowSignal>=minimumShadowSignal && it.usableOverlapFraction>=minimumOverlap }.maxByOrNull { it.shadowSignal }
    return BracketPlan(short,long)
}
