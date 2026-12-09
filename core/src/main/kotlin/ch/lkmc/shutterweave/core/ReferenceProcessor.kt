package ch.lkmc.shutterweave.core

/** A calibrated scene-linear RGB image. A mask entry covers all three components. */
data class LinearFrame(val width: Int, val height: Int, val rgb: FloatArray, val valid: BooleanArray) {
    init {
        require(width > 0 && height > 0 && width.toLong() * height <= Int.MAX_VALUE / 3)
        require(rgb.size == width * height * 3 && valid.size == width * height)
    }
}

/** Conservative integer sensor-coordinate CFA shift; odd shifts need demosaicing first. */
fun shiftBayerEven(values: FloatArray, valid: BooleanArray, width: Int, height: Int, dx: Int, dy: Int): Pair<FloatArray, BooleanArray> {
    require(width > 0 && height > 0 && width.toLong() * height == values.size.toLong() && valid.size == values.size)
    require(dx % 2 == 0 && dy % 2 == 0) { "odd sensor shifts change CFA phase" }
    val out = FloatArray(values.size)
    val mask = BooleanArray(values.size)
    for (y in 0 until height) for (x in 0 until width) {
        val sx = x.toLong() + dx; val sy = y.toLong() + dy
        if (sx in 0 until width.toLong() && sy in 0 until height.toLong()) {
            val src = sy.toInt() * width + sx.toInt(); val dst = y * width + x
            out[dst] = values[src]; mask[dst] = valid[src]
        }
    }
    return out to mask
}

/** Bounded online mean; weights are verified effective exposure durations. */
class LinearRgbAverage(private val width: Int, private val height: Int) {
    private val pixels = Math.multiplyExact(width, height)
    private val sum = DoubleArray(Math.multiplyExact(pixels, 3))
    private val weight = DoubleArray(pixels)
    init { require(width > 0 && height > 0) }
    fun add(frame: LinearFrame, exposure: Double) {
        require(frame.width == width && frame.height == height && exposure.isFinite() && exposure > 0)
        for (p in 0 until pixels) if (frame.valid[p] && (0..2).all { frame.rgb[p * 3 + it].isFinite() }) {
            for (c in 0..2) sum[p * 3 + c] += frame.rgb[p * 3 + c] * exposure
            weight[p] += exposure
        }
    }
    fun render(): LinearFrame {
        val rgb = FloatArray(sum.size); val valid = BooleanArray(pixels)
        for (p in 0 until pixels) if (weight[p] > 0) {
            valid[p] = true
            for (c in 0..2) rgb[p * 3 + c] = (sum[p * 3 + c] / weight[p]).toFloat()
        }
        return LinearFrame(width, height, rgb, valid)
    }
}

/** Fuse registered bracket estimates with external confidence. Moving pixels use the same reference. */
fun fuseBrackets(reference: LinearFrame, brackets: List<LinearFrame>, confidence: List<FloatArray>, moving: BooleanArray): LinearFrame {
    require(brackets.size == confidence.size && moving.size == reference.valid.size)
    val pixels = reference.valid.size
    require(brackets.all { it.width == reference.width && it.height == reference.height } && confidence.all { it.size == pixels })
    val out = FloatArray(pixels * 3); val valid = BooleanArray(pixels)
    for (p in 0 until pixels) {
        if (moving[p]) {
            if (reference.valid[p] && (0..2).all { reference.rgb[p * 3 + it].isFinite() }) {
                valid[p] = true; for (c in 0..2) out[p * 3 + c] = reference.rgb[p * 3 + c]
            }
            continue
        }
        var total = 0.0; var r = 0.0; var g = 0.0; var b = 0.0
        for (i in brackets.indices) {
            val f = brackets[i]; val w = confidence[i][p]
            if (!f.valid[p] || !w.isFinite() || w <= 0 || (0..2).any { !f.rgb[p * 3 + it].isFinite() }) continue
            total += w; r += f.rgb[p * 3] * w; g += f.rgb[p * 3 + 1] * w; b += f.rgb[p * 3 + 2] * w
        }
        if (total > 0) { valid[p] = true; out[p*3]=(r/total).toFloat(); out[p*3+1]=(g/total).toFloat(); out[p*3+2]=(b/total).toFloat() }
    }
    return LinearFrame(reference.width, reference.height, out, valid)
}

/** Whole-color maximum transient above a fixed reference background. */
class LightTrailAccumulator(private val background: LinearFrame, threshold: Float) {
    companion object {
        const val PROFILE_MARKER = ":trailComposite=subpixel-v1"
    }

    init { require(threshold.isFinite() && threshold >= 0) }
    private val result = background.rgb.copyOf()
    private val best = FloatArray(background.valid.size)
    private val minimumDelta = trailBrightnessFloor(background, threshold)
    val trailPixels: Int get() = best.count { it > 0f }
    fun add(frame: LinearFrame) {
        require(frame.width == background.width && frame.height == background.height)
        val earlier = background.rgb
        val next = frame.rgb
        for (p in background.valid.indices) {
            if (!background.valid[p] || !frame.valid[p]) continue
            val i = p * 3
            val red = next[i]
            val green = next[i + 1]
            val blue = next[i + 2]
            val oldRed = earlier[i]
            val oldGreen = earlier[i + 1]
            val oldBlue = earlier[i + 2]
            if (!red.isFinite() || !green.isFinite() || !blue.isFinite() ||
                !oldRed.isFinite() || !oldGreen.isFinite() || !oldBlue.isFinite()) continue
            val delta = 0.2126f * (red - oldRed) + 0.7152f * (green - oldGreen) + 0.0722f * (blue - oldBlue)
            if (delta > minimumDelta[p] && delta > best[p]) {
                best[p] = delta
                result[i] = red
                result[i + 1] = green
                result[i + 2] = blue
            }
        }
    }
    fun render() = LinearFrame(background.width, background.height, result.copyOf(), background.valid.copyOf())
}

/** Bound the brightness a static edge could gain from half a pixel of residual shift per axis. */
private fun trailBrightnessFloor(background: LinearFrame, threshold: Float): FloatArray {
    val width = background.width
    val lastColumn = width - 1
    val lastRow = background.height - 1
    val luminance = FloatArray(background.valid.size) { p ->
        val i = p * 3
        if (background.valid[p]) {
            .2126f * background.rgb[i] + .7152f * background.rgb[i + 1] + .0722f * background.rgb[i + 2]
        } else Float.NaN
    }
    return FloatArray(luminance.size) { p ->
        val x = p % width
        val y = p / width
        val center = luminance[p]
        var brightest = center
        for (dy in -1..1) {
            val row = (y + dy).coerceIn(0, lastRow) * width
            val vertical = finiteOr(luminance[row + x], center)
            for (dx in -1..1) {
                if (dx == 0 && dy == 0) continue
                val column = (x + dx).coerceIn(0, lastColumn)
                val horizontal = finiteOr(luminance[y * width + column], center)
                val diagonal = finiteOr(luminance[row + column], center)
                // A bilinear patch has its maximum at a corner of this half-pixel region.
                val displaced = .25f * (center + horizontal + vertical + diagonal)
                brightest = maxOf(brightest, displaced)
            }
        }
        threshold + (brightest - center)
    }
}

private fun finiteOr(value: Float, fallback: Float): Float = if (value.isFinite()) value else fallback
