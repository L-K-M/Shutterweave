package ch.lkmc.shutterweave.core
import kotlin.test.*
class BracketPlannerTest {
    @Test fun protectsHighlightsAndRequiresOverlapForLongBracket() {
        val levels=listOf(MeteredLevel(10,0.0,.1,.9),MeteredLevel(20,.001,.2,.8),MeteredLevel(40,.2,.5,.3),MeteredLevel(80,.5,.8,.01))
        val plan=assertNotNull(chooseBrackets(levels,.01,.3,.1))
        assertEquals(20L,plan.short.exposureNs); assertEquals(40L,plan.long?.exposureNs)
        assertNull(chooseBrackets(levels,0.0,.9,.9)?.long)
        assertNull(chooseBrackets(listOf(MeteredLevel(1,.2,.1,.5)),.01,.1,.1))
    }
}
