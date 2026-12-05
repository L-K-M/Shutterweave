package org.shutterweave.core

/** Experimental creative average using an assumed YUV matrix and sRGB transfer, not verified integration. */
class CreativeAverage(private val width: Int, private val height: Int, private val left: Int, private val top: Int, private val range: YuvRange) {
    private val average = LinearRgbAverage(width,height)
    var frames: Int = 0; private set
    @JvmOverloads fun add(y: ByteArray, u: ByteArray, v: ByteArray, weight: Double = 1.0) {
        val encoded=yuv420ToRgb(width,height,left,top,y,u,v,range)
        val linear=encodedRgbToLinear(width,height,encoded)
        average.add(linear,weight); frames++
    }
    fun render(): ByteArray { check(frames>0); return renderSdr(average.render()) }
}
