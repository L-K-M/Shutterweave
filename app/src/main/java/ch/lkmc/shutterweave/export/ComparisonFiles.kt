package ch.lkmc.shutterweave.export

import ch.lkmc.shutterweave.core.LinearFrame
import java.io.File

/** Owned by the camera worker. Keep large linear references off the Java heap between shots. */
class ComparisonFiles(private val cache: File) {
    val entries = linkedMapOf<String, File>()

    @Throws(java.io.IOException::class)
    fun stage(name: String, frame: LinearFrame, report: String) {
        val file = File.createTempFile("hdr-stack-", ".zip", cache)
        try {
            file.outputStream().buffered().use { LinearDiagnostic.write(it, frame, report.toByteArray()) }
            entries[name] = file
        } finally {
            if (entries[name] != file) file.delete()
        }
    }

    fun clear() {
        entries.values.forEach { it.delete() }
        entries.clear()
    }
}
