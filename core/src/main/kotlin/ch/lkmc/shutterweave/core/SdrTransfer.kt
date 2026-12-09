package ch.lkmc.shutterweave.core

import kotlin.math.pow
import kotlin.math.roundToInt

/** sRGB is an explicit provisional render transfer, not proof of a camera ISP response. */
fun srgbToLinear(value: Double): Double {
    require(value.isFinite() && value in 0.0..1.0)
    return if (value <= .04045) value / 12.92 else ((value + .055) / 1.055).pow(2.4)
}
fun linearToSrgb(value: Double): Double {
    require(value.isFinite())
    val v=value.coerceIn(0.0,1.0)
    return if (v <= .0031308) 12.92 * v else 1.055 * v.pow(1.0/2.4) - .055
}
private val srgb8ToLinear = FloatArray(256) { srgbToLinear(it / 255.0).toFloat() }
internal fun linearFromSrgbCode(code: Int): Float = srgb8ToLinear[code]

fun encodedRgbToLinear(width: Int, height: Int, rgb: ByteArray): LinearFrame {
    require(width > 0 && height > 0 && width.toLong()*height*3==rgb.size.toLong())
    return LinearFrame(width,height,FloatArray(rgb.size) { linearFromSrgbCode(rgb[it].toInt() and 255) },BooleanArray(width*height){true})
}
fun renderSdr(frame: LinearFrame): ByteArray = ByteArray(frame.rgb.size) { i ->
    val v=frame.rgb[i]
    if (!frame.valid[i/3] || !v.isFinite()) 0 else (linearToSrgb(v.toDouble())*255).roundToInt().coerceIn(0,255).toByte()
}
