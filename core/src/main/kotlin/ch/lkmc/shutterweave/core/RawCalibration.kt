package ch.lkmc.shutterweave.core

/** A dark sample contains both pedestal and residual dark signal and is subtracted once. */
data class RawCalibration(val dark: FloatArray, val saturation: IntArray, val bad: BooleanArray) {
    init { require(dark.size == saturation.size && bad.size == dark.size) }
}

data class RawPlane(val width: Int, val height: Int, val originX: Int, val originY: Int, val codes: IntArray, val cfa: IntArray) {
    init {
        require(width > 0 && height > 0 && width.toLong() * height == codes.size.toLong() && codes.size <= Int.MAX_VALUE / 3)
        require(cfa.size == 4 && cfa.count { it == 0 } == 1 && cfa.count { it == 1 } == 2 && cfa.count { it == 2 } == 1)
    }
    fun color(x: Int, y: Int) = cfa[((y + originY) and 1) * 2 + ((x + originX) and 1)]
}

/** Calibrate before demosaic; output validity excludes clipped, defective and incomplete support. */
fun calibrateAndDemosaic(raw: RawPlane, calibration: RawCalibration, exposure: Double, gain: Double): LinearFrame {
    require(calibration.dark.size == raw.codes.size && exposure.isFinite() && exposure > 0 && gain.isFinite() && gain > 0)
    require((exposure * gain).isFinite() && exposure * gain > 0)
    val count=raw.codes.size; val linear=FloatArray(count); val usable=BooleanArray(count)
    for (p in 0 until count) {
        val dark=calibration.dark[p]
        if (!calibration.bad[p] && dark.isFinite() && raw.codes[p] >= 0 && raw.codes[p] < calibration.saturation[p]) {
            val v=(raw.codes[p] - dark) / (exposure * gain)
            if (v.isFinite() && v in -Float.MAX_VALUE.toDouble()..Float.MAX_VALUE.toDouble()) { linear[p]=v.toFloat(); usable[p]=true }
        }
    }
    val rgb=FloatArray(count*3); val valid=BooleanArray(count)
    for (y in 0 until raw.height) for (x in 0 until raw.width) {
        val p=y*raw.width+x; var pixelValid=true
        for (color in 0..2) {
            var sum=0.0; var n=0; var contaminated=false
            for (yy in maxOf(0,y-1)..minOf(raw.height-1,y+1)) for (xx in maxOf(0,x-1)..minOf(raw.width-1,x+1)) {
                if (raw.color(xx,yy) != color) continue
                val q=yy*raw.width+xx
                if (!usable[q]) contaminated=true else { sum+=linear[q]; n++ }
            }
            if (n==0 || contaminated) pixelValid=false else rgb[p*3+color]=(sum/n).toFloat()
        }
        valid[p]=pixelValid
    }
    return LinearFrame(raw.width, raw.height, rgb, valid)
}

/** Mark differences in overlapping registered linear RGB; caller expands mask for motion edges. */
fun detectMotion(reference: LinearFrame, candidate: LinearFrame, threshold: Float): BooleanArray {
    require(reference.width==candidate.width && reference.height==candidate.height && threshold.isFinite() && threshold >= 0)
    return BooleanArray(reference.valid.size) { p ->
        !reference.valid[p] || !candidate.valid[p] || (0..2).any { c ->
            val a=reference.rgb[p*3+c]; val b=candidate.rgb[p*3+c]
            !a.isFinite() || !b.isFinite() || kotlin.math.abs(a-b)>threshold
        }
    }
}

/** Dilate motion support so leading and trailing edges share a coherent reference. */
fun expandMotion(mask: BooleanArray, width: Int, height: Int, radius: Int): BooleanArray {
    require(width > 0 && height > 0 && width.toLong()*height==mask.size.toLong() && radius in 0..64)
    val result=BooleanArray(mask.size)
    for (y in 0 until height) for (x in 0 until width) if (mask[y*width+x])
        for (yy in maxOf(0,y-radius)..minOf(height-1,y+radius)) for (xx in maxOf(0,x-radius)..minOf(width-1,x+radius)) result[yy*width+xx]=true
    return result
}
