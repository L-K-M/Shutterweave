package ch.lkmc.shutterweave.core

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
}
