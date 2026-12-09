package ch.lkmc.shutterweave.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AeSettlingTest {
    @Test fun echoedPositiveCompensationCannotTurnSearchingFramesIntoSamples() {
        val gate = AeSettling(3, 1_500_000_000L)
        assertFalse(gate.accept(0, 3, false, 40_000_000, 673))
        for ((index, iso) in listOf(673, 704, 723, 735, 753, 782, 792, 810).withIndex()) {
            assertFalse(gate.accept(1_540_000_000L + index * 40_000_000L, 3, false, 40_000_000, iso))
        }
        assertFalse(gate.accept(2_000_000_000L, 3, true, 40_000_000, 800))
        assertFalse(gate.accept(2_040_000_000L, 3, true, 40_000_000, 801))
        assertTrue(gate.accept(2_080_000_000L, 3, true, 40_000_000, 799))
        assertFalse(gate.accept(2_120_000_000L, 0, true, 40_000_000, 799))
        assertFalse(gate.accept(2_160_000_000L, 3, true, 40_000_000, 799))
    }

    @Test fun absentAeStateRequiresStableReadbackAndTheFullHold() {
        val gate = AeSettling(-3, 1_500_000_000L)
        assertFalse(gate.accept(0, -3, null, null, 50))
        assertFalse(gate.accept(1_400_000_000L, -3, null, 10_000_000, 50))
        assertFalse(gate.accept(1_450_000_000L, -3, null, 10_000_000, 51))
        assertFalse(gate.accept(1_490_000_000L, -3, null, 10_000_000, 51))
        assertTrue(gate.accept(1_500_000_000L, -3, null, 10_000_000, 52))
        assertFalse(gate.accept(1_540_000_000L, -3, null, 10_000_000, 53))
    }

    @Test fun timedStackDoesNotResettleAtDifferentReadbackWithinOrAcrossBlocks() {
        val stack = TimedAeBrackets(-3, 0, StackRecipe.BRACKETED, framesPerBlock = 2)
        fun record(ms: Long, exposureMs: Long, iso: Int) =
            stack.record(ms * 1_000_000, stack.compensation, true, exposureMs * 1_000_000, iso)

        assertFalse(record(0, 40, 1100))
        assertFalse(record(150, 40, 1100))
        assertTrue(record(300, 40, 1100))
        for (ms in listOf(400L, 500L, 600L, 700L, 750L)) assertFalse(record(ms, 80, 6400))
        assertEquals(-3, stack.compensation)
        assertFalse(record(800, 40, 1110))
        assertFalse(record(950, 40, 1110))
        assertTrue(record(1100, 40, 1110))
        assertEquals(0, stack.compensation)

        assertFalse(record(1200, 70, 2600))
        assertFalse(record(1350, 70, 2600))
        assertTrue(record(1500, 70, 2600))
        assertTrue(record(1600, 70, 2600))
        assertEquals(-3, stack.compensation)
        for (ms in listOf(1700L, 1850L, 2000L, 2100L)) assertFalse(record(ms, 60, 1430))
        assertEquals(4, stack.driftRejected)
        assertEquals(0, stack.separationRejected)
        assertEquals(0, stack.shortBlockTimeouts)
    }

    @Test fun timedStackRequiresBracketsToStayOrderedByAppliedExposureProduct() {
        val stack = TimedAeBrackets(-3, 0, StackRecipe.BRACKETED, framesPerBlock = 1)
        fun record(ms: Long, exposureMs: Long, iso: Int) =
            stack.record(ms * 1_000_000, stack.compensation, true, exposureMs * 1_000_000, iso)

        assertFalse(record(0, 40, 1100))
        assertFalse(record(150, 40, 1100))
        assertTrue(record(300, 40, 1100))
        assertEquals(0, stack.compensation)

        assertFalse(record(400, 30, 1300))
        assertFalse(record(550, 30, 1300))
        assertFalse(record(700, 30, 1300))
        assertEquals(1, stack.separationRejected)
        assertEquals(0, stack.compensation)
        assertFalse(record(800, 70, 2600))
        assertFalse(record(900, 70, 2600))
        assertTrue(record(1100, 70, 2600))
        assertEquals(-3, stack.compensation)
    }

    @Test fun timedStackWaitsForAStableIntervalAfterConvergence() {
        val stack = TimedAeBrackets(-3, 0, StackRecipe.BRACKETED, framesPerBlock = 2)
        fun record(ms: Long, exposureNs: Long) =
            stack.record(ms * 1_000_000, stack.compensation, true, exposureNs, 50)

        assertFalse(record(0, 3_000_000))
        assertFalse(record(200, 2_207_000))
        assertFalse(record(250, 2_207_000))
        assertFalse(record(300, 2_207_000))
        assertFalse(record(360, 2_186_000))
        assertFalse(record(410, 2_186_000))
        assertFalse(record(460, 2_186_000))
        assertTrue(record(660, 2_186_000))
        assertTrue(record(700, 2_186_000))
        assertEquals(0, stack.compensation)
    }

    @Test fun timedStackAttemptsLongEvenWhenShortCannotCompleteAFullBlock() {
        val stack = TimedAeBrackets(-3, 0, StackRecipe.BRACKETED)
        fun short(ms: Long, exposureMs: Long, iso: Int) =
            stack.record(ms * 1_000_000, -3, true, exposureMs * 1_000_000, iso)

        assertFalse(short(0, 40, 758))
        assertFalse(short(150, 40, 758))
        assertTrue(short(300, 40, 758))
        for (ms in 400L..2500L step 50) assertFalse(short(ms, 40, 659))

        assertEquals(0, stack.compensation)
        assertEquals(1, stack.shortBlockTimeouts)
        assertFalse(stack.record(2_600_000_000, 0, true, 50_000_000, 1500))
        assertFalse(stack.record(2_750_000_000, 0, true, 50_000_000, 1500))
        assertTrue(stack.record(2_900_000_000, 0, true, 50_000_000, 1500))
    }

    @Test fun timedStackReturnsToShortAfterABoundedLongAttempt() {
        val sequence = TimedAeBrackets(-3, 3, StackRecipe.BRACKETED, framesPerBlock = 2)
        repeat(2) { assertFalse(sequence.record(it * 150_000_000L, -3, true, 10_000_000, 100)) }
        assertTrue(sequence.record(300_000_000L, -3, true, 10_000_000, 100))
        assertTrue(sequence.record(340_000_000L, -3, true, 10_000_000, 100))
        assertEquals(3, sequence.compensation)
        assertFalse(sequence.record(400_000_000L, 3, false, 40_000_000, 650))
        assertFalse(sequence.record(4_400_000_000L, 3, false, 40_000_000, 810))
        assertEquals(-3, sequence.compensation)
        assertTrue(sequence.longTimedOut)
        repeat(2) { assertFalse(sequence.record(4_500_000_000L + it * 150_000_000L, -3, true, 10_000_000, 100)) }
        assertTrue(sequence.record(4_800_000_000L, -3, true, 10_000_000, 100))
        assertTrue(sequence.record(4_840_000_000L, -3, true, 10_000_000, 100))
        assertEquals(-3, sequence.compensation)
    }
}
