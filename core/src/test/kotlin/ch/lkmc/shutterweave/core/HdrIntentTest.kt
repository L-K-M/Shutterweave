package ch.lkmc.shutterweave.core
import kotlin.test.*
class HdrIntentTest {
    @Test fun halfFloatAndMasks() {
        assertEquals(0x3800,floatToHalf(.5f).toInt() and 65535); assertEquals(0x3c00,floatToHalf(1f).toInt() and 65535); assertEquals(0x4000,floatToHalf(2f).toInt() and 65535)
        assertEquals(1,floatToHalf(Math.scalb(1f,-24)).toInt() and 65535)
        assertEquals(0,floatToHalf(Math.scalb(1f,-25)).toInt() and 65535)
        assertEquals(0x7bff,floatToHalf(65504f).toInt() and 65535)
        val frame=LinearFrame(2,1,floatArrayOf(.5f,1f,2f,1f,1f,1f),booleanArrayOf(true,false))
        val out=makeHdrIntents(frame,4f); assertTrue(out.rgbaHalf.isDirect); assertEquals(0x3800,out.rgbaHalf.short.toInt() and 65535)
        out.rgbaHalf.position(8); assertEquals(0,out.rgbaHalf.short.toInt()); assertContentEquals(byteArrayOf(0,0,0),out.sdr.copyOfRange(3,6))
    }
    @Test fun rotateAsymmetricPixels() {
        val input=java.nio.ByteBuffer.allocateDirect(3*2*8).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        for(p in 1..6) { input.putShort(p.toShort()); repeat(3){input.putShort(0)} }
        val rotated=rotateRgbaHalf(input,3,2,90)
        assertEquals(listOf(4,1,5,2,6,3),(0 until 6).map{rotated.getShort(it*8).toInt()})
    }
}

class PhotoGradeTest {
    @kotlin.test.Test fun hdrBoostsHighlightsWithAlignedSdrBase() {
        val result = gradeHdrPhoto(LinearFrame(2, 1, floatArrayOf(.25f, .25f, .25f, 1f, .5f, .25f),
            booleanArrayOf(true, true)))
        kotlin.test.assertEquals(floatToHalf(.25f), result.rgbaHalf.getShort(0))
        kotlin.test.assertEquals(floatToHalf(4f), result.rgbaHalf.getShort(8))
        kotlin.test.assertEquals(floatToHalf(2f), result.rgbaHalf.getShort(10))
        kotlin.test.assertEquals(255, result.sdr[3].toInt() and 255)
    }
}
