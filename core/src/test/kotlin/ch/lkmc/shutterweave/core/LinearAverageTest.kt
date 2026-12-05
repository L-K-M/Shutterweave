package ch.lkmc.shutterweave.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LinearAverageTest {
    @Test fun weightedMeanAndValidity() {
        val a = LinearAverage(2)
        a.add(doubleArrayOf(1.0, 100.0), booleanArrayOf(true, false), 1.0)
        a.add(doubleArrayOf(3.0, 100.0), booleanArrayOf(true, false), 3.0)
        assertEquals(2.5, a.value(0))
        assertNull(a.value(1))
    }
    @Test fun negativeResidualIsNotClamped() { assertEquals(-0.5, normalize(9.0, 10.0, 2.0, 1.0)) }
}
