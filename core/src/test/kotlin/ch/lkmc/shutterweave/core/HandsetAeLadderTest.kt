package ch.lkmc.shutterweave.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HandsetAeLadderTest {
    @Test fun holdsEachCompensationAndRevisitsTheBaseline() {
        val ladder = HandsetAeLadder(0, -3, 3)
        for ((block, step) in listOf(0, -3, 3, 0).withIndex()) {
            val started = block * 3_000_000_000L
            val tag = "ae-block-$block-step-$step"
            assertEquals(step, ladder.compensation)
            assertEquals(tag, ladder.requestTag)
            assertFalse(ladder.isSample(started))
            assertEquals("$tag:settling", ladder.record(started))
            assertEquals("$tag:settling", ladder.record(started + 1_499_999_999L))
            assertTrue(ladder.isSample(started + 1_500_000_000L))
            repeat(8) {
                assertEquals(step, ladder.compensation)
                assertEquals("$tag:sample", ladder.record(started + 1_500_000_000L + it * 40_000_000L))
            }
        }
        assertTrue(ladder.finished)
    }
}
