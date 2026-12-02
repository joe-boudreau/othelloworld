package com.othelloworld.benchmark

import kotlin.test.Test
import kotlin.test.assertEquals

class BenchmarkCalibrationTest {
    @Test
    fun `draws count as half a point and mirrored advantages get equal weights`() {
        val black = categoryCalibration(BenchmarkStage.LATE, StrengthCategory.STRONG_BLACK, 1, 5, 1, 2)
        val white = categoryCalibration(BenchmarkStage.LATE, StrengthCategory.STRONG_WHITE, 1, 1, 5, 2)

        assertEquals(0.75, black.blackExpectedScore)
        assertEquals(0.25, white.blackExpectedScore)
        assertEquals(0.75, black.weight)
        assertEquals(black.weight, white.weight)
    }
}
