package ch.lkmc.shutterweave.core
import kotlin.test.*
class CreativeHdrTrialTest {
    @Test fun needsBothBracketsAndRejectsMissingMetadata() {
        val h=CreativeHdrTrial(8,8,0,0,10,20); val y=ByteArray(64){(35+(it*17%160)).toByte()}; val uv=ByteArray(16){128.toByte()}
        h.add(y,uv,uv,10,10,100)
        assertFailsWith<IllegalStateException>{h.render()}
        val short = CreativeHdrTrial(8,8,0,0,10,20,StackRecipe.SHORT_ONLY)
        short.add(y,uv,uv,10,10,100)
        assertContentEquals(short.render(), h.renderShortIntents().sdr)
        assertFailsWith<IllegalArgumentException>{h.add(y,uv,uv,20,0,100)}
        h.add(y,uv,uv,20,20,100)
        assertEquals(1,h.shortCount); assertEquals(1,h.longCount)
    }
    @Test fun cappedReadbackDoesNotPretendToBeABracket() {
        val h=CreativeHdrTrial(8,8,0,0,10,20); val y=ByteArray(64){ (35+(it*17%160)).toByte() }; val uv=ByteArray(16){128.toByte()}
        h.add(y,uv,uv,10,10,100); h.add(y,uv,uv,20,10,100)
        assertFailsWith<IllegalStateException> { h.render() }
        assertNull(h.fuseBracketsOrNull())
        assertEquals(8*8*3, h.renderShortIntents().sdr.size)
    }
}
