package ch.lkmc.shutterweave.core
import kotlin.test.*
class ExposureScheduleTest {
    @Test fun doublesInRangeAndRevisitsBaseline() {
        val s=exposureLadder(1,80,10,100,2,1)
        assertEquals(listOf(10L,20L,40L,80L,10L),s.chunked(3).map{it.first().exposureNs})
        assertTrue(s.chunked(3).all{it[0].discardForSettling && !it[1].discardForSettling})
        assertEquals(s.size,s.map{it.tag}.distinct().size)
    }
    @Test fun switchScheduleContainsTaggedAlternationAndBlocks() {
        val s=exposureSwitchSchedule(10,20,100)
        assertEquals(listOf(10L,20L,10L,20L),s.take(4).map{it.exposureNs})
        assertEquals(20,s.size); assertTrue(s[8].discardForSettling); assertFalse(s[9].discardForSettling)
    }
    @Test fun honoursThirtySecondCap() {
        val s=exposureLadder(1,Long.MAX_VALUE,10_000_000_000L,100,1,0)
        assertEquals(listOf(10_000_000_000L,20_000_000_000L,10_000_000_000L),s.map{it.exposureNs})
    }
}
