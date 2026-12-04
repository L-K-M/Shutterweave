package org.shutterweave.core
import kotlin.test.*
class CreativeTrailsTest {
    @Test fun staticSceneDoesNotCreateTrail() {
        val t=CreativeTrails(4,4,0,0,YuvRange.FULL,.05f)
        val y=ByteArray(16){ (48+it*8).toByte() }; val uv=ByteArray(4){128.toByte()}
        repeat(20) { t.add(y,uv,uv) }
        assertEquals(20,t.frames); assertEquals(0,t.rejected)
        assertContentEquals(ByteArray(48){ y[it/3] },t.render())
    }
}
