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
            assertFalse(ladder.needsGrid(started))
            assertEquals("$tag:settling", ladder.record(started, step, true, 10_000_000, 50, false))
            assertEquals("$tag:settling", ladder.record(started + 1_400_000_000L, step, true, 10_000_000, 50, false))
            assertEquals("$tag:settling", ladder.record(started + 1_499_999_999L, step, true, 10_000_000, 50, false))
            assertTrue(ladder.needsGrid(started + 1_500_000_000L))
            repeat(8) {
                assertEquals(step, ladder.compensation)
                assertEquals("$tag:sample", ladder.record(started + 1_500_000_000L + it * 40_000_000L,
                    step, true, 10_000_000, 50, true))
            }
        }
        assertTrue(ladder.finished)
        assertEquals(0, ladder.timedOutBlocks)
    }

    @Test fun leavesAProofOfTimeoutAndContinuesToTheNextLevel() {
        val ladder = HandsetAeLadder(0, -3, 3)
        assertEquals("ae-block-0-step-0:settling", ladder.record(0, 0, false, 20_000_000, 50, false))
        assertEquals("ae-block-0-step-0:timeout", ladder.record(5_000_000_000, 0, false, 20_000_000, 50, true))
        assertEquals(1, ladder.timedOutBlocks)
        assertEquals(-3, ladder.compensation)
    }
}
