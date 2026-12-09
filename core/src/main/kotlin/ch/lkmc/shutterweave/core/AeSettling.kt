package ch.lkmc.shutterweave.core

internal data class AeReadback(val exposureNs: Long, val iso: Int) {
    fun matches(exposureNs: Long, iso: Int): Boolean =
        exposureNs == this.exposureNs && kotlin.math.abs(iso.toLong() - this.iso) * 20 <= this.iso
}

/** Filters unstable readback within a single compensation block. The camera's AE state is optional. */
class AeSettling(
    private val step: Int,
    private val minimumHoldNs: Long,
    private val minimumStableNs: Long = 0
) {
    private var startedAt: Long? = null
    private var anchor: AeReadback? = null
    private var stableSince = 0L
    private var stableFrames = 0

    fun elapsed(timestampNs: Long): Long = startedAt?.let { timestampNs - it } ?: 0

    fun pastMinimumHold(timestampNs: Long): Boolean =
        startedAt != null && elapsed(timestampNs) >= minimumHoldNs

    fun accept(timestampNs: Long, appliedStep: Int?, aeReady: Boolean?, exposureNs: Long?, iso: Int?): Boolean {
        if (startedAt == null) startedAt = timestampNs
        if (appliedStep != step || aeReady == false || exposureNs == null || exposureNs <= 0 || iso == null || iso <= 0) {
            stableFrames = 0
            return false
        }
        // Compare against the first frame in the streak so slow drift cannot look stable.
        if (stableFrames == 0 || anchor?.matches(exposureNs, iso) != true) {
            anchor = AeReadback(exposureNs, iso)
            stableSince = timestampNs
            stableFrames = 0
        }
        stableFrames = minOf(3, stableFrames + 1)
        val requiredHold = if (aeReady == null) maxOf(minimumHoldNs, 1_500_000_000L) else minimumHoldNs
        return stableFrames == 3 && elapsed(timestampNs) >= requiredHold &&
            timestampNs - stableSince >= minimumStableNs
    }
}
