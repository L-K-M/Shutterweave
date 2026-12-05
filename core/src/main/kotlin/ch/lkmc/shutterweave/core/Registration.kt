package ch.lkmc.shutterweave.core

import kotlin.math.abs

/** Integer RGB translation estimate. Caller must validate with independent scene patches. */
data class Translation(val dx: Int, val dy: Int, val error: Double, val samples: Int)
fun estimateTranslation(reference: LinearFrame, candidate: LinearFrame, radius: Int, residualCap: Float, minSamples: Int): Translation? {
    require(reference.width==candidate.width && reference.height==candidate.height && radius in 0..32 && residualCap.isFinite() && residualCap>0 && minSamples>0)
    val width = reference.width
    val height = reference.height
    // Bound the search work at photographic sizes. Apply the full shift to all pixels.
    val stride = maxOf(1, kotlin.math.ceil(kotlin.math.sqrt(width.toDouble() * height / 20_000)).toInt())
    val needed = maxOf(1, kotlin.math.ceil(minSamples.toDouble() / stride / stride).toInt())
    var minimum = Double.POSITIVE_INFINITY
    var maximum = Double.NEGATIVE_INFINITY
    for (y in 0 until height step stride) for (x in 0 until width step stride) {
        val p = y * width + x
        if (!reference.valid[p]) continue
        val r = reference.rgb[p * 3]
        val g = reference.rgb[p * 3 + 1]
        val b = reference.rgb[p * 3 + 2]
        if (r.isFinite() && g.isFinite() && b.isFinite()) {
            val luminance = .2126 * r + .7152 * g + .0722 * b
            minimum = minOf(minimum, luminance)
            maximum = maxOf(maximum, luminance)
        }
    }
    // A flat image cannot establish a translation even if every candidate matches perfectly.
    if (maximum - minimum < .01) return null
    var best: Translation? = null
    var secondBest = Double.POSITIVE_INFINITY
    for (dy in -radius..radius) for (dx in -radius..radius) {
        var error = 0.0
        var count = 0
        for (y in 0 until height step stride) {
            val yy = y + dy
            if (yy !in 0 until height) continue
            val sourceRow = y * width
            val candidateRow = yy * width
            for (x in 0 until width step stride) {
                val xx = x + dx
                if (xx !in 0 until width) continue
                val p = sourceRow + x
                val q = candidateRow + xx
                if (!reference.valid[p] || !candidate.valid[q]) continue
                val a = p * 3
                val b = q * 3
                val residual = (abs(reference.rgb[a] - candidate.rgb[b]) +
                    abs(reference.rgb[a + 1] - candidate.rgb[b + 1]) +
                    abs(reference.rgb[a + 2] - candidate.rgb[b + 2])) / 3f
                if (residual.isFinite()) {
                    error += minOf(residual, residualCap)
                    count++
                }
            }
        }
        if (count >= needed) {
            val mean = error / count
            val current = best
            if (current == null || mean < current.error) {
                secondBest = current?.error ?: Double.POSITIVE_INFINITY
                best = Translation(dx, dy, mean, count)
            } else {
                secondBest = minOf(secondBest, mean)
            }
        }
    }
    if (best != null && secondBest - best.error <= 1e-7) return null
    return best
}
/** A nearly identical image needs no translation even if its texture cannot resolve a shift. */
fun consistentAtZero(reference: LinearFrame, candidate: LinearFrame, tolerance: Float = .006f): Boolean {
    require(reference.width == candidate.width && reference.height == candidate.height)
    require(tolerance.isFinite() && tolerance > 0f)
    val stride = maxOf(1, reference.valid.size / 8192)
    var common = 0
    var sampled = 0
    var changed = 0
    for (p in reference.valid.indices step stride) {
        sampled++
        if (!reference.valid[p] || !candidate.valid[p]) continue
        val at = p*3
        val peak = maxOf(abs(reference.rgb[at] - candidate.rgb[at]),
            abs(reference.rgb[at+1] - candidate.rgb[at+1]), abs(reference.rgb[at+2] - candidate.rgb[at+2]))
        if (!peak.isFinite()) continue
        common++
        if (peak > tolerance) changed++
    }
    return common.toLong()*5 >= sampled.toLong()*4 && changed.toLong()*100 <= common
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
