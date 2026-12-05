package ch.lkmc.shutterweave.core

import kotlin.test.*

class ResponseCheckTest {
    @Test fun checksSignalRatherThanMetadataAlone() {
        val short=ResponseLevel(10,1.0,listOf(9.8,10.0,10.1,10.2))
        val good=ResponseLevel(20,1.0,listOf(19.8,20.0,20.1,20.2))
        val plateau=ResponseLevel(20,1.0,listOf(10.0,10.1,10.2,10.3))
        val inconsistent=ResponseLevel(20,1.0,listOf(13.0,13.1,13.2,13.3))
        assertTrue(checkRawResponse(short,good).passed)
        assertFalse(checkRawResponse(short,plateau).passed)
        assertFalse(checkRawResponse(short,inconsistent).passed)
    }
}

class ProcessedResponseCheckTest {
    @Test fun rejectsSceneDependentOrNonOverlappingResponse() {
        val stable=listOf(ProcessedPatch(.1,.101,.102),ProcessedPatch(.15,.151,.149),ProcessedPatch(.22,.221,.22))
        assertTrue(checkProcessedResponse(stable).passed)
        assertFalse(checkProcessedResponse(stable.map { it.copy(contextChanged=it.short*1.2) }).passed)
        assertFalse(checkProcessedResponse(stable.map { it.copy(long=it.short*1.2) }).passed)
        assertFalse(checkProcessedResponse(stable.map { it.copy(short=.1,long=.1,contextChanged=.1) }).passed)
    }
}
