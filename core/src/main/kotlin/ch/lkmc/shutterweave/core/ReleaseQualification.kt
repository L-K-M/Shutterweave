package ch.lkmc.shutterweave.core

import kotlin.math.abs

data class AcceptanceLimits(
    val minimumFrames: Int,
    val maximumDropFraction: Double,
    val maximumPssKb: Long,
    val maximumFinishNs: Long
) {
    init {
        require(minimumFrames > 0 && maximumDropFraction in 0.0..1.0)
        require(maximumPssKb > 0 && maximumFinishNs in 1..30_000_000_000L)
    }
}

/** Measurements from a production-path run, including the app's actual accepted set. */
data class EnduranceRun(
    val key: ProfileKey,
    val evidenceId: String,
    val windowNs: Long,
    val frames: Int,
    val drops: Int,
    val pssKb: Long,
    val finishNs: Long,
    val complete: Boolean
) {
    fun passes(limits: AcceptanceLimits): Boolean =
        complete && windowNs == 60_000_000_000L && frames >= limits.minimumFrames && drops >= 0 &&
            drops.toDouble() / (frames.toLong() + drops) <= limits.maximumDropFraction &&
            pssKb in 1..limits.maximumPssKb && finishNs in 1..limits.maximumFinishNs
}

data class ExposureWitness(val reportedNs: Long, val effectiveNs: Long, val uncertaintyNs: Long) {
    fun consistent(): Boolean = reportedNs > 0 && effectiveNs > 0 && uncertaintyNs > 0 &&
        uncertaintyNs.toDouble() / effectiveNs <= .15 &&
        abs(reportedNs.toDouble() - effectiveNs) <= uncertaintyNs
}

/** Covered-lens temporal pedestal and clipping-onset codes, ordered by sensor CFA parity. */
data class RawLevel(
    val reportedNs: Long,
    val iso: Int,
    val darkCodes: List<Float>,
    val saturationCodes: List<Int>
) {
    fun valid() = reportedNs > 0 && iso > 0 && darkCodes.size == 4 && saturationCodes.size == 4 &&
        darkCodes.indices.all { i -> saturationCodes[i] in 1..65536 && darkCodes[i] in 0f..<saturationCodes[i].toFloat() }
}

data class TrailScene(
    val speedPixelsPerSecond: Double,
    val maximumGapNs: Long,
    val measuredBreakPixels: Double,
    val maximumBreakPixels: Double,
    val falseTrailPixels: Int,
    val allowedFalsePixels: Int
) {
    fun passes(): Boolean = speedPixelsPerSecond.isFinite() && speedPixelsPerSecond > 0 &&
        maximumGapNs >= 0 && maximumBreakPixels.isFinite() && maximumBreakPixels > 0 &&
        measuredBreakPixels in 0.0..maximumBreakPixels &&
        maximumGapNs / 1e9 * speedPixelsPerSecond <= maximumBreakPixels &&
        falseTrailPixels in 0..allowedFalsePixels
}

data class MatchedHdrScene(
    val repeatsPerRecipe: Int,
    val highlightEdgeRetained: Boolean,
    val shadowTextureRetained: Boolean,
    val colorAndMotionPassed: Boolean,
    val shadowNoiseRatios: List<Double>,
    val shortOnlyMeetsGoal: Boolean
) {
    fun mergesPass() = repeatsPerRecipe >= 4 && highlightEdgeRetained && shadowTextureRetained &&
        colorAndMotionPassed && shadowNoiseRatios.size >= 2 && shadowNoiseRatios.all { it in 0.0..0.8 }
}

