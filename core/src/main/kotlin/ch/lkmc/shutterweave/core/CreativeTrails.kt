package ch.lkmc.shutterweave.core

/** Experimental trail processor. Matrix, threshold and speed require real-scene qualification. */
class CreativeTrails(private val width: Int, private val height: Int, left: Int, top: Int, range: YuvRange, private val threshold: Float) {
    private val decoder = Yuv420Decoder(width, height, left, top, range)
    private val valid = BooleanArray(decoder.pixels) { true }
    private val reference = LinearFrame(width, height, FloatArray(decoder.pixels * 3), valid)
    private val candidate = LinearFrame(width, height, FloatArray(decoder.pixels * 3), valid)
    private var accumulator: LightTrailAccumulator? = null
    var frames: Int = 0; private set
    var rejected: Int = 0; private set
    var searchedFrames: Int = 0; private set
    var translatedFrames: Int = 0; private set
    val trailPixels: Int get() = accumulator?.trailPixels ?: 0

    fun add(y: ByteArray, u: ByteArray, v: ByteArray) {
        val stack = accumulator
        if (stack == null) {
            decoder.toLinear(y, u, v, reference.rgb)
            accumulator = LightTrailAccumulator(reference, threshold)
            frames++
            return
        }

        decoder.toLinear(y, u, v, candidate.rgb)
        var aligned = candidate
        if (!consistentAtZero(reference, candidate)) {
            searchedFrames++
            val shift = estimateTranslation(reference, candidate, 2, .15f, maxOf(1, width * height / 3))
            if (shift == null || shift.error > .08) {
                rejected++
                return
            }
            if (shift.dx != 0 || shift.dy != 0) {
                aligned = translate(candidate, shift)
                translatedFrames++
            }
        }
        stack.add(aligned)
        frames++
    }
    fun render(): ByteArray = renderSdr(checkNotNull(accumulator) { "No trail frames" }.render())
}
