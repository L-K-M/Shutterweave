package ch.lkmc.shutterweave.core

import kotlin.math.roundToInt

enum class YuvRange { FULL, LIMITED }

/** BT.601 conversion produces encoded RGB, not calibrated scene-linear data. */
fun yuv420ToRgb(width: Int, height: Int, cropLeft: Int, cropTop: Int, y: ByteArray, u: ByteArray, v: ByteArray, range: YuvRange): ByteArray {
    require(width > 0 && height > 0 && cropLeft >= 0 && cropTop >= 0)
    val pixels=width.toLong()*height; require(pixels <= Int.MAX_VALUE/3 && y.size.toLong()==pixels)
    val phaseX=cropLeft and 1; val phaseY=cropTop and 1
    val chromaWidth=(width.toLong()+phaseX+1)/2; val chromaHeight=(height.toLong()+phaseY+1)/2
    require(chromaWidth*chromaHeight==u.size.toLong() && u.size==v.size)
    val output=ByteArray(pixels.toInt()*3)
    fun byte(value: Double): Byte = value.roundToInt().coerceIn(0,255).toByte()
    for (row in 0 until height) for (column in 0 until width) {
        val p=row*width+column; val cp=((row+phaseY)/2)*chromaWidth.toInt()+(column+phaseX)/2
        val yy=(y[p].toInt() and 255).toDouble(); val cb=(u[cp].toInt() and 255)-128.0; val cr=(v[cp].toInt() and 255)-128.0
        val luma=if(range==YuvRange.LIMITED) (yy-16.0)*255.0/219.0 else yy
        val chroma=if(range==YuvRange.LIMITED) 255.0/224.0 else 1.0
        output[p*3]=byte(luma+1.402*cr*chroma)
        output[p*3+1]=byte(luma-(.344136*cb+.714136*cr)*chroma)
        output[p*3+2]=byte(luma+1.772*cb*chroma)
    }
    return output
}