data class ReleaseEvidence(
    val key: ProfileKey,
    val mode: CaptureMode,
    val limits: AcceptanceLimits,
    val cold: EnduranceRun,
    val warm: EnduranceRun,
    val stopAndReopen: Boolean,
    val sdrDelivery: Boolean,
    val stableColor: Boolean,
    val sceneId: String,
    val witnesses: List<ExposureWitness>,
    val integrationRequired: Boolean,
    val longExposureScenePassed: Boolean,
    val trail: TrailScene?,
    val hdr: MatchedHdrScene?,
    val rawCalibrationPassed: Boolean,
    val processedResponse: List<ProcessedPatch>,
    val ultraHdrFileAndDisplayPassed: Boolean,
    val rawLevels: List<RawLevel> = emptyList()
) {
    fun evaluate(): ModeEvidence {
        fun waiting(reason: String) = ModeEvidence(QualificationState.UNVERIFIED, reason)
        val physical = key.requestPattern.substringAfterLast(":physical=", "")
        val supportedFormat = key.format == "YUV_420_888" || (mode == CaptureMode.NIGHT_HDR && key.format == "RAW_SENSOR")
        if (!supportedFormat || physical.isBlank() || physical == "mixed")
            return waiting("Unsupported stream or incomplete physical camera identity.")
        if (!key.requestPattern.startsWith("photo-v1:$mode:"))
            return waiting("Use a capture report for the mode being qualified.")
        if (":shortAE=" in key.requestPattern && "${TimedAeBrackets.PROFILE_MARKER}:" !in key.requestPattern)
            return waiting("Repeat the AE capture with exposure-settling verification.")
        if (mode == CaptureMode.LIGHT_TRAILS && ":registration=tripod-v1:" !in key.requestPattern)
            return waiting("Repeat the trail tests with the current registration algorithm.")
        if (mode == CaptureMode.LIGHT_TRAILS && "${LightTrailAccumulator.PROFILE_MARKER}:" !in key.requestPattern)
            return waiting("Repeat the trail tests with the current brightness filter.")
        if (cold.key != key || warm.key != key) return waiting("Endurance runs use a different capture profile.")
        if (cold.evidenceId.isBlank() || warm.evidenceId.isBlank() || cold.evidenceId == warm.evidenceId ||
            !cold.passes(limits) || !warm.passes(limits)) {
            return waiting("Complete independent cold and warm 60-second runs within the declared limits.")
        }
        if (!stopAndReopen || !sdrDelivery || !stableColor || sceneId.isBlank()) {
            return waiting("Verify recovery, SDR delivery, stable color, and the mode's real scene.")
        }
        if (integrationRequired && (witnesses.isEmpty() || witnesses.any { !it.consistent() } ||
                witnesses.map { it.reportedNs }.distinct().size != witnesses.size)) {
            return waiting("Independent shutter timing is inconclusive.")
        }
        when (mode) {
            CaptureMode.LONG_EXPOSURE -> if (!longExposureScenePassed ||
                integrationRequired && key.format == "YUV_420_888" && !checkProcessedResponse(processedResponse).passed) {
                return waiting("Compare brightness and motion with a continuous reference.")
            }
            CaptureMode.LIGHT_TRAILS -> if (trail?.passes() != true || !integrationRequired) {
                return waiting("Measure shutter timing, trail breaks and false trails at the tested output size.")
            }
            CaptureMode.NIGHT_HDR -> {
                val shortOnly = key.requestPattern.startsWith("photo-v1:NIGHT_HDR:SHORT_ONLY:")
                if (!integrationRequired || (if (shortOnly) hdr?.shortOnlyMeetsGoal != true else hdr?.mergesPass() != true)) {
                    return waiting("Complete the measured bracket comparison or qualify the short-only stack.")
                }
                if (key.format == "RAW_SENSOR" && (!rawCalibrationPassed || rawLevels.isEmpty() ||
                        rawLevels.any { !it.valid() } || rawLevels.map { it.reportedNs }.distinct().size != rawLevels.size ||
                        witnesses.any { w -> rawLevels.none { it.reportedNs == w.reportedNs } })) {
                    return waiting("Verify RAW black, dark, saturation and CFA calibration.")
                }
                if (key.format == "YUV_420_888" && !checkProcessedResponse(processedResponse).passed) {
                    return waiting("Validate held-out processed response and scene-context invariance.")
                }
            }
        }
        return ModeEvidence(QualificationState.QUALIFIED, "Device and scene validation passed for this capture profile.")
    }

    fun effectiveExposure(reportedNs: Long): Long? =
        if (integrationRequired) witnesses.singleOrNull { it.reportedNs == reportedNs && it.consistent() }?.effectiveNs
        else null

}
