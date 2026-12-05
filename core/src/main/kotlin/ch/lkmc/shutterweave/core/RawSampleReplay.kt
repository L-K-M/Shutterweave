package ch.lkmc.shutterweave.core

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipFile

/** Offline inspection with explicitly supplied calibration; never qualifies a device. */
fun main(args: Array<String>) {
    require(args.size==12) { "Usage: sample.zip width height cropLeft cropTop RGGB|GRBG|GBRG|BGGR exposure gain dark white LE|BE output.pfm" }
    val width=args[1].toInt(); val height=args[2].toInt(); val left=args[3].toInt(); val top=args[4].toInt()
    require(width>0 && height>0 && left>=0 && top>=0 && width.toLong()*height <= 16_000_000L)
    val cfa=when(args[5]) { "RGGB"->intArrayOf(0,1,1,2); "GRBG"->intArrayOf(1,0,2,1); "GBRG"->intArrayOf(1,2,0,1); "BGGR"->intArrayOf(2,1,1,0); else->error("Unsupported CFA") }
    val exposure=args[6].toDouble(); val gain=args[7].toDouble(); val dark=args[8].toFloat(); val white=args[9].toInt()
    require(dark.isFinite() && white in 1..65535)
    val byteOrder=when(args[10]) { "LE" -> ByteOrder.LITTLE_ENDIAN; "BE" -> ByteOrder.BIG_ENDIAN; else -> error("Specify LE or BE") }
    val count=width*height
    val bytes=ZipFile(args[0]).use { zip ->
        val entries=zip.entries().asSequence().filter { it.name=="plane0.bin" }.toList(); require(entries.size==1)
        zip.getInputStream(entries.single()).use { it.readNBytes(count*2+1) }.also { require(it.size==count*2) }
    }
    val buffer=ByteBuffer.wrap(bytes).order(byteOrder); val codes=IntArray(count){buffer.short.toInt() and 65535}
    val frame=calibrateAndDemosaic(RawPlane(width,height,left,top,codes,cfa),RawCalibration(FloatArray(count){dark},IntArray(count){white},BooleanArray(count)),exposure,gain)
    File(args[11]).outputStream().buffered().use { output ->
        output.write("PF\n$width $height\n-1.0\n".toByteArray(Charsets.US_ASCII)); val row=ByteBuffer.allocate(width*3*4).order(ByteOrder.LITTLE_ENDIAN)
        for (y in height-1 downTo 0) { row.clear(); for(x in 0 until width) for(c in 0..2) row.putFloat(if(frame.valid[y*width+x]) frame.rgb[(y*width+x)*3+c] else 0f); output.write(row.array()) }
    }
    val mask=File(args[11]+".mask.pgm")
    mask.outputStream().buffered().use { output -> output.write("P5\n$width $height\n255\n".toByteArray(Charsets.US_ASCII)); for (valid in frame.valid) output.write(if(valid) 255 else 0) }
    println("Wrote linear PFM and validity mask. Calibration and CFA are caller assumptions; this does not qualify the camera.")
}
