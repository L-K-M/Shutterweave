package ch.lkmc.shutterweave.core

import kotlin.test.*
class RawCalibrationTest {
    @Test fun cropOriginAndClippedSupport() {
        val raw=RawPlane(4,4,1,1,IntArray(16) { 12 },intArrayOf(0,1,1,2))
        assertEquals(2, raw.color(0,0))
        val calibration=RawCalibration(FloatArray(16){10f},IntArray(16){100},BooleanArray(16))
        val image=calibrateAndDemosaic(raw,calibration,2.0,1.0)
        assertTrue(image.valid.all { it }); assertTrue(image.rgb.all { it==1f })
        val clipped=raw.copy(codes=raw.codes.copyOf().also { it[5]=100 })
        assertFalse(calibrateAndDemosaic(clipped,calibration,2.0,1.0).valid[5])
    }
    @Test fun negativeDarkAndMotionEdges() {
        val raw=RawPlane(2,2,0,0,IntArray(4){9},intArrayOf(0,1,1,2))
        val frame=calibrateAndDemosaic(raw,RawCalibration(FloatArray(4){10f},IntArray(4){100},BooleanArray(4)),1.0,1.0)
        assertTrue(frame.rgb.all { it == -1f })
        val changed=frame.copy(rgb=frame.rgb.copyOf().also { it[0]=2f })
        assertContentEquals(booleanArrayOf(true,true,true,true),expandMotion(detectMotion(frame,changed,.5f),2,2,1))
    }
}
