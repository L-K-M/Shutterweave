package ch.lkmc.shutterweave.export

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Encoder accepts an approved BT.709 SDR JPEG and aligned linear BT.709 RGBA F16 intent. */
object UltraHdrCodec {
    private val loaded = try { System.loadLibrary("uhdr"); System.loadLibrary("shutterweave_hdr"); true } catch (_: LinkageError) { false }
    fun available(): Boolean = loaded
    @JvmStatic private external fun encodeNative(base: ByteArray, rgbaHalf: ByteBuffer, width: Int, height: Int, displayBoost: Float): ByteArray
    fun encode(base: ByteArray, rgbaHalf: ByteBuffer, width: Int, height: Int, displayBoost: Float): ByteArray {
        check(loaded) { "Ultra HDR codec is unavailable on this ABI" }
        require(width>0 && height>0 && width.toLong()*height<=2_000_000 && base.isNotEmpty() && base.size<=16*1024*1024)
        require(rgbaHalf.isDirect && rgbaHalf.order()==ByteOrder.LITTLE_ENDIAN && rgbaHalf.position()==0 && rgbaHalf.remaining().toLong()>=width.toLong()*height*8)
        require(displayBoost.isFinite() && displayBoost > 1f && displayBoost <= 49f)
        return encodeNative(base,rgbaHalf,width,height,displayBoost)
    }
}
