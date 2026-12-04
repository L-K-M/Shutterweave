package org.shutterweave.core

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
