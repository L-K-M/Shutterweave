package ch.lkmc.shutterweave.core
import kotlin.test.*
class SdrTransferTest {
    @Test fun roundTripEncodedValues() {
        val input=byteArrayOf(0,128.toByte(),255.toByte())
        assertContentEquals(input,renderSdr(encodedRgbToLinear(1,1,input)))
    }
    @Test fun invalidPixelIsBlack() {
        assertContentEquals(byteArrayOf(0,0,0),renderSdr(LinearFrame(1,1,floatArrayOf(1f,1f,1f),booleanArrayOf(false))))
    }
}
