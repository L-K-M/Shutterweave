package ch.lkmc.shutterweave.core

enum class CaptureMode { NIGHT_HDR, LONG_EXPOSURE, LIGHT_TRAILS }
enum class QualificationState { UNVERIFIED, QUALIFIED, UNSUPPORTED }

/** Every change in stream or request pattern requires a separate profile. */
data class ProfileKey(
    val model: String, val firmware: String, val camera: String,
    val format: String, val width: Int, val height: Int,
    val preview: Boolean, val requestPattern: String
) {
    init { require(listOf(model, firmware, camera, format, requestPattern).all { it.isNotBlank() }); require(width > 0 && height > 0) }
}
data class ModeEvidence(val state: QualificationState, val reason: String) { init { require(reason.isNotBlank()) } }
class DeviceProfile(val key: ProfileKey, evidence: Map<CaptureMode, ModeEvidence>) {
    private val evidence = evidence.toMap()
    fun availability(current: ProfileKey, mode: CaptureMode): ModeEvidence {
        if (current != key) return ModeEvidence(QualificationState.UNVERIFIED, "Camera, firmware, stream or request pattern changed; repeat the device protocol.")
        return evidence[mode] ?: ModeEvidence(QualificationState.UNVERIFIED, "Run the device and scene validation protocol for this mode.")
    }
}
