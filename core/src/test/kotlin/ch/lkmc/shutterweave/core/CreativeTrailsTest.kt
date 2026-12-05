package ch.lkmc.shutterweave.core
import kotlin.test.*
class CreativeTrailsTest {
    @Test fun staticSceneDoesNotCreateTrail() {
        val t=CreativeTrails(4,4,0,0,YuvRange.FULL,.05f)
        val y=ByteArray(16){ (48+it*8).toByte() }; val uv=ByteArray(4){128.toByte()}
        repeat(20) { t.add(y,uv,uv) }
        assertEquals(20,t.frames); assertEquals(0,t.rejected)
        assertContentEquals(ByteArray(48){ y[it/3] },t.render())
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
