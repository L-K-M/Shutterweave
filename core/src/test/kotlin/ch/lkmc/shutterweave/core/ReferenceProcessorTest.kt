package ch.lkmc.shutterweave.core

import kotlin.test.*

class ReferenceProcessorTest {
    private fun frame(vararg rgb: Float) = LinearFrame(1, 1, rgb, booleanArrayOf(true))
    @Test fun weightedMeanKeepsNegativeResidual() {
        val a=LinearRgbAverage(1,1); a.add(frame(-1f,0f,1f),1.0); a.add(frame(1f,2f,3f),3.0)
        assertContentEquals(floatArrayOf(.5f,1.5f,2.5f), a.render().rgb)
    }
    @Test fun clippingMaskAndMotionReference() {
        val short=frame(1f,2f,3f); val clipped=LinearFrame(1,1,floatArrayOf(9f,9f,9f),booleanArrayOf(false))
        assertContentEquals(short.rgb, fuseBrackets(short,listOf(short,clipped),listOf(floatArrayOf(1f),floatArrayOf(10f)),booleanArrayOf(false)).rgb)
        assertContentEquals(short.rgb, fuseBrackets(short,listOf(frame(7f,8f,9f)),listOf(floatArrayOf(1f)),booleanArrayOf(true)).rgb)
    }
    @Test fun cfaPhaseAndCoverage() {
        assertFailsWith<IllegalArgumentException> { shiftBayerEven(FloatArray(4), BooleanArray(4),2,2,1,0) }
        val (_,mask)=shiftBayerEven(FloatArray(8),BooleanArray(8){true},4,2,2,0)
        assertContentEquals(booleanArrayOf(true,true,false,false,true,true,false,false),mask)
    }
    @Test fun trailRetainsWholeColorAndRejectsNoise() {
        val bg=frame(.1f,.1f,.1f); val a=LightTrailAccumulator(bg,.1f)
        repeat(1000) { a.add(frame(.11f,.11f,.11f)) }
        assertContentEquals(bg.rgb,a.render().rgb)
        val red=frame(1f,.1f,.1f); a.add(red); a.add(frame(.1f,.12f,.1f)); assertContentEquals(red.rgb,a.render().rgb)
    }
}
