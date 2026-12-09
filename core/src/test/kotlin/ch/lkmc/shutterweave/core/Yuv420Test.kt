package ch.lkmc.shutterweave.core

import kotlin.math.roundToInt
import kotlin.test.*
class Yuv420Test {
    @Test fun neutralLimitedBlackAndWhite() {
        val rgb=yuv420ToRgb(2,1,0,0, byteArrayOf(16,235.toByte()), byteArrayOf(128.toByte()),byteArrayOf(128.toByte()),YuvRange.LIMITED)
        assertContentEquals(byteArrayOf(0,0,0,255.toByte(),255.toByte(),255.toByte()),rgb)
    }
    @Test fun oddCropUsesCorrectChroma() {
        val rgb=yuv420ToRgb(2,1,1,0, byteArrayOf(128.toByte(),128.toByte()), byteArrayOf(128.toByte(),255.toByte()),byteArrayOf(128.toByte(),128.toByte()),YuvRange.FULL)
        assertEquals(128,rgb[2].toInt() and 255); assertEquals(255,rgb[5].toInt() and 255)
        assertFailsWith<IllegalArgumentException> { yuv420ToRgb(2,1,1,0,byteArrayOf(1,2),byteArrayOf(1),byteArrayOf(1),YuvRange.FULL) }
    }

    @Test fun packedConversionMatchesScalarMatrixAtOddCropOrigins() {
        val width = 257
        val height = 131
        val chromaWidth = (width + 2) / 2
        val random = kotlin.random.Random(125)
        val y = random.nextBytes(width * height)
        val u = random.nextBytes(chromaWidth * ((height + 2) / 2))
        val v = random.nextBytes(u.size)
        for (range in YuvRange.entries) {
            val expected = ByteArray(y.size * 3)
            for (p in y.indices) {
                val chroma = ((p / width + 1) / 2) * chromaWidth + (p % width + 1) / 2
                val yy = (y[p].toInt() and 255).toDouble()
                val cb = (u[chroma].toInt() and 255) - 128.0
                val cr = (v[chroma].toInt() and 255) - 128.0
                val luma = if (range == YuvRange.LIMITED) (yy - 16.0) * 255.0 / 219.0 else yy
                val scale = if (range == YuvRange.LIMITED) 255.0 / 224.0 else 1.0
                expected[p * 3] = (luma + 1.402 * cr * scale).roundToInt().coerceIn(0, 255).toByte()
                expected[p * 3 + 1] = (luma - (.344136 * cb + .714136 * cr) * scale).roundToInt().coerceIn(0, 255).toByte()
                expected[p * 3 + 2] = (luma + 1.772 * cb * scale).roundToInt().coerceIn(0, 255).toByte()
            }
            assertContentEquals(expected, yuv420ToRgb(width, height, 1, 1, y, u, v, range))
        }
    }
}
