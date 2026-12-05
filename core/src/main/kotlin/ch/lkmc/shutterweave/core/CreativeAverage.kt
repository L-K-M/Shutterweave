package ch.lkmc.shutterweave.core

import kotlin.math.roundToInt

/** Bounded average using the tested YUV range and the provisional BT.601/sRGB transfer. */
class CreativeAverage(
    private val width: Int,
    private val height: Int,
    left: Int,
    top: Int,
    range: YuvRange
) {
    private val phaseX = left and 1
    private val phaseY = top and 1
    private val chromaWidth = (width + phaseX + 1) / 2
    private val chromaHeight = (height + phaseY + 1) / 2
    private val sum = DoubleArray(Math.multiplyExact(Math.multiplyExact(width, height), 3))
    private var totalWeight = 0.0
    private val luma = DoubleArray(256) { if (range == YuvRange.LIMITED) (it - 16) * 255.0 / 219.0 else it.toDouble() }
    private val chromaScale = if (range == YuvRange.LIMITED) 255.0 / 224.0 else 1.0
    private val uGreen = DoubleArray(256) { .344136 * (it - 128) * chromaScale }
    private val vGreen = DoubleArray(256) { .714136 * (it - 128) * chromaScale }
    private val uBlue = DoubleArray(256) { 1.772 * (it - 128) * chromaScale }
    private val vRed = DoubleArray(256) { 1.402 * (it - 128) * chromaScale }
    private val transfer = DoubleArray(256) { srgbToLinear(it / 255.0) }

    var frames: Int = 0
        private set

    init {
        require(width > 0 && height > 0 && left >= 0 && top >= 0)
    }

    @JvmOverloads fun add(y: ByteArray, u: ByteArray, v: ByteArray, weight: Double = 1.0) {
        require(weight.isFinite() && weight > 0 && totalWeight + weight < Double.MAX_VALUE)
        require(y.size == width * height && u.size == chromaWidth * chromaHeight && v.size == u.size)
        var index = 0
        for (row in 0 until height) {
            val chromaRow = ((row + phaseY) / 2) * chromaWidth
            val sourceRow = row * width
            for (column in 0 until width) {
                val chroma = chromaRow + (column + phaseX) / 2
                val yy = luma[y[sourceRow + column].toInt() and 255]
                val uu = u[chroma].toInt() and 255
                val vv = v[chroma].toInt() and 255
                sum[index++] += transfer[(yy + vRed[vv]).roundToInt().coerceIn(0, 255)] * weight
                sum[index++] += transfer[(yy - uGreen[uu] - vGreen[vv]).roundToInt().coerceIn(0, 255)] * weight
                sum[index++] += transfer[(yy + uBlue[uu]).roundToInt().coerceIn(0, 255)] * weight
            }
        }
        totalWeight += weight
        frames++
    }

    fun render(): ByteArray {
        check(frames > 0)
        return ByteArray(sum.size) { i -> (linearToSrgb(sum[i] / totalWeight) * 255).roundToInt().toByte() }
    }
}
