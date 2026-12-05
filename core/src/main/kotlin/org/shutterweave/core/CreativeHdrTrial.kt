package org.shutterweave.core

/** Diagnostic only: assumes BT.601/sRGB and metadata exposure response. Neither is qualification. */
class CreativeHdrTrial @JvmOverloads constructor(private val width:Int, private val height:Int, private val left:Int, private val top:Int, private val shortRequestedNs:Long, private val longRequestedNs:Long, private val recipe:StackRecipe=StackRecipe.BRACKETED) {
    private val shortStack=BracketStack(width,height); private val longStack=BracketStack(width,height)
    private var referenceProduct:Double?=null
    private var maxLongRatio=0.0
    var shortCount=0; private set
    var longCount=0; private set
    fun add(y:ByteArray,u:ByteArray,v:ByteArray,requestedNs:Long,reportedNs:Long,iso:Int) {
        require(reportedNs>0 && iso>0)
        if(requestedNs!=shortRequestedNs && requestedNs!=longRequestedNs) return
        val rgb=yuv420ToRgb(width,height,left,top,y,u,v,YuvRange.LIMITED)
        val frame=encodedRgbToLinear(width,height,rgb)
        val product=reportedNs.toDouble()*iso
        if (referenceProduct == null) {
            if (requestedNs == shortRequestedNs) referenceProduct = product
            else if (recipe == StackRecipe.LONG_ONLY) referenceProduct = shortRequestedNs.toDouble() * iso
        }
        val reference=referenceProduct ?: return
        val ratio=product/reference; require(ratio.isFinite() && ratio>0)
        for(p in frame.valid.indices) {
            // Reject saturated support before any registration or fusion.
            if((0..2).any { (rgb[p*3+it].toInt() and 255)>=250 }) frame.valid[p]=false
            for(c in 0..2) frame.rgb[p*3+c]=(frame.rgb[p*3+c]/ratio).toFloat()
        }
        if(requestedNs==shortRequestedNs) { shortStack.add(frame); shortCount++ } else { longStack.add(frame); longCount++; maxLongRatio=maxOf(maxLongRatio,ratio) }
    }
    fun hasRequiredFrames(): Boolean = when (recipe) {
        StackRecipe.BRACKETED -> shortCount > 0 && longCount > 0
        StackRecipe.SHORT_ONLY -> shortCount > 0
        StackRecipe.LONG_ONLY -> longCount > 0
    }
    fun preview(): ByteArray = renderSdr(if (shortCount > 0) shortStack.mean() else longStack.mean())
    fun shortPreview(): ByteArray { check(shortCount>0); return preview() }
    fun render(): ByteArray = renderIntents().sdr
    fun renderIntents(): HdrIntents {
        check(hasRequiredFrames()) { "Missing required matched samples" }
        if (recipe != StackRecipe.BRACKETED) {
            return makeHdrIntents(if (recipe == StackRecipe.SHORT_ONLY) shortStack.mean() else longStack.mean(), 4f)
        }
        check(maxLongRatio>1.1) { "Applied exposure and gain do not separate the brackets" }
        val pixels=width*height
        val result=checkNotNull(processHdrReference(listOf(shortStack.mean()),listOf(longStack.mean()),DoubleArray(pixels){1.0/shortCount},DoubleArray(pixels){1.0/longCount},.12f,1)) { "Insufficient stable texture for registration" }
        return gradeHdrPhoto(result.fused)
    }
}
