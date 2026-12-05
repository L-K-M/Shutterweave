package ch.lkmc.shutterweave.core

/** Unweighted stack of already normalized bracket radiance estimates; validity is independent of sign. */
class BracketStack(private val width: Int, private val height: Int) {
    private val pixels=Math.multiplyExact(width,height)
    private val sum=DoubleArray(Math.multiplyExact(pixels,3))
    private val counts=IntArray(pixels)
    init { require(width>0 && height>0) }
    fun add(frame: LinearFrame) {
        require(frame.width==width && frame.height==height)
        for(p in 0 until pixels) if(frame.valid[p] && counts[p]<Int.MAX_VALUE && (0..2).all { frame.rgb[p*3+it].isFinite() }) {
            for(c in 0..2) sum[p*3+c]+=frame.rgb[p*3+c]
            counts[p]++
        }
    }
    fun mean(): LinearFrame {
        val rgb=FloatArray(sum.size); val valid=BooleanArray(pixels)
        for(p in 0 until pixels) if(counts[p]>0) {
            valid[p]=true; for(c in 0..2) rgb[p*3+c]=(sum[p*3+c]/counts[p]).toFloat()
        }
        return LinearFrame(width,height,rgb,valid)
    }
    /** For independent samples with a supplied, scene-independent variance estimate. */
    fun confidence(normalizedVariance: DoubleArray): FloatArray {
        require(normalizedVariance.size==pixels)
        return FloatArray(pixels) { p ->
            val v=normalizedVariance[p]
            if(counts[p]==0 || !v.isFinite() || v<=0) 0f else (counts[p]/v).coerceAtMost(Float.MAX_VALUE.toDouble()).toFloat()
        }
    }
}
