package ch.lkmc.shutterweave.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LensWarmupTest {
    @Test fun startupSwitchRequiresAFullHoldOnTheNewLens() {
        val warmup = LensWarmup()
        assertFalse(warmup.observe(0L, "2"))
        assertFalse(warmup.observe(120_000_000L, "2"))
        assertFalse(warmup.observe(160_000_000L, "3"))
        assertFalse(warmup.observe(559_000_000L, "3"))
        assertTrue(warmup.observe(560_000_000L, "3"))
        assertEquals(listOf("2", "3"), warmup.observedIds)
        assertEquals("3", warmup.activeId)
    }

    @Test fun missingAndOutOfOrderResultsCannotEstablishStability() {
        val warmup = LensWarmup()
        assertFalse(warmup.observe(0L, null))
        assertFalse(warmup.observe(300_000_000L, "2"))
        assertFalse(warmup.observe(650_000_000L, null))
        assertFalse(warmup.observe(640_000_000L, "2"))
        assertFalse(warmup.observe(700_000_000L, "2"))
        assertFalse(warmup.observe(1_099_000_000L, "2"))
        assertTrue(warmup.observe(1_100_000_000L, "2"))
    }
}
