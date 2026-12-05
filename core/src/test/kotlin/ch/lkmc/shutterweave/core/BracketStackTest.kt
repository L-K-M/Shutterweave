package ch.lkmc.shutterweave.core
import kotlin.test.*
class BracketStackTest {
    @Test fun signedNoiseIsNotClippedAndConfidenceTracksSamples() {
        val stack=BracketStack(1,1)
        stack.add(LinearFrame(1,1,floatArrayOf(-2f,-2f,-2f),booleanArrayOf(true)))
        stack.add(LinearFrame(1,1,floatArrayOf(2f,2f,2f),booleanArrayOf(true)))
        stack.add(LinearFrame(1,1,floatArrayOf(100f,100f,100f),booleanArrayOf(false)))
        assertContentEquals(floatArrayOf(0f,0f,0f),stack.mean().rgb)
        assertEquals(4f,stack.confidence(doubleArrayOf(.5))[0])
    }
}
