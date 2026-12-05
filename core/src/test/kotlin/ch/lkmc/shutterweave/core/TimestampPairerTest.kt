package ch.lkmc.shutterweave.core

import kotlin.test.*

class TimestampPairerTest {
    @Test fun exactMatchingAndBoundedLifetime() {
        val matched = mutableListOf<String>()
        val discarded = mutableListOf<String>()
        val p = TimestampPairer<String, String>(1, 2, 10, object : TimestampPairer.Listener<String, String> {
            override fun matched(timestamp: Long, image: String, result: String) { matched += "$timestamp:$image:$result" }
            override fun discardedImage(image: String, reason: String) { discarded += "$image:$reason" }
            override fun discardedResult(result: String, reason: String) { discarded += "$result:$reason" }
        })
        p.result(1, 100, 0, "r")
        p.image(1, 101, 1, "wrong")
        p.image(1, 100, 2, "i")
        p.image(1, 100, 3, "dup")
        assertEquals(listOf("100:i:r"), matched)
        p.expire(11)
        assertTrue("wrong:expired" in discarded)
        assertTrue("dup:duplicate" in discarded)
        p.image(1, 1, 12, "a"); p.image(1, 2, 12, "b"); p.image(1, 3, 12, "c")
        assertTrue("a:capacity" in discarded)
        p.reset(2)
        p.result(1, 3, 13, "old")
        assertTrue("old:stale generation" in discarded)
        assertEquals(0, p.pendingImages())
    }
}
