package ch.lkmc.shutterweave.core
import kotlin.test.*
class CreativeTrailsTest {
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
