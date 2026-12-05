package ch.lkmc.shutterweave.core

import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.*
class RawSampleReplayTest {
    @Test fun packedRawReplayProducesLinearOutputAndMask() {
        val dir=Files.createTempDirectory("shutterweave-replay").toFile()
        try {
            val input=dir.resolve("raw.zip"); ZipOutputStream(input.outputStream()).use { z -> z.putNextEntry(ZipEntry("plane0.bin")); repeat(16) { z.write(20); z.write(0) }; z.closeEntry() }
            val output=dir.resolve("result.pfm")
            main(arrayOf(input.path,"4","4","0","0","RGGB","2","1","10","100","LE",output.path))
            assertTrue(output.readBytes().take(2).toByteArray().contentEquals(byteArrayOf(80,70)))
            assertEquals(16,dir.resolve("result.pfm.mask.pgm").readBytes().takeLast(16).count { it.toInt() and 255 == 255 })
        } finally { dir.deleteRecursively() }
    }
}
