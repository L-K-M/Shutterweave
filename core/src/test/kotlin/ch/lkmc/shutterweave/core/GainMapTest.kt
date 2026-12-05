package ch.lkmc.shutterweave.core
import kotlin.test.*
class GainMapTest {
    @Test fun halfAndFullHeadroom() {
        val m=GainMapMetadata(0.0,2.0,1.0,0.0,0.0,0.0,2.0)
        assertEquals(.5,reconstructGain(.5,1.0,1.0,m),1e-9)
        assertEquals(1.0,reconstructGain(.5,1.0,2.0,m),1e-9)
        assertEquals(2.0,reconstructGain(.5,1.0,4.0,m),1e-9)
        assertEquals(.5,reconstructGain(.5,0.0,4.0,m),1e-9)
    }
    @Test fun inverseGammaAndOffsetsAreApplied() {
        val m=GainMapMetadata(0.0,2.0,2.0,.1,.05,0.0,2.0)
        // .25^(1/2) is .5, giving a 2x gain at full headroom.
        assertEquals(1.15,reconstructGain(.5,.25,4.0,m),1e-9)
        assertFailsWith<IllegalArgumentException> { GainMapMetadata(0.0,2.0,0.0,0.0,0.0,0.0,2.0) }
    }
}
