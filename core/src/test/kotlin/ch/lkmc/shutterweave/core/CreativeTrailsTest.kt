package ch.lkmc.shutterweave.core
import kotlin.test.*
class CreativeTrailsTest {
    @Test fun matchesReferenceCompositeForChromaAndTranslatedFrames() {
        val width = 35
        val height = 27
        val random = kotlin.random.Random(31)
        val y = random.nextBytes(width * height)
        val u = random.nextBytes((width + 1) / 2 * ((height + 1) / 2))
        val v = random.nextBytes(u.size)
        val shiftedY = ByteArray(y.size) { p -> if (p % width < 2) 16 else y[p - 2] }
        val shiftedU = ByteArray(u.size) { p -> if (p % ((width + 1) / 2) == 0) -128 else u[p - 1] }
        val shiftedV = ByteArray(v.size) { p -> if (p % ((width + 1) / 2) == 0) -128 else v[p - 1] }
        for (range in YuvRange.entries) {
            fun linear(luma: ByteArray, cb: ByteArray, cr: ByteArray) =
                encodedRgbToLinear(width, height, yuv420ToRgb(width, height, 1, 1, luma, cb, cr, range))
            val initial = linear(y, u, v)
            val processor = CreativeTrails(width, height, 1, 1, range, .08f)
            val reference = LightTrailAccumulator(initial, .08f)
            processor.add(y, u, v)
            assertContentEquals(renderSdr(initial), processor.render())
            repeat(3) { step ->
                val transient = shiftedY.copyOf().also { it[100 + step] = -1 }
                processor.add(transient, shiftedU, shiftedV)
                reference.add(translate(linear(transient, shiftedU, shiftedV), Translation(2, 0, 0.0, 0)))
                assertContentEquals(renderSdr(reference.render()), processor.render())
            }
            assertEquals(4, processor.frames)
            assertEquals(3, processor.searchedFrames)
            assertEquals(3, processor.translatedFrames)
            assertTrue(reference.trailPixels > 0)
            assertEquals(reference.trailPixels, processor.trailPixels)
        }
    }

    @Test fun staticSceneDoesNotCreateTrail() {
        val t=CreativeTrails(4,4,0,0,YuvRange.FULL,.05f)
        val y=ByteArray(16){ (48+it*8).toByte() }; val uv=ByteArray(4){128.toByte()}
        repeat(20) { t.add(y,uv,uv) }
        assertEquals(20,t.frames); assertEquals(0,t.rejected)
        assertEquals(0,t.trailPixels)
        assertContentEquals(ByteArray(48){ y[it/3] },t.render())
    }
    @Test fun aSmallLightCanMoveAcrossASteadyPlainBackground() {
        val width = 32
        val height = 32
        val background = ByteArray(width * height) { 80 }
        val chroma = ByteArray(width * height / 4) { 128.toByte() }
        val processor = CreativeTrails(width, height, 0, 0, YuvRange.FULL, .08f)
        processor.add(background, chroma, chroma)
        val trail = (12..19).map { x -> 16 * width + x }
        for (p in trail) {
            processor.add(background.copyOf().also { it[p] = 220.toByte() }, chroma, chroma)
        }
        assertEquals(9, processor.frames)
        assertEquals(trail.size, processor.trailPixels)
        val expected = background.copyOf().also { luma -> trail.forEach { luma[it] = 220.toByte() } }
        assertContentEquals(ByteArray(expected.size * 3) { expected[it / 3] }, processor.render())

        processor.add(ByteArray(background.size) { 130.toByte() }, chroma, chroma)
        assertEquals(9, processor.frames)
        assertEquals(1, processor.rejected)
    }

    @Test fun productionLengthStaticSequenceDoesNotCreateNoiseTrails() {
        val width = 24
        val height = 20
        val random = kotlin.random.Random(31)
        val luma = ByteArray(width*height) { (52 + (it * 71 % 72)).toByte() }
        val chroma = ByteArray(width*height/4) { 128.toByte() }
        val processor = CreativeTrails(width,height,0,0,YuvRange.FULL,.08f)
        processor.add(luma,chroma,chroma)
        repeat(1800) {
            val noisy = ByteArray(luma.size) { i -> (luma[i] + random.nextInt(-2,3)).toByte() }
            processor.add(noisy,chroma,chroma)
        }
        assertEquals(1801,processor.frames)
        assertContentEquals(ByteArray(luma.size*3) { luma[it/3] },processor.render())
    }
}
