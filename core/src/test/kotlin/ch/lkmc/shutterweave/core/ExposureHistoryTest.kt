package ch.lkmc.shutterweave.core
import kotlin.test.*

class ExposureHistoryTest {
    @Test fun nearestClampsToEnds() {
        val h=ExposureHistory<Int>()
        h.add(100,1); h.add(200,2); h.add(300,3)
        assertEquals(0,h.nearest(0)); assertEquals(0,h.nearest(100))
        assertEquals(2,h.nearest(301)); assertEquals(2,h.nearest(10_000))
    }

    @Test fun nearestPrefersEarlierSampleOnTies() {
        val h=ExposureHistory<Int>()
        h.add(0,1); h.add(100,2); h.add(200,3)
        assertEquals(0,h.nearest(50)); assertEquals(1,h.nearest(150))
    }

    @Test fun nearestUsesIrregularTimestamps() {
        val h=ExposureHistory<Int>()
        h.add(0,1); h.add(100,2); h.add(10_000,3)
        assertEquals(1,h.nearest(200)); assertEquals(2,h.nearest(9_000))
    }

    @Test fun retainsSeventeenPreviewsAcrossSixtySeconds() {
        val h=ExposureHistory<Int>()
        for(sec in 0 until 60) {
            h.add(sec*1_000L,sec)
            if(sec<17) {
                assertEquals(sec+1,h.size)
                assertEquals(sec,h.at(sec)); assertEquals(sec*1_000L,h.timeMs(sec))
            }
        }
        assertEquals(17,h.size)
        assertEquals(0,h.at(0)); assertEquals(0L,h.timeMs(0))
        assertEquals(59,h.at(h.size-1)); assertEquals(59_000L,h.timeMs(h.size-1))
        val pairs=(0 until h.size).map{h.timeMs(it) to h.at(it)}
        assertEquals(pairs.size-1,pairs.zipWithNext().count{(a,b)->a.first<b.first})
        assertTrue(pairs.all{(time,value)->time==value*1_000L})
    }
}
