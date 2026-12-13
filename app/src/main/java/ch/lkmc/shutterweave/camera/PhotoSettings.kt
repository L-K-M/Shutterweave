package ch.lkmc.shutterweave.camera

import android.hardware.camera2.CameraCharacteristics as Camera
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import ch.lkmc.shutterweave.core.CaptureMode
import ch.lkmc.shutterweave.core.ProfileKey
import ch.lkmc.shutterweave.core.StackRecipe

/** Choose a timed recipe without depending on the state of any diagnostic form. */
class PhotoSettings private constructor(
    val option: Int, val shortNs: Long? = null, val iso: Int? = null, val longNs: Long = 0,
    val low: Int = 0, val high: Int = 0, val recipe: StackRecipe = StackRecipe.BRACKETED,
    val threshold: Float = .08f
) {
    companion object {
        @JvmStatic fun resolve(manager: CameraManager, mode: CaptureMode, profile: ProfileKey?): PhotoSettings {
            val fields = profile?.requestPattern?.split(':').orEmpty().filter { '=' in it }
                .associate { it.substringBefore('=') to it.substringAfter('=') }
            if (mode != CaptureMode.NIGHT_HDR) {
                val threshold = fields["threshold"]?.toFloat() ?: .08f
                require(threshold in .01f.. .5f) { "Invalid trail threshold" }
                return PhotoSettings(1, threshold = threshold)
            }
            if (profile != null) {
                val recipe = StackRecipe.valueOf(profile.requestPattern.split(':')[2])
                require(recipe != StackRecipe.LONG_ONLY)
                if ("shortAE" in fields) {
                    val low = fields.getValue("shortAE").toInt()
                    val high = fields.getValue("longAE").toInt()
                    require(high > low)
                    return PhotoSettings(6, low = low, high = high, recipe = recipe)
                }
                val short = fields.getValue("short").toLong()
                val long = fields.getValue("long").toLong()
                require(short in 1 until long && long <= 1_000_000_000L)
                return PhotoSettings(if (profile.format == "RAW_SENSOR") 5 else 4, short,
                    fields.getValue("iso").toInt(), long, recipe = recipe)
            }
            val id = requireNotNull(CameraSelector.rearWide(manager)) { "No rear camera found." }
            val c = manager.getCameraCharacteristics(id)
            val range = c[Camera.CONTROL_AE_COMPENSATION_RANGE]
            val step = c[Camera.CONTROL_AE_COMPENSATION_STEP]?.toDouble() ?: 0.0
            if (range != null && range.lower < range.upper && step.isFinite() && step > 0 &&
                CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION in c.availableCaptureRequestKeys) {
                // The camera worker calculates the same pair used by the handset comparison.
                return PhotoSettings(6)
            }
            val times = c[Camera.SENSOR_INFO_EXPOSURE_TIME_RANGE]
            val gains = c[Camera.SENSOR_INFO_SENSITIVITY_RANGE]
            if (times != null && gains != null && c[Camera.CONTROL_AE_AVAILABLE_MODES]?.contains(0) == true) {
                val short = times.clamp(10_000_000L)
                val long = times.clamp(40_000_000L)
                if (short < long) return PhotoSettings(4, short, gains.clamp(100), long)
            }
            error("This camera has no usable HDR exposure controls. Try Long Exposure.")
        }
    }
}
