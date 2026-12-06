package ch.lkmc.shutterweave.core

import kotlin.math.roundToInt

enum class YuvRange { FULL, LIMITED }

/** BT.601 conversion produces encoded RGB, not calibrated scene-linear data. */
fun yuv420ToRgb(width: Int, height: Int, cropLeft: Int, cropTop: Int, y: ByteArray, u: ByteArray, v: ByteArray, range: YuvRange): ByteArray =
    Yuv420Decoder(width, height, cropLeft, cropTop, range).toRgb(y, u, v)

internal class Yuv420Decoder(private val width: Int, private val height: Int, left: Int, top: Int, range: YuvRange) {
    init {
        require(width > 0 && height > 0 && left >= 0 && top >= 0 && width.toLong() * height <= Int.MAX_VALUE / 3)
    }

    private val phaseX = left and 1
    private val phaseY = top and 1
    private val chromaWidth = (width + phaseX + 1) / 2
    private val chromaHeight = (height + phaseY + 1) / 2
    private val matrix = if (range == YuvRange.LIMITED) limitedMatrix else fullMatrix
    val pixels = width * height

    fun toRgb(y: ByteArray, u: ByteArray, v: ByteArray): ByteArray {
        checkPlanes(y, u, v)
        val rgb = ByteArray(pixels * 3)
        decode(y, u, v) { index, code -> rgb[index] = code.toByte() }
        return rgb
    }

    fun toLinear(y: ByteArray, u: ByteArray, v: ByteArray, rgb: FloatArray) {
        checkPlanes(y, u, v)
        require(rgb.size == pixels * 3)
        decode(y, u, v) { index, code -> rgb[index] = linearFromSrgbCode(code) }
    }

    private fun checkPlanes(y: ByteArray, u: ByteArray, v: ByteArray) {
        require(y.size == pixels && u.size == chromaWidth * chromaHeight && u.size == v.size)
    }

    private inline fun decode(y: ByteArray, u: ByteArray, v: ByteArray, write: (Int, Int) -> Unit) {
        var p = 0
        var index = 0
        val luma = matrix.luma
        val red = matrix.red
        val green = matrix.green
        val blue = matrix.blue
        for (row in 0 until height) {
            val chromaRow = (row + phaseY) / 2 * chromaWidth
            for (column in 0 until width) {
                val chroma = chromaRow + (column + phaseX) / 2
                val yy = y[p++].toInt() and 255
                val cb = u[chroma].toInt() and 255
                val cr = v[chroma].toInt() and 255
                write(index++, red[yy * 256 + cr].toInt() and 255)
                write(index++, (luma[yy] - green[cb * 256 + cr]).roundToInt().coerceIn(0, 255))
                write(index++, blue[yy * 256 + cb].toInt() and 255)
            }
        }
    }
}

private class Yuv601Matrix(range: YuvRange) {
    private val chromaScale = if (range == YuvRange.LIMITED) 255.0 / 224.0 else 1.0
    val luma = DoubleArray(256) { if (range == YuvRange.LIMITED) (it - 16.0) * 255.0 / 219.0 else it.toDouble() }
    val red = channel(1.402)
    val blue = channel(1.772)
    val green = DoubleArray(256 * 256) { (.344136 * (it / 256 - 128) + .714136 * (it % 256 - 128)) * chromaScale }

    private fun channel(coefficient: Double) = ByteArray(256 * 256) {
        (luma[it / 256] + coefficient * (it % 256 - 128) * chromaScale).roundToInt().coerceIn(0, 255).toByte()
    }
}

private val fullMatrix = Yuv601Matrix(YuvRange.FULL)
private val limitedMatrix = Yuv601Matrix(YuvRange.LIMITED)
