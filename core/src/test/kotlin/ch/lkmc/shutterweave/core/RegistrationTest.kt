package ch.lkmc.shutterweave.core
import kotlin.test.*
class RegistrationTest {
    @Test fun findsShiftAndMasksBorders() {
        val w=7; val h=5; val original=FloatArray(w*h*3)
        for (y in 0 until h) for(x in 0 until w) for(c in 0..2) original[(y*w+x)*3+c]=((x*x+3*y*y+x*y)%17)/17f
        val reference=LinearFrame(w,h,original,BooleanArray(w*h){true})
        val moved=FloatArray(original.size); val mask=BooleanArray(w*h)
        for (y in 0 until h) for(x in 1 until w) { val dst=y*w+x; val src=y*w+x-1; mask[dst]=true; for(c in 0..2) moved[dst*3+c]=original[src*3+c] }
        val candidate=LinearFrame(w,h,moved,mask); val shift=assertNotNull(estimateTranslation(reference,candidate,2,1f,10))
        assertEquals(1,shift.dx); assertEquals(0,shift.dy)
        val registered=translate(candidate,shift); assertFalse(registered.valid[w-1]); assertEquals(reference.rgb[0],registered.rgb[0])
    }
    @Test fun insufficientSupportIsRejected() {
        val frame=LinearFrame(1,1,floatArrayOf(0f,0f,0f),booleanArrayOf(false))
        assertNull(estimateTranslation(frame,frame,0,1f,1))
        val flat=LinearFrame(2,2,FloatArray(12){.5f},BooleanArray(4){true})
        assertNull(estimateTranslation(flat,flat,1,1f,1))
    }
}
