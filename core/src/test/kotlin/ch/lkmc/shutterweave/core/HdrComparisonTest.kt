package ch.lkmc.shutterweave.core

import kotlin.test.*

class HdrComparisonTest {
    @Test fun eachRecipeHasTwoTimeBalancedPairs() {
        assertEquals(12, HdrComparison.runs.size)
        HdrComparison.runs.chunked(6).forEach { pair ->
            for (recipe in StackRecipe.entries) {
                val indices = pair.indices.filter { pair[it] == recipe }
                assertEquals(2, indices.size)
                assertEquals(5, indices.sum())
            }
        }
    }

    @Test fun darkSceneKeepsTheMeasurementEvenWhenThePlanRejectsTheLongLevel() {
        val short = LinearFrame(4, 4, FloatArray(48) { .001f }, BooleanArray(16) { true })
        val long = LinearFrame(4, 4, FloatArray(48) { if (it < 9) .001f else .05f }, BooleanArray(16) { true })
        val measurement = measureBrackets(short, long, 1, 2)
        assertEquals(.001, measurement.shadowSignal!!, .00001)
        assertEquals(13.0 / 16, measurement.overlap)
        assertNull(measurement.plan!!.long)
        assertNull(measureBrackets(short, null, 1, 2).overlap)
    }
}
