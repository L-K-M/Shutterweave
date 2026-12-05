package ch.lkmc.shutterweave.core
import kotlin.test.*
class HdrReferenceTest {
    @Test fun movingRegionUsesShortAndStaticRegionFuses() {
        val w=8; val h=8; val source=FloatArray(w*h*3)
        for(y in 0 until h) for(x in 0 until w) for(c in 0..2) source[(y*w+x)*3+c]=((x*x+3*y*y+x*y)%17)/17f
        val reference=LinearFrame(w,h,source,BooleanArray(w*h){true})
        val moved=source.copyOf(); for(c in 0..2) moved[(4*w+4)*3+c]+=1f
        val long=LinearFrame(w,h,moved,BooleanArray(w*h){true})
        val result=assertNotNull(processHdrReference(listOf(reference),listOf(long),DoubleArray(w*h){1.0},DoubleArray(w*h){.25},.2f,1))
        assertTrue(result.motion[4*w+4]); assertEquals(reference.rgb[(4*w+4)*3],result.fused.rgb[(4*w+4)*3])
        assertFalse(result.motion[1*w+1]); assertEquals(reference.rgb[(1*w+1)*3],result.fused.rgb[(1*w+1)*3],1e-6f)
    }
    @Test fun flatSceneDoesNotPretendToRegister() {
        val frame=LinearFrame(4,4,FloatArray(48){.5f},BooleanArray(16){true})
        assertNull(processHdrReference(listOf(frame),listOf(frame),DoubleArray(16){1.0},DoubleArray(16){1.0},.1f,1))
    }
}
