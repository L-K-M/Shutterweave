package ch.lkmc.shutterweave.imaging

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import ch.lkmc.shutterweave.camera.RawQuads
import ch.lkmc.shutterweave.core.OnlineBrackets
import ch.lkmc.shutterweave.core.StackRecipe
import ch.lkmc.shutterweave.core.RawLevel
import ch.lkmc.shutterweave.core.calibrateBayerQuads

/** RAW trial. Uses the camera's reported pedestal and fixed white reference. */
class RawHdrTrial(
    characteristics: CameraCharacteristics,
    initial: RawQuads,
    private val shortNs: Long,
    private val longNs: Long,
    private val iso: Int,
    private val recipe: StackRecipe,
    private val measuredLevels: List<RawLevel>
) {
    private val cfa = when (characteristics.get(CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT)) {
        CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB -> intArrayOf(0, 1, 1, 2)
        CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GRBG -> intArrayOf(1, 0, 2, 1)
        CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GBRG -> intArrayOf(1, 2, 0, 1)
        CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_BGGR -> intArrayOf(2, 1, 1, 0)
        else -> error("RAW color arrangement is unsupported")
    }
    private val staticWhite = checkNotNull(characteristics.get(CameraCharacteristics.SENSOR_INFO_WHITE_LEVEL)) {
        "RAW white level unavailable"
    }
    private val staticBlack = characteristics.get(CameraCharacteristics.SENSOR_BLACK_LEVEL_PATTERN)?.let { pattern ->
        IntArray(4).also { pattern.copyTo(it, 0) }.map { it.toFloat() }.toFloatArray()
    }
    private val width = initial.width
    private val height = initial.height
    private val left = initial.left
    private val top = initial.top
    private val step = initial.step
    private val stack = OnlineBrackets(width, height, recipe)
    private var referenceExposure: Long? = null
    private var whiteBalance: FloatArray? = null
    private var colorMatrix: FloatArray? = null
    private var colorInitialized = false
    val shortCount get() = stack.shortCount
    val longCount get() = stack.longCount
    val rejected get() = stack.registrationRejected

    fun add(quads: RawQuads, result: TotalCaptureResult, requestedNs: Long, verifiedNs: Long?) {
        require(quads.width == width && quads.height == height && quads.left == left &&
            quads.top == top && quads.step == step) { "RAW geometry changed during capture" }
        require(requestedNs == shortNs || requestedNs == longNs)
        val exposure = checkNotNull(result.get(CaptureResult.SENSOR_EXPOSURE_TIME)) { "RAW exposure unavailable" }
        val appliedIso = checkNotNull(result.get(CaptureResult.SENSOR_SENSITIVITY)) { "RAW gain unavailable" }
        require(exposure > 0 && appliedIso == iso) { "RAW exposure or fixed ISO changed" }
        val effective = verifiedNs ?: exposure
        if (referenceExposure == null && requestedNs == shortNs) referenceExposure = effective
        val reference = referenceExposure ?: if (recipe == StackRecipe.LONG_ONLY) shortNs else return
        if (!colorInitialized) {
            val gains = result.get(CaptureResult.COLOR_CORRECTION_GAINS)
            val transform = result.get(CaptureResult.COLOR_CORRECTION_TRANSFORM)
            if (gains != null && transform != null) {
                whiteBalance = FloatArray(4) { site ->
                    when (cfa[site]) {
                        0 -> gains.red
                        2 -> gains.blue
                        else -> if (site < 2) gains.greenEven else gains.greenOdd
                    }
                }
                colorMatrix = FloatArray(9) { index -> transform.getElement(index % 3, index / 3).toFloat() }
            }
            check(measuredLevels.isEmpty() || whiteBalance != null) { "RAW color transform unavailable for measured capture" }
            colorInitialized = true
        }
        val white = result.get(CaptureResult.SENSOR_DYNAMIC_WHITE_LEVEL) ?: staticWhite
        val measured = measuredLevels.takeIf { it.isNotEmpty() }?.let {
            checkNotNull(it.singleOrNull { level -> level.reportedNs == exposure && level.iso == appliedIso }) {
                "RAW exposure and gain lack matched dark calibration"
            }
        }
        val dark = measured?.darkCodes?.toFloatArray() ?: result.get(CaptureResult.SENSOR_DYNAMIC_BLACK_LEVEL) ?:
            checkNotNull(staticBlack) { "RAW pedestal unavailable" }
        val referenceRange = maxOf(1.0, staticWhite - (staticBlack ?: FloatArray(4)).average())
        val frame = calibrateBayerQuads(
            width, height, left, top, quads.codes, cfa, dark, white,
            reference.toDouble() / effective, referenceRange, measured?.saturationCodes?.toIntArray(), whiteBalance, colorMatrix
        )
        stack.add(frame, requestedNs == longNs)
    }

    fun hasRequiredFrames() = stack.hasRequiredFrames()
    fun preview() = stack.preview()
    fun meter() = stack.meter(shortNs,longNs)
    fun finish() = stack.finish(1.0, (shortNs.toDouble() / longNs).let { it * it }, .08f)
}
