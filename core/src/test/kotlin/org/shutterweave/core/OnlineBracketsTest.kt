package org.shutterweave.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OnlineBracketsTest {
    @Test fun oddOriginRetainsColorAndSignedDarksWithClippingMasked() {
        val frame = calibrateBayerQuads(
            2, 1, 1, 0, shortArrayOf(260, 50, 460, 260, 260, 4095, 460, 260),
            intArrayOf(0, 1, 1, 2), floatArrayOf(60f, 60f, 60f, 60f), 4095, 1.0
        )
        assertTrue(frame.valid[0])
        assertFalse(frame.valid[1])
        assertTrue(frame.rgb[0] < 0)
        assertEquals(200f / 4035, frame.rgb[1], .00001f)
        assertEquals(400f / 4035, frame.rgb[2], .00001f)
    }

    @Test fun controlOnlyAcceptsItsChosenBracket() {
        val stack = OnlineBrackets(2, 2, StackRecipe.LONG_ONLY)
        val frame = LinearFrame(2, 2, FloatArray(12) { .2f }, BooleanArray(4) { true })
        stack.add(frame, false)
        assertFalse(stack.hasRequiredFrames())
        stack.add(frame, true)
        assertTrue(stack.hasRequiredFrames())
        assertEquals(12, stack.finish(1.0, 1.0, .1f).sdr.size)
    }
}
