package ch.lkmc.shutterweave.core

import kotlin.math.sqrt

data class ShutterWitness(val exposureSeconds:Double,val uncertaintySeconds:Double)
/** Independent witness from a timed, unsaturated moving light; caller supplies fit uncertainties. */
fun shutterWitness(blurPixels:Double, speedPixelsPerSecond:Double, blurUncertainty:Double, speedUncertainty:Double):ShutterWitness {
    require(listOf(blurPixels,speedPixelsPerSecond,blurUncertainty,speedUncertainty).all { it.isFinite() })
    require(blurPixels>0 && speedPixelsPerSecond>0 && blurUncertainty>=0 && speedUncertainty>=0)
    val exposure=blurPixels/speedPixelsPerSecond
    require(exposure.isFinite() && exposure<=30)
    val error=exposure*sqrt((blurUncertainty/blurPixels)*(blurUncertainty/blurPixels)+(speedUncertainty/speedPixelsPerSecond)*(speedUncertainty/speedPixelsPerSecond))
    require(error.isFinite()); return ShutterWitness(exposure,error)
}
/** First-row expected gap; rolling shutter and image-space results require separate validation. */
fun predictedTrailGapPixels(startDeltaNs:Long, verifiedExposureNs:Long, speedPixelsPerSecond:Double):Double {
    require(startDeltaNs>=0 && verifiedExposureNs>0 && speedPixelsPerSecond.isFinite() && speedPixelsPerSecond>=0)
    return maxOf(0L,startDeltaNs-verifiedExposureNs)/1_000_000_000.0*speedPixelsPerSecond
}
