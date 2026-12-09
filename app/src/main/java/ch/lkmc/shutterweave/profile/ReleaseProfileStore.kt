package ch.lkmc.shutterweave.profile

import android.content.Context
import android.hardware.camera2.CameraManager
import android.os.Build
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import ch.lkmc.shutterweave.camera.CameraSelector
import ch.lkmc.shutterweave.core.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

data class RawCandidate(
    val key: ProfileKey,
    val levels: List<RawLevel>,
    val witnesses: List<ExposureWitness>,
    val calibrationDigest: String
) {
    fun matches(current: ProfileKey): Boolean {
        fun canonicalPattern(pattern: String) = pattern.substringBefore(":physical=")
            .replace(":SHORT_ONLY:", ":BRACKETED:").replace(":LONG_ONLY:", ":BRACKETED:")
        return current == key.copy(requestPattern = current.requestPattern) &&
            canonicalPattern(current.requestPattern) == canonicalPattern(key.requestPattern)
    }
}

/** Imports the owner's measured acceptance record. Profiles are local to the exact camera and firmware. */
class ReleaseProfileStore(private val context: Context) {
    fun load(mode: CaptureMode): ReleaseEvidence? = runCatching {
        file(mode).openRead().use { input -> parse(readDocument(input)).also {
            require(it.mode == mode && matchesDevice(it.key))
            require(usesCurrentMetering(it))
            require(it.evaluate().state == QualificationState.QUALIFIED)
            if (it.key.format == "RAW_SENSOR") {
                val calibration = loadRawCandidate()
                require(calibration != null && ":cal=${calibration.calibrationDigest}:physical=" in it.key.requestPattern)
            }
        } }
    }.getOrNull()

    fun loadRawCandidate(): RawCandidate? = runCatching {
        rawFile().openRead().use { parseRawCandidate(JSONObject(readDocument(it).toString(Charsets.UTF_8))) }
            .takeIf { matchesDevice(it.key) }
    }.getOrNull()

    fun importDocument(input: InputStream): String {
        val bytes = readDocument(input)
        val json = JSONObject(bytes.toString(Charsets.UTF_8))
        if (json.optString("kind") == "raw-calibration") {
            val candidate = parseRawCandidate(json)
            require(matchesDevice(candidate.key)) { "This calibration belongs to a different camera or firmware" }
            write(rawFile(),bytes)
            return "RAW calibration installed. Repeat Night HDR trials with these calibrated levels."
        }
        val evidence = parse(bytes)
        require(matchesDevice(evidence.key)) { "This acceptance record belongs to a different camera or firmware" }
        require(usesCurrentMetering(evidence)) { "Repeat the capture tests with the current lens metering" }
        val result = evidence.evaluate()
        require(result.state == QualificationState.QUALIFIED) { result.reason }
        if (evidence.key.format == "RAW_SENSOR") {
            val candidate = loadRawCandidate()
            require(candidate != null && ":cal=${candidate.calibrationDigest}:physical=" in evidence.key.requestPattern &&
                candidate.levels == evidence.rawLevels && candidate.witnesses == evidence.witnesses) {
                "Use the same RAW calibration and timing observed in the acceptance captures"
            }
        }
        write(file(evidence.mode),bytes)
        return "Acceptance record installed for ${evidence.mode.name.lowercase().replace('_',' ')}."
    }

    private fun write(file: AtomicFile, bytes: ByteArray) {
        val directory = checkNotNull(file.baseFile.parentFile)
        check(directory.isDirectory || directory.mkdirs()) { "Could not create the local profile directory" }
        val stream = file.startWrite()
        try {
            stream.write(bytes)
            file.finishWrite(stream)
        } catch (e: Exception) {
            file.failWrite(stream)
            throw e
        }
    }

    private fun rawFile() = AtomicFile(File(context.filesDir, "acceptance-v1/raw-calibration.json"))

    private fun matchesDevice(key: ProfileKey): Boolean {
        val cameraManager = context.getSystemService(CameraManager::class.java)
        return key.model == Build.MODEL && key.firmware == firmwareDigest() &&
            key.camera == CameraSelector.rearWide(cameraManager)
    }

    private fun usesCurrentMetering(evidence: ReleaseEvidence): Boolean {
        if (evidence.mode == CaptureMode.NIGHT_HDR) return true
        val cameraManager = context.getSystemService(CameraManager::class.java)
        return cameraManager.getCameraCharacteristics(evidence.key.camera).physicalCameraIds.isEmpty() ||
            "${LensWarmup.PROFILE_MARKER}:" in evidence.key.requestPattern
    }

    private fun file(mode: CaptureMode) = AtomicFile(File(context.filesDir, "acceptance-v1/${mode.name}.json"))

