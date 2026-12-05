package ch.lkmc.shutterweave.core

enum class StackRecipe { BRACKETED, SHORT_ONLY, LONG_ONLY }

/** The caller requests another frame only after the current one has completed. */
class TimedBrackets(
    val shortNs: Long,
    val longNs: Long,
    private val iso: Int,
    private val recipe: StackRecipe,
    private val settledFrames: Int = 4,
    private val settlingFrames: Int = 1
) {
    private var index = 0L
    private val blockSize = settledFrames + settlingFrames
    init {
        require(shortNs in 1..1_000_000_000L && longNs in shortNs..1_000_000_000L)
        require(recipe != StackRecipe.BRACKETED || shortNs < longNs)
        require(iso > 0 && settledFrames in 1..16 && settlingFrames in 0..16)
    }

    fun next(): ExposureRequest {
        val sequence = index++
        val block = if (recipe == StackRecipe.BRACKETED) sequence / blockSize else 0
        val frame = if (recipe == StackRecipe.BRACKETED) sequence % blockSize else sequence
        val useLong = recipe == StackRecipe.LONG_ONLY || block % 2 == 1L
        val exposure = if (useLong) longNs else shortNs
        return ExposureRequest("timed-block-$block-frame-$frame", exposure, iso, frame < settlingFrames)
    }
}
