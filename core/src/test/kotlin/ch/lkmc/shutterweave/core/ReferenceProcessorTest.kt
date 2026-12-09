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

    @Test fun subpixelBackgroundShiftDoesNotPaintOverAFixedBrightEdge() {
        val width = 5
        val height = 5
        val center = 2 * width + 2
        val background = LinearFrame(width, height, FloatArray(width * height * 3) { index ->
            val pixel = index / 3
            if (pixel % width >= 3 && pixel / width >= 3) .9f else .1f
        }, BooleanArray(width * height) { true })
        val shifted = FloatArray(background.rgb.size) { index ->
            val pixel = index / 3
            val right = if (pixel % width == width - 1) 0 else 3
            val down = if (pixel / width == height - 1) 0 else width * 3
            .25f * (background.rgb[index] + background.rgb[index + right] +
                background.rgb[index + down] + background.rgb[index + right + down])
        }
        val trails = LightTrailAccumulator(background, .08f)
        trails.add(LinearFrame(width, height, shifted, background.valid))
        assertEquals(0, trails.trailPixels)
        assertContentEquals(background.rgb, trails.render().rgb)

        val light = floatArrayOf(.95f, .55f, .15f)
        light.copyInto(shifted, center * 3)
        trails.add(LinearFrame(width, height, shifted, background.valid))
        assertEquals(1, trails.trailPixels)
        assertContentEquals(light, trails.render().rgb.copyOfRange(center * 3, center * 3 + 3))
    }
}
