package ch.lkmc.shutterweave.core

internal const val MIN_HDR_EXPOSURE_RATIO = 1.1

/** Diagnostic only: assumes BT.601/sRGB and metadata exposure response. Neither is qualification. */
class CreativeHdrTrial @JvmOverloads constructor(private val width:Int, private val height:Int, private val left:Int, private val top:Int, private val shortRequestedNs:Long, private val longRequestedNs:Long, private val recipe:StackRecipe=StackRecipe.BRACKETED, private val usesAeTags:Boolean=false) {
    enum class FusionStatus { FUSED, MISSING_BRACKET, INSUFFICIENT_EXPOSURE_SEPARATION, REGISTRATION_FAILED }
    data class Fusion(val status: FusionStatus, val exposureProductRatio: Double?, val intents: HdrIntents? = null)

    private val shortStack=BracketStack(width,height); private val longStack=BracketStack(width,height)
    private var referenceProduct:Double?=null
    private var maxLongRatio=0.0
    private var shortAnchor: LinearFrame? = null
    private var longAnchor: LinearFrame? = null
    var rejected = 0
        private set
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
            else if (recipe == StackRecipe.LONG_ONLY) referenceProduct = if (usesAeTags) product else shortRequestedNs.toDouble() * iso
        }
        val reference=referenceProduct ?: return
        val ratio=product/reference; require(ratio.isFinite() && ratio>0)
        for(p in frame.valid.indices) {
            // Reject saturated support before any registration or fusion.
            if((0..2).any { (rgb[p*3+it].toInt() and 255)>=250 }) frame.valid[p]=false
            for(c in 0..2) frame.rgb[p*3+c]=(frame.rgb[p*3+c]/ratio).toFloat()
        }
        val isShort = requestedNs == shortRequestedNs
        val anchor = if (isShort) shortAnchor else longAnchor
        val registered = if (anchor == null) {
            if (isShort) shortAnchor=frame else longAnchor=frame
            frame
        } else {
            val shift=estimateTranslation(anchor,frame,2,.15f,maxOf(1,width*height/3))
            if (shift!=null && shift.error <= .08) {
                if (shift.dx==0 && shift.dy==0) frame else translate(frame,shift)
            } else if (consistentAtZero(anchor, frame)) {
                frame
            } else {
                rejected++
                return
            }
        }
        if (isShort) {
            shortStack.add(registered)
            shortCount++
        } else {
            longStack.add(registered)
            longCount++
            maxLongRatio=maxOf(maxLongRatio,ratio)
        }
    }
    fun hasRequiredFrames(): Boolean = when (recipe) {
        StackRecipe.BRACKETED -> shortCount > 0 && longCount > 0
        StackRecipe.SHORT_ONLY -> shortCount > 0
        StackRecipe.LONG_ONLY -> longCount > 0
    }
    fun meter(): BracketPlan? = measurement()?.plan
    fun measurement(): BracketMeasurement? {
        if (shortCount==0) return null
        val longer = if (longCount>0) longStack.mean() else null
        return measureBrackets(shortStack.mean(), longer, shortRequestedNs, longRequestedNs)
    }

    fun preview(): ByteArray = renderSdr(if (shortCount > 0) shortStack.mean() else longStack.mean())
    fun shortPreview(): ByteArray { check(shortCount>0); return preview() }
    fun renderShortIntents(): HdrIntents {
        check(shortCount > 0) { "Missing a usable short exposure" }
        return gradeHdrPhoto(shortStack.mean())
    }

    fun render(): ByteArray = renderIntents().sdr
    fun renderIntents(): HdrIntents {
        check(hasRequiredFrames()) { "Missing required matched samples" }
        if (recipe != StackRecipe.BRACKETED) {
            return gradeHdrPhoto(if (recipe == StackRecipe.SHORT_ONLY) shortStack.mean() else longStack.mean())
        }
        check(maxLongRatio > MIN_HDR_EXPOSURE_RATIO) { "Applied exposure and gain do not separate the brackets" }
        return checkNotNull(fuseBrackets().intents) { "Insufficient stable texture for registration" }
    }

    fun fuseBrackets(): Fusion {
        if (shortCount == 0 || longCount == 0) return Fusion(FusionStatus.MISSING_BRACKET, null)
        if (maxLongRatio <= MIN_HDR_EXPOSURE_RATIO) return Fusion(FusionStatus.INSUFFICIENT_EXPOSURE_SEPARATION, maxLongRatio)
        val pixels=width*height
        val result=processHdrReference(listOf(shortStack.mean()),listOf(longStack.mean()),
            DoubleArray(pixels){1.0},DoubleArray(pixels){1.0/(maxLongRatio*maxLongRatio)},.12f,1)
            ?: return Fusion(FusionStatus.REGISTRATION_FAILED, maxLongRatio)
        return Fusion(FusionStatus.FUSED, maxLongRatio, gradeHdrPhoto(result.fused))
    }
}
