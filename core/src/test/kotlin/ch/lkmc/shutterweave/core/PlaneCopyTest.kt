package ch.lkmc.shutterweave.core

import java.nio.ByteBuffer
import kotlin.test.*
class PlaneCopyTest {
    @Test fun croppedPaddedAndInterleaved() {
        val input=ByteBuffer.wrap(byteArrayOf(99, 1,0,2,0,3,0,9,9, 4,0,5,0,6,0,9,9))
        input.position(1)
        val out=ByteArray(4)
        PlaneCopy.copy(input,8,2,1,1,0,2,2,out)
        assertContentEquals(byteArrayOf(2,3,5,6),out)
        assertEquals(1,input.position())
    }
    @Test fun rejectsOutOfBounds() {
        assertFailsWith<IllegalArgumentException> { PlaneCopy.copy(ByteBuffer.allocate(8),4,2,2,1,0,2,2,ByteArray(8)) }
    }
}
