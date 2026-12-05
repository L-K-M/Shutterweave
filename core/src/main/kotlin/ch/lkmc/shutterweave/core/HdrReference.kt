package ch.lkmc.shutterweave.core

/** Outputs stay linear. Render and compare matched-wall-clock stacks separately. */
data class HdrReferenceResult(val shortOnly: LinearFrame, val longOnly: LinearFrame, val fused: LinearFrame, val motion: BooleanArray, val shift: Translation)

/** Frames within each bracket must already be registered. Confidence is independent of each noisy sample. */
fun processHdrReference(shortFrames: List<LinearFrame>, longFrames: List<LinearFrame>, shortVariance: DoubleArray, longVariance: DoubleArray, motionThreshold: Float, motionRadius: Int): HdrReferenceResult? {
    require(shortFrames.isNotEmpty() && longFrames.isNotEmpty())
    val reference=shortFrames.first(); val w=reference.width; val h=reference.height; val n=reference.valid.size
    require(shortVariance.size==n && longVariance.size==n)
    val shortStack=BracketStack(w,h); val longStack=BracketStack(w,h)
    shortFrames.forEach(shortStack::add); longFrames.forEach(longStack::add)
    val short=shortStack.mean(); val rawLong=longStack.mean()
    val shift=estimateTranslation(short,rawLong,2,.2f,maxOf(1,n/3)) ?: return null
    if (shift.error > .08) return null
    val alignedLong=translate(rawLong,shift)
    val longWeights=longStack.confidence(longVariance)
    val alignedWeights=FloatArray(n)
    for(y in 0 until h) for(x in 0 until w) {
        val xx=x.toLong()+shift.dx; val yy=y.toLong()+shift.dy
        if(xx in 0 until w.toLong() && yy in 0 until h.toLong()) alignedWeights[y*w+x]=longWeights[yy.toInt()*w+xx.toInt()]
    }
    val motion=expandMotion(detectMotion(short,alignedLong,motionThreshold),w,h,motionRadius)
    val fused=fuseBrackets(short,listOf(short,alignedLong),listOf(shortStack.confidence(shortVariance),alignedWeights),motion)
    return HdrReferenceResult(short,alignedLong,fused,motion,shift)
}
