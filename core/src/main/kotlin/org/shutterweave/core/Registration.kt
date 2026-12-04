package org.shutterweave.core

import kotlin.math.abs

/** Integer RGB translation estimate. Caller must validate with independent scene patches. */
data class Translation(val dx: Int, val dy: Int, val error: Double, val samples: Int)
fun estimateTranslation(reference: LinearFrame, candidate: LinearFrame, radius: Int, residualCap: Float, minSamples: Int): Translation? {
    require(reference.width==candidate.width && reference.height==candidate.height && radius in 0..32 && residualCap.isFinite() && residualCap>0 && minSamples>0)
    var best: Translation?=null
    for (dy in -radius..radius) for (dx in -radius..radius) {
        var error=0.0; var count=0
        for (y in 0 until reference.height) for (x in 0 until reference.width) {
            val xx=x.toLong()+dx; val yy=y.toLong()+dy
            if (xx !in 0 until reference.width.toLong() || yy !in 0 until reference.height.toLong()) continue
            val p=y*reference.width+x; val q=yy.toInt()*reference.width+xx.toInt()
            if (!reference.valid[p] || !candidate.valid[q]) continue
            var valid=true; var residual=0.0
            for (c in 0..2) { val a=reference.rgb[3*p+c]; val b=candidate.rgb[3*q+c]; if (!a.isFinite() || !b.isFinite()) { valid=false; break }; residual+=abs(a-b) }
            if (valid) { error+=minOf(residual/3,residualCap.toDouble()); count++ }
        }
        if (count>=minSamples) {
            val mean=error/count
            val current=best
            if (current==null || mean<current.error || (mean==current.error && abs(dx)+abs(dy)<abs(current.dx)+abs(current.dy))) best=Translation(dx,dy,mean,count)
        }
    }
    return best
}
fun translate(frame: LinearFrame, shift: Translation): LinearFrame {
    val rgb=FloatArray(frame.rgb.size); val valid=BooleanArray(frame.valid.size)
    for (y in 0 until frame.height) for (x in 0 until frame.width) {
        val xx=x.toLong()+shift.dx; val yy=y.toLong()+shift.dy
        if (xx !in 0 until frame.width.toLong() || yy !in 0 until frame.height.toLong()) continue
        val to=y*frame.width+x; val from=yy.toInt()*frame.width+xx.toInt()
        if(frame.valid[from]) { valid[to]=true; for(c in 0..2) rgb[to*3+c]=frame.rgb[from*3+c] }
    }
    return LinearFrame(frame.width,frame.height,rgb,valid)
}
