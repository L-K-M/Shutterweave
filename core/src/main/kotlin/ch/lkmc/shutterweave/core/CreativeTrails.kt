package ch.lkmc.shutterweave.core

/** Experimental trail processor. Matrix, threshold and speed require real-scene qualification. */
class CreativeTrails(private val width: Int, private val height: Int, private val left: Int, private val top: Int, private val range: YuvRange, private val threshold: Float) {
    private var reference: LinearFrame?=null
    private var accumulator: LightTrailAccumulator?=null
    var frames: Int=0; private set
    var rejected: Int=0; private set
    val trailPixels: Int get() = accumulator?.trailPixels ?: 0
    fun add(y: ByteArray, u: ByteArray, v: ByteArray) {
        val frame=encodedRgbToLinear(width,height,yuv420ToRgb(width,height,left,top,y,u,v,range))
        val initial=reference
        if(initial==null) {
            reference=frame; accumulator=LightTrailAccumulator(frame,threshold); frames++; return
        }
        val aligned = if (consistentAtZero(initial, frame)) {
            frame
        } else {
            val shift=estimateTranslation(initial,frame,2,.15f,maxOf(1,width*height/3))
            if (shift==null || shift.error > .08) {
                rejected++
                return
            }
            if (shift.dx==0 && shift.dy==0) frame else translate(frame,shift)
        }
        accumulator!!.add(aligned)
        frames++
    }
    fun render(): ByteArray = renderSdr(checkNotNull(accumulator) { "No trail frames" }.render())
}
