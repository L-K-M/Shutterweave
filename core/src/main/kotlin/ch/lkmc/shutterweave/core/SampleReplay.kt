package ch.lkmc.shutterweave.core

import java.io.File
import java.util.zip.ZipFile

/** Inspect an exported YUV sample with explicitly supplied geometry and an assumed matrix/range. */
fun main(args: Array<String>) {
    require(args.size == 7) { "Usage: sample.zip width height cropLeft cropTop FULL|LIMITED output.ppm" }
    val width=args[1].toInt(); val height=args[2].toInt(); val left=args[3].toInt(); val top=args[4].toInt()
    require(width > 0 && height > 0 && left >= 0 && top >= 0)
    val pixels=width.toLong()*height; require(pixels<=32L*1024*1024)
    val cw=(width.toLong()+(left and 1)+1)/2; val ch=(height.toLong()+(top and 1)+1)/2
    fun read(zip: ZipFile, name: String, expected: Int): ByteArray {
        val entries=zip.entries().asSequence().filter { it.name==name }.toList()
        require(entries.size==1 && expected<=64*1024*1024) { "Missing, duplicate or oversized plane $name" }
        val bytes=zip.getInputStream(entries.single()).use { it.readNBytes(expected+1) }
        require(bytes.size==expected) { "Unexpected size for $name" }; return bytes
    }
    val rgb=ZipFile(args[0]).use { zip ->
        val y=read(zip,"plane0.bin",pixels.toInt()); val u=read(zip,"plane1.bin",(cw*ch).toInt()); val v=read(zip,"plane2.bin",(cw*ch).toInt())
        yuv420ToRgb(width,height,left,top,y,u,v,YuvRange.valueOf(args[5]))
    }
    File(args[6]).outputStream().buffered().use { out -> out.write("P6\n$width $height\n255\n".toByteArray(Charsets.US_ASCII)); out.write(rgb) }
    println("Wrote encoded RGB PPM using assumed BT.601 ${args[5]} range; camera color response remains unverified.")
}
