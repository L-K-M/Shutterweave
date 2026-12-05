package ch.lkmc.shutterweave.core

import kotlin.math.log2
import kotlin.math.pow

/** Ultra HDR v1 SDR-base single-channel metadata, in XMP log2 units. */
data class GainMapMetadata(val minLog2: Double,val maxLog2: Double,val gamma: Double,val offsetSdr: Double,val offsetHdr: Double,val capacityMinLog2: Double,val capacityMaxLog2: Double) {
    init {
        require(listOf(minLog2,maxLog2,gamma,offsetSdr,offsetHdr,capacityMinLog2,capacityMaxLog2).all { it.isFinite() })
        require(minLog2<=0 && maxLog2>=0 && maxLog2>=minLog2 && gamma>0 && offsetSdr>=0 && offsetHdr>=0 && capacityMinLog2>=0 && capacityMaxLog2>capacityMinLog2)
    }
}
/** Independent point reconstruction; caller handles filtering and linear color conversion. */
fun reconstructGain(sdr: Double, encodedGain: Double, displayBoost: Double, metadata: GainMapMetadata): Double {
    require(sdr.isFinite() && sdr>=0 && encodedGain.isFinite() && encodedGain in 0.0..1.0 && displayBoost.isFinite() && displayBoost>=1)
    val normalized=encodedGain.pow(1.0/metadata.gamma)
    val logGain=metadata.minLog2*(1-normalized)+metadata.maxLog2*normalized
    val weight=((log2(displayBoost)-metadata.capacityMinLog2)/(metadata.capacityMaxLog2-metadata.capacityMinLog2)).coerceIn(0.0,1.0)
    return (sdr+metadata.offsetSdr)*2.0.pow(logGain*weight)-metadata.offsetHdr
}
