package ch.lkmc.shutterweave.core

/** The frames supplied here have already been normalized and clipping masked. */
class OnlineBrackets(private val width: Int, private val height: Int, private val recipe: StackRecipe) {
    private val shortStack = BracketStack(width, height)
    private val longStack = BracketStack(width, height)
    private var reference: LinearFrame? = null
    var shortCount = 0
        private set
    var longCount = 0
        private set
    var registrationRejected = 0
        private set

    fun add(frame: LinearFrame, isLong: Boolean) {
        if ((recipe == StackRecipe.SHORT_ONLY && isLong) || (recipe == StackRecipe.LONG_ONLY && !isLong)) return
        val anchor = reference
        val aligned = if (anchor == null) {
            reference = frame
            frame
        } else {
            val shift = estimateTranslation(anchor, frame, 2, .2f, maxOf(1, width * height / 3))
            if (shift != null && shift.error <= .08) {
                if (shift.dx == 0 && shift.dy == 0) frame else translate(frame, shift)
            } else if (consistentAtZero(anchor, frame)) {
                frame
            } else {
                registrationRejected++
                return
            }
        }
        if (isLong) {
            longStack.add(aligned)
            longCount++
        } else {
            shortStack.add(aligned)
            shortCount++
        }
    }

    fun hasRequiredFrames() = when (recipe) {
        StackRecipe.BRACKETED -> shortCount > 0 && longCount > 0
        StackRecipe.SHORT_ONLY -> shortCount > 0
        StackRecipe.LONG_ONLY -> longCount > 0
    }

    fun meter(shortNs: Long, longNs: Long): BracketPlan? {
        if (shortCount==0) return null
        return meterBracketPair(shortStack.mean(), if (longCount>0) longStack.mean() else null, shortNs, longNs)
    }

    fun preview(): ByteArray = renderSdr(if (shortCount > 0) shortStack.mean() else longStack.mean())

    fun finish(shortVariance: Double, longVariance: Double, motionThreshold: Float): HdrIntents {
        check(hasRequiredFrames()) { "Insufficient registered samples for the selected recipe" }
        val frame = when (recipe) {
            StackRecipe.SHORT_ONLY -> shortStack.mean()
            StackRecipe.LONG_ONLY -> longStack.mean()
            StackRecipe.BRACKETED -> {
                val short = shortStack.mean()
                val long = longStack.mean()
                val pixels = width * height
                val motion = expandMotion(detectMotion(short, long, motionThreshold), width, height, 1)
                fuseBrackets(
                    checkNotNull(reference),
                    listOf(short, long),
                    listOf(shortStack.confidence(DoubleArray(pixels) { shortVariance }),
                        longStack.confidence(DoubleArray(pixels) { longVariance })),
                    motion
                )
            }
        }
        return gradeHdrPhoto(frame)
    }
}

/**
 * Convert sparse Bayer quads to linear RGB at the quad centers. Coordinates refer to
 * the first photosite in the RAW stream. A clipped photosite invalidates the quad.
 */
fun calibrateBayerQuads(
    width: Int, height: Int, originX: Int, originY: Int, codes: ShortArray,
    cfa: IntArray, dark: FloatArray, white: Int, scale: Double, referenceRange: Double = white - dark.average(),
    saturation: IntArray? = null, siteGains: FloatArray? = null, matrix: FloatArray? = null
): LinearFrame {
    val count = Math.multiplyExact(width, height)
    require(width > 0 && height > 0 && codes.size == Math.multiplyExact(count, 4))
    require(cfa.size == 4 && cfa.count { it == 0 } == 1 && cfa.count { it == 1 } == 2 && cfa.count { it == 2 } == 1)
    require(dark.size == 4 && dark.all { it.isFinite() && it >= 0 } && white in 1..65536)
    require(referenceRange.isFinite() && referenceRange > 0)
    require(scale.isFinite() && scale > 0 && scale <= 16)
    require(saturation == null || saturation.size == 4 && saturation.all { it in 1..65536 })
    require(siteGains == null || siteGains.size == 4 && siteGains.all { it.isFinite() && it > 0f })
    require(matrix == null || matrix.size == 9 && matrix.all { it.isFinite() })
    val sites = IntArray(4) { q -> (((originY + q / 2) and 1) * 2 + ((originX + q % 2) and 1)) }
    val rgb = FloatArray(count * 3)
    val valid = BooleanArray(count)
    for (p in 0 until count) {
        var unclipped = true
        for (q in 0..3) {
            val code = codes[p * 4 + q].toInt() and 65535
            val pedestal = dark[sites[q]]
            val limit = minOf(white, saturation?.get(sites[q]) ?: white)
            if (code >= limit || pedestal >= limit) {
                unclipped = false
            } else {
                val channel = cfa[sites[q]]
                val divisor = if (channel == 1) 2.0 else 1.0
                val gain = siteGains?.get(sites[q]) ?: 1f
                rgb[p * 3 + channel] += ((code - pedestal) / referenceRange * scale * gain / divisor).toFloat()
            }
        }
        if (unclipped && matrix != null) {
            val index=p*3
            val r=rgb[index]
            val g=rgb[index+1]
            val b=rgb[index+2]
            for (channel in 0..2) {
                val row=channel*3
                rgb[index+channel]=matrix[row]*r+matrix[row+1]*g+matrix[row+2]*b
            }
        }
        valid[p] = unclipped
    }
    return LinearFrame(width, height, rgb, valid)
}
