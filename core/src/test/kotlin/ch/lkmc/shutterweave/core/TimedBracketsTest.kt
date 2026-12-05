package ch.lkmc.shutterweave.core

import kotlin.test.Test
import kotlin.test.assertEquals

class TimedBracketsTest {
    @Test fun bracketsSwitchOnlyAtBlockBoundaries() {
        val next = TimedBrackets(10, 40, 100, StackRecipe.BRACKETED, 2, 1)
        val requests = List(8) { next.next() }
        assertEquals(listOf(10L, 10L, 10L, 40L, 40L, 40L, 10L, 10L), requests.map { it.exposureNs })
        assertEquals(listOf(true, false, false, true, false, false, true, false), requests.map { it.discardForSettling })
        assertEquals(requests.size, requests.map { it.tag }.distinct().size)
    }

    @Test fun controlsKeepOneExposureWithoutRepeatedSettling() {
        for ((recipe, exposure) in listOf(StackRecipe.LONG_ONLY to 40L, StackRecipe.SHORT_ONLY to 10L)) {
            val next = TimedBrackets(10, 40, 100, recipe, 2, 1)
            val requests = List(8) { next.next() }
            assertEquals(List(8) { exposure }, requests.map { it.exposureNs })
            assertEquals(1, requests.count { it.discardForSettling })
        }
    }
}
