package ch.lkmc.shutterweave.core

import kotlin.test.*

class QualificationTest {
    @Test fun scopeChangesInvalidateEvidence() {
        val k=ProfileKey("model","firmware","0","YUV",640,480,false,"repeat")
        val p=DeviceProfile(k,mapOf(CaptureMode.LONG_EXPOSURE to ModeEvidence(QualificationState.QUALIFIED,"measured")))
        assertEquals(QualificationState.QUALIFIED,p.availability(k,CaptureMode.LONG_EXPOSURE).state)
        assertEquals(QualificationState.UNVERIFIED,p.availability(k.copy(preview=true),CaptureMode.LONG_EXPOSURE).state)
        assertEquals(QualificationState.UNVERIFIED,p.availability(k,CaptureMode.LIGHT_TRAILS).state)
        assertEquals(QualificationState.UNVERIFIED,p.availability(k.copy(firmware="new"),CaptureMode.LONG_EXPOSURE).state)
    }
}