    private fun readDocument(input: InputStream): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) return output.toByteArray()
            require(output.size() + count <= MAX_BYTES) { "Acceptance record exceeds 256 KiB" }
            output.write(buffer, 0, count)
        }
    }

    companion object {
        private const val MAX_BYTES = 256 * 1024
        @JvmStatic fun firmwareDigest(): String = MessageDigest.getInstance("SHA-256")
            .digest(Build.FINGERPRINT.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 255) }

        @JvmStatic fun identity(key: ProfileKey) = JSONObject()
            .put("model", key.model).put("firmware", key.firmware).put("camera", key.camera)
            .put("format", key.format).put("width", key.width).put("height", key.height)
            .put("preview", key.preview).put("pattern", key.requestPattern)

        private fun key(value: JSONObject) = ProfileKey(
            value.getString("model"), value.getString("firmware"), value.getString("camera"),
            value.getString("format"), value.getInt("width"), value.getInt("height"),
            value.getBoolean("preview"), value.getString("pattern")
        )

        private fun run(value: JSONObject) = EnduranceRun(
            key(value.getJSONObject("profileIdentity")), value.getString("evidenceId"), value.getLong("windowNs"),
            value.getInt("creativeFrames"), value.getInt("droppedForOutput"), value.getLong("peakMeasuredPssKb"),
            value.getLong("finishRenderNs"), value.getBoolean("completedWindow")
        )

        private fun parse(bytes: ByteArray): ReleaseEvidence {
            val json = JSONObject(bytes.toString(Charsets.UTF_8))
            require(json.getInt("schema") == 1) { "Unsupported acceptance record version" }
            val limits = json.getJSONObject("limits")
            val scene = json.getJSONObject("scene")
            val trail = scene.optJSONObject("trails")?.let {
                TrailScene(it.getDouble("speedPixelsPerSecond"), it.getLong("maximumGapNs"),
                    it.getDouble("measuredBreakPixels"), it.getDouble("maximumBreakPixels"),
                    it.getInt("falseTrailPixels"), it.getInt("allowedFalsePixels"))
            }
            val hdr = scene.optJSONObject("hdr")?.let {
                MatchedHdrScene(it.getInt("repeatsPerRecipe"), it.getBoolean("highlightEdgeRetained"),
                    it.getBoolean("shadowTextureRetained"), it.getBoolean("colorAndMotionPassed"),
                    it.getJSONArray("shadowNoiseRatios").mapValues { array, index -> array.getDouble(index) },
                    it.optBoolean("shortOnlyMeetsGoal"))
            }
            val witnesses = witnesses(json)
            val response = scene.optJSONArray("processedResponse").mapValues { array, index ->
                val p = array.getJSONObject(index)
                ProcessedPatch(p.getDouble("short"), p.getDouble("long"), p.getDouble("contextChanged"))
            }
            val rawLevels = rawLevels(json)
            return ReleaseEvidence(
                key(json.getJSONObject("profileIdentity")), CaptureMode.valueOf(json.getString("mode")),
                AcceptanceLimits(limits.getInt("minimumFrames"), limits.getDouble("maximumDropFraction"),
                    limits.getLong("maximumPssKb"), limits.getLong("maximumFinishNs")),
                run(json.getJSONObject("cold")), run(json.getJSONObject("warm")),
                json.getBoolean("stopAndReopen"), json.getBoolean("sdrDelivery"), scene.getBoolean("stableColor"),
                scene.getString("evidenceId"), witnesses, json.optBoolean("integrationRequired"),
                scene.optBoolean("longExposureScenePassed"), trail, hdr, scene.optBoolean("rawCalibrationPassed"),
                response, json.optBoolean("ultraHdrFileAndDisplayPassed"), rawLevels
            )
        }

        private fun witnesses(json: JSONObject) = json.optJSONArray("shutterWitnesses").mapValues { array, index ->
            val w = array.getJSONObject(index)
            ExposureWitness(w.getLong("reportedNs"), w.getLong("effectiveNs"), w.getLong("uncertaintyNs"))
        }

        private fun rawLevels(json: JSONObject) = json.optJSONArray("rawLevels").mapValues { array, index ->
            val level = array.getJSONObject(index)
            RawLevel(level.getLong("reportedNs"), level.getInt("iso"),
                level.getJSONArray("darkCodes").mapValues { a, i -> a.getDouble(i).toFloat() },
                level.getJSONArray("saturationCodes").mapValues { a, i -> a.getInt(i) })
        }

        private fun parseRawCandidate(json: JSONObject): RawCandidate {
            require(json.getInt("schema") == 1)
            val key = key(json.getJSONObject("profileIdentity"))
            val levels = rawLevels(json)
            val witnesses = witnesses(json)
            require(key.format == "RAW_SENSOR" && key.requestPattern.startsWith("photo-v1:NIGHT_HDR:") &&
                ":cal=" !in key.requestPattern && key.requestPattern.contains(":physical=") &&
                !key.requestPattern.endsWith(":physical=mixed"))
            require(levels.isNotEmpty() && levels.all { it.valid() } && levels.map { it.reportedNs }.distinct().size == levels.size)
            require(witnesses.map { it.reportedNs }.toSet() == levels.map { it.reportedNs }.toSet() &&
                witnesses.map { it.reportedNs }.distinct().size == witnesses.size && witnesses.all { it.consistent() })
            val digest = MessageDigest.getInstance("SHA-256")
                .digest((levels.toString() + witnesses.toString()).toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it.toInt() and 255) }
            return RawCandidate(key, levels, witnesses, digest)
        }

        private fun <T> JSONArray?.mapValues(transform: (JSONArray, Int) -> T): List<T> {
            if (this == null) return emptyList()
            require(length() <= 128) { "Acceptance record contains too many measurement entries" }
            return List(length()) { transform(this, it) }
        }
    }
}
