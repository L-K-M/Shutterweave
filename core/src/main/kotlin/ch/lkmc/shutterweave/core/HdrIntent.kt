package ch.lkmc.shutterweave.core

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Convert a finite nonnegative float into IEEE-754 binary16, round to nearest even. */
fun floatToHalf(value: Float): Short {
    require(value.isFinite() && value>=0)
    val bits=value.toRawBits(); val exponent=(bits ushr 23) and 255; val mantissa=bits and 0x7fffff
    if(exponent==0) return 0
    val halfExp=exponent-127+15
    if(halfExp>=31) return 0x7bff.toShort()
    if(halfExp<=0) {
        if(halfExp < -10) return 0
        val significand=mantissa or 0x800000; val shift=14-halfExp; var result=significand ushr shift
        val remainder=significand and ((1 shl shift)-1); val midpoint=1 shl (shift-1)
        if(remainder>midpoint || (remainder==midpoint && result and 1==1)) result++
        return result.toShort()
    }
    var result=(halfExp shl 10) or (mantissa ushr 13); val remainder=mantissa and 0x1fff
    if(remainder>0x1000 || (remainder==0x1000 && result and 1==1)) result++
    return minOf(result,0x7bff).toShort()
}
data class HdrIntents @JvmOverloads constructor(
    val width: Int, val height: Int, val sdr: ByteArray, val rgbaHalf: ByteBuffer,
    val linearReference: LinearFrame? = null
)
fun makeHdrIntents(frame: LinearFrame, maxHeadroom: Float): HdrIntents {
    require(maxHeadroom.isFinite() && maxHeadroom>=1 && maxHeadroom<=49)
    val buffer=ByteBuffer.allocateDirect(Math.multiplyExact(frame.valid.size,8)).order(ByteOrder.LITTLE_ENDIAN)
    for(p in frame.valid.indices) {
        for(c in 0..2) {
            val sample=frame.rgb[p*3+c]
            val v=if(frame.valid[p] && sample.isFinite()) sample.coerceIn(0f,maxHeadroom) else 0f
            buffer.putShort(floatToHalf(v))
        }
        buffer.putShort(floatToHalf(1f))
    }
    buffer.flip()
    return HdrIntents(frame.width,frame.height,renderSdr(frame),buffer)
}

/** Rotate packed RGBA F16 pixels clockwise in 90-degree increments. */
fun rotateRgbaHalf(source:ByteBuffer,width:Int,height:Int,degrees:Int):ByteBuffer {
    require(width>0 && height>0 && degrees in listOf(0,90,180,270) && width.toLong()*height<=2_000_000L)
    require(source.isDirect && source.capacity().toLong()>=width.toLong()*height*8)
    val input=source.duplicate().order(ByteOrder.LITTLE_ENDIAN)
    val outWidth=if(degrees==90 || degrees==270) height else width
    val outHeight=if(degrees==90 || degrees==270) width else height
    val out=ByteBuffer.allocateDirect(outWidth*outHeight*8).order(ByteOrder.LITTLE_ENDIAN)
    for(y in 0 until height) for(x in 0 until width) {
        val dx=when(degrees) { 90->height-1-y; 180->width-1-x; 270->y; else->x }
        val dy=when(degrees) { 90->x; 180->height-1-y; 270->width-1-x; else->y }
        val from=(y*width+x)*8; val to=(dy*outWidth+dx)*8
        for(c in 0..3) out.putShort(to+c*2,input.getShort(from+c*2))
    }
    return out
}


/** Scene-linear input with nominal RAW/short-bracket white at 1. HDR uses 4× diffuse white. */
fun gradeHdrPhoto(frame: LinearFrame): HdrIntents {
    val rgba = ByteBuffer.allocateDirect(Math.multiplyExact(frame.valid.size, 8)).order(ByteOrder.LITTLE_ENDIAN)
    val sdr = ByteArray(frame.rgb.size)
    for (p in frame.valid.indices) {
        val at = p * 3
        val maximum = maxOf(frame.rgb[at], frame.rgb[at + 1], frame.rgb[at + 2])
        val usable = frame.valid[p] && maximum.isFinite() && maximum > 0f
        // Keep ordinary tones at the same white reference. Stretch the highlight shoulder in HDR.
        val shoulder = (maximum - .5f).coerceIn(0f, .5f) * 2f
        val hdrScale = 1f + 3f * shoulder * shoulder
        for (c in 0..2) {
            val sample = if (usable && frame.rgb[at + c].isFinite()) frame.rgb[at + c].coerceAtLeast(0f) else 0f
            val base = sample / maxOf(1f, maximum.takeIf { usable } ?: 1f)
            sdr[at + c] = kotlin.math.round(linearToSrgb(base.toDouble()) * 255).toInt().toByte()
            rgba.putShort(floatToHalf((sample * hdrScale).coerceAtMost(4f)))
        }
        rgba.putShort(floatToHalf(1f))
    }
    rgba.flip()
    return HdrIntents(frame.width, frame.height, sdr, rgba, frame)
}
