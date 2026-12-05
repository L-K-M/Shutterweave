package ch.lkmc.shutterweave.core
import kotlin.test.*
class CreativeAverageTest {
    @Test fun twoNeutralFramesProduceLinearMean() {
        val average=CreativeAverage(1,1,0,0,YuvRange.FULL)
        assertFailsWith<IllegalStateException>{ average.render() }
        average.add(byteArrayOf(0),byteArrayOf(128.toByte()),byteArrayOf(128.toByte()))
        average.add(byteArrayOf(255.toByte()),byteArrayOf(128.toByte()),byteArrayOf(128.toByte()))
        val output=average.render().map{it.toInt() and 255}
        assertEquals(listOf(188,188,188),output); assertEquals(2,average.frames)
    }
}
